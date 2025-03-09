package com.nexora.auth.security;

import com.nexora.common.config.AppProperties;
import com.nexora.common.util.Hashes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * Double-submit CSRF protection for cookie-authenticated state-changing requests.
 * ApiToken (Authorization: Bearer) requests are not ambiently authenticated and are exempt.
 */
@Component
public class CsrfFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final AppProperties properties;
    private final SecurityErrorWriter errorWriter;

    public CsrfFilter(AppProperties properties, SecurityErrorWriter errorWriter) {
        this.properties = properties;
        this.errorWriter = errorWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthPrincipal principal
                && principal.isSession() && !SAFE_METHODS.contains(request.getMethod())) {
            Cookie csrfCookie = TokenAuthenticationFilter.findCookie(request, properties.getCookies().getCsrfName());
            String header = request.getHeader("X-CSRF-Token");
            if (csrfCookie == null || csrfCookie.getValue() == null || header == null
                    || !Hashes.constantTimeEquals(Hashes.sha256Hex(header), principal.csrfTokenHash())) {
                errorWriter.write(response, 403, "CSRF_INVALID", "Missing or invalid CSRF token");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
