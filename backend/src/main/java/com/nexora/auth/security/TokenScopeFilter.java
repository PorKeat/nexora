package com.nexora.auth.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * API tokens may only be used against sync/CLI endpoints. Management and reveal endpoints require a browser session.
 */
@Component
public class TokenScopeFilter extends OncePerRequestFilter {

    private static final List<String> TOKEN_PATHS = List.of(
            "/api/v1/sync/",
            "/api/v1/cli/",
            "/api/v1/auth/cli/logout"
    );

    private final SecurityErrorWriter errorWriter;

    public TokenScopeFilter(SecurityErrorWriter errorWriter) {
        this.errorWriter = errorWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthPrincipal principal
                && principal.isToken()) {
            String path = request.getRequestURI();
            boolean allowed = TOKEN_PATHS.stream().anyMatch(path::startsWith);
            if (!allowed) {
                errorWriter.write(response, 403, "TOKEN_NOT_ALLOWED", "API tokens can only access sync and CLI endpoints");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
