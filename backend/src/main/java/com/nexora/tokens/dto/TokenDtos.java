package com.nexora.tokens.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class TokenDtos {

    private TokenDtos() {
    }

    public record CreateTokenRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull UUID organizationId,
            @NotEmpty @Size(max = 4) List<String> scopes,
            UUID projectId,
            UUID environmentId,
            @Min(1) @Max(365) Integer expiresInDays
    ) {
    }

    public record TokenView(
            UUID id,
            String name,
            String tokenPrefix,
            String tokenType,
            List<String> scopes,
            UUID organizationId,
            UUID projectId,
            String projectName,
            UUID environmentId,
            String environmentName,
            Instant expiresAt,
            Instant revokedAt,
            Instant lastUsedAt,
            Instant createdAt,
            boolean active
    ) {
    }

    public record TokenList(List<TokenView> items) {
    }

    public record TokenCreatedView(TokenView token, String apiToken) {
    }
}
