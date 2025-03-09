package com.nexora.auth.security;

import com.nexora.auth.entity.Session;
import com.nexora.auth.repository.SessionRepository;
import com.nexora.auth.entity.User;
import com.nexora.auth.repository.UserRepository;
import com.nexora.common.config.AppProperties;
import com.nexora.common.util.Hashes;
import com.nexora.tokens.entity.ApiToken;
import com.nexora.tokens.repository.ApiTokenRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves either a bearer API token or an opaque session cookie into an {@link AuthPrincipal}.
 * Only token hashes exist in the database.
 */
@Component
public class TokenAuthenticationFilter extends OncePerRequestFilter {

    private static final long TOUCH_INTERVAL_SECONDS = 60;

    private final SessionRepository sessionRepository;
    private final ApiTokenRepository apiTokenRepository;
    private final UserRepository userRepository;
    private final AppProperties properties;
    private final Map<UUID, Long> lastTouched = new ConcurrentHashMap<>();

    public TokenAuthenticationFilter(SessionRepository sessionRepository,
                                     ApiTokenRepository apiTokenRepository,
                                     UserRepository userRepository,
                                     AppProperties properties) {
        this.sessionRepository = sessionRepository;
        this.apiTokenRepository = apiTokenRepository;
        this.userRepository = userRepository;
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        AuthPrincipal principal = resolve(request);
        if (principal != null) {
            var authentication = UsernamePasswordAuthenticationToken.authenticated(
                    principal, null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
            SecurityContextHolder.getContext().setAuthentication(authentication);
        }
        chain.doFilter(request, response);
    }

    private AuthPrincipal resolve(HttpServletRequest request) {
        Instant now = Instant.now();
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            String raw = authorization.substring(7).trim();
            if (raw.startsWith("nexora_") && raw.length() <= 128) {
                ApiToken token = apiTokenRepository.findByTokenHash(Hashes.sha256Hex(raw)).orElse(null);
                if (token == null || token.getRevokedAt() != null || !token.getExpiresAt().isAfter(now)) {
                    return null;
                }
                User user = userRepository.findById(token.getUserId()).orElse(null);
                if (user == null) {
                    return null;
                }
                touch(token.getId(), now);
                return AuthPrincipal.token(user.getId(), user.getEmail(), user.getName(), user.isMfaEnabled(),
                        token.getId(), token.getTokenType(), token.getOrganizationId(), token.getProjectId(),
                        token.getEnvironmentId(), java.util.Set.copyOf(token.getScopes()));
            }
        }
        Cookie cookie = findCookie(request, properties.getCookies().getSessionName());
        if (cookie != null && cookie.getValue() != null && cookie.getValue().length() <= 128) {
            Session session = sessionRepository.findByTokenHash(Hashes.sha256Hex(cookie.getValue())).orElse(null);
            if (session == null || session.getRevokedAt() != null || !session.getExpiresAt().isAfter(now)) {
                return null;
            }
            User user = userRepository.findById(session.getUserId()).orElse(null);
            if (user == null) {
                return null;
            }
            touch(session.getId(), now);
            return AuthPrincipal.session(user.getId(), user.getEmail(), user.getName(), user.isMfaEnabled(),
                    session.getId(), session.getCsrfTokenHash());
        }
        return null;
    }

    private void touch(UUID id, Instant now) {
        long epoch = now.getEpochSecond();
        Long previous = lastTouched.get(id);
        if (previous != null && epoch - previous < TOUCH_INTERVAL_SECONDS) {
            return;
        }
        lastTouched.put(id, epoch);
        if (lastTouched.size() > 10_000) {
            lastTouched.entrySet().removeIf(e -> epoch - e.getValue() > 3600);
        }
        // Best-effort; a failed touch must never fail the request.
        try {
            sessionRepository.touchLastUsed(id, now);
            apiTokenRepository.touchLastUsed(id, now);
        } catch (RuntimeException ignored) {
            // IDs are disjoint between sessions and tokens; one update affects zero rows.
        }
    }

    public static Cookie findCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie;
            }
        }
        return null;
    }
}
