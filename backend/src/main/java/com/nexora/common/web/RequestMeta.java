package com.nexora.common.web;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.util.ClientIps;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;

public final class RequestMeta {

    private RequestMeta() {
    }

    public record Actor(UUID userId, UUID tokenId, String email, String name, String ipAddress, String userAgent) {
    }

    public static Actor actor(AuthPrincipal principal) {
        HttpServletRequest request = currentRequest();
        if (principal == null) {
            return new Actor(null, null, null, null,
                    request == null ? null : clientIp(request), request == null ? null : userAgent(request));
        }
        return new Actor(principal.userId(), principal.tokenId(), principal.email(), principal.name(),
                request == null ? null : clientIp(request), request == null ? null : userAgent(request));
    }

    public static Actor actor(UUID userId, String email, String name) {
        HttpServletRequest request = currentRequest();
        return new Actor(userId, null, email, name,
                request == null ? null : clientIp(request), request == null ? null : userAgent(request));
    }

    public static Actor anonymous(String email) {
        HttpServletRequest request = currentRequest();
        return new Actor(null, null, email, null,
                request == null ? null : clientIp(request), request == null ? null : userAgent(request));
    }

    public static String clientIp(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (remote != null && ClientIps.isInternalAddress(remote)) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                // The nearest trusted proxy appends the real client address at the end of the chain.
                String[] chain = forwarded.split(",");
                for (int i = chain.length - 1; i >= 0; i--) {
                    String candidate = chain[i].trim();
                    if (ClientIps.isLiteralIp(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        return truncate(remote, 45);
    }

    public static String userAgent(HttpServletRequest request) {
        return truncate(request.getHeader("User-Agent"), 300);
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            return servletAttrs.getRequest();
        }
        return null;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
