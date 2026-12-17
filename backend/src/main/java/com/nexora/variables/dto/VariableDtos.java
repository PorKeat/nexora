package com.nexora.variables.dto;

import com.nexora.variables.model.ValueType;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class VariableDtos {

    private VariableDtos() {
    }

    public record UserRef(UUID id, String name) {
    }

    public record VariableView(
            UUID id,
            UUID environmentId,
            String key,
            ValueType valueType,
            boolean isSecret,
            String value,
            boolean masked,
            String description,
            List<String> tags,
            Instant expiresAt,
            Instant rotatedAt,
            Instant createdAt,
            Instant updatedAt,
            UserRef updatedBy
    ) {
    }

    public record VariablePage(List<VariableView> items, long total, int page, int size, int totalPages) {
    }

    public record AddVariableRequest(
            @NotBlank @Size(max = 128) String key,
            @NotNull String value,
            Boolean isSecret,
            ValueType valueType,
            @Size(max = 500) String description,
            @Size(max = 10) List<@Size(max = 32) String> tags,
            Instant expiresAt,
            @Size(max = 500) String message,
            @Min(0) Long baseVersion
    ) {
    }

    public record UpdateVariableRequest(
            @Size(max = 128) String key,
            String value,
            ValueType valueType,
            Boolean isSecret,
            @Size(max = 500) String description,
            @Size(max = 10) List<@Size(max = 32) String> tags,
            Instant expiresAt,
            Boolean clearExpiry,
            @Size(max = 500) String message,
            @Min(0) Long baseVersion
    ) {
    }

    public record RotateVariableRequest(
            @NotBlank String value,
            Instant expiresAt,
            Boolean clearExpiry,
            @Size(max = 500) String message,
            @Min(0) Long baseVersion
    ) {
    }

    public record RevealView(UUID id, String key, String value, Instant revealedAt) {
    }

    public record ImportVariablesRequest(
            @NotBlank String format,
            @NotBlank String content,
            String mode,
            String secretMode,
            @Size(max = 500) String message,
            @Min(0) Long baseVersion
    ) {
    }

    public record ImportResult(long version, int added, int updated, int deleted, int unchanged, int total, String message) {
    }

    public record CopyVariablesRequest(
            @NotNull UUID targetEnvironmentId,
            String mode,
            @Size(max = 500) String message,
            @Min(0) Long baseVersion
    ) {
    }

    public record CopyResult(UUID sourceEnvironmentId, UUID targetEnvironmentId, long version, int added, int updated,
                             int deleted, int unchanged, String message) {
    }

    public record RollbackRequest(@Size(max = 500) String message, @Min(0) Long baseVersion) {
    }

    public record RollbackResult(long version, long rolledBackTo, int added, int updated, int deleted, int unchanged) {
    }
}
