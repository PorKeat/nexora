package com.nexora.auth.security;

import java.security.Principal;
import java.util.Set;
import java.util.UUID;

public record AuthPrincipal(
        UUID userId,
        String email,
        String name,
        boolean mfaEnabled,
        UUID sessionId,
        String csrfTokenHash,
        UUID tokenId,
        String tokenType,
        UUID tokenOrganizationId,
        UUID tokenProjectId,
        UUID tokenEnvironmentId,
        Set<String> scopes
) implements Principal {

    public static AuthPrincipal session(UUID userId, String email, String name, boolean mfaEnabled,
                                        UUID sessionId, String csrfTokenHash) {
        return new AuthPrincipal(userId, email, name, mfaEnabled, sessionId, csrfTokenHash,
                null, null, null, null, null, Set.of());
    }

    public static AuthPrincipal token(UUID userId, String email, String name, boolean mfaEnabled,
                                      UUID tokenId, String tokenType, UUID tokenOrganizationId,
                                      UUID tokenProjectId, UUID tokenEnvironmentId, Set<String> scopes) {
        return new AuthPrincipal(userId, email, name, mfaEnabled, null, null,
                tokenId, tokenType, tokenOrganizationId, tokenProjectId, tokenEnvironmentId, Set.copyOf(scopes));
    }

    public boolean isSession() {
        return sessionId != null;
    }

    public boolean isToken() {
        return tokenId != null;
    }

    public boolean hasScope(String scope) {
        return scopes.contains(scope);
    }

    @Override
    public String getName() {
        return userId.toString();
    }
}
