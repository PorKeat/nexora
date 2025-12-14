package com.nexora.synchronization.dto;

import com.nexora.environments.model.AccessMode;
import com.nexora.environments.model.EnvironmentType;
import com.nexora.environments.model.RevealPolicy;
import com.nexora.projects.model.ProjectRole;
import com.nexora.variables.model.ValueType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SyncDtos {

    private SyncDtos() {
    }

    public record SyncStatusView(
            UUID environmentId,
            String environmentName,
            String environmentSlug,
            UUID projectId,
            String projectName,
            String projectSlug,
            UUID organizationId,
            String organizationName,
            long version,
            String etag,
            long variableCount,
            long secretCount,
            Instant updatedAt,
            Instant lastSyncedAt
    ) {
    }

    public record SyncVariable(String key, String value, boolean isSecret, ValueType valueType, String description,
                               Instant expiresAt) {
    }

    public record SyncConfigView(
            UUID environmentId,
            String environmentName,
            String environmentSlug,
            UUID projectId,
            String projectName,
            UUID organizationId,
            long version,
            String etag,
            Instant updatedAt,
            long variableCount,
            long secretCount,
            List<SyncVariable> variables
    ) {
    }

    public record SyncLocalHash(@NotBlank @Size(max = 128) String key, @NotBlank @Size(max = 64) String hash) {
    }

    public record SyncPlanRequest(@NotNull Long baseVersion, @NotNull @Size(max = 1000) List<@Valid SyncLocalHash> local) {
    }

    public record SyncPlanView(
            long serverVersion,
            long baseVersion,
            boolean upToDate,
            boolean conflict,
            String etag,
            List<String> added,
            List<String> modified,
            List<String> deleted,
            int unchanged,
            int totalRemote
    ) {
    }

    public record SyncUpsertRequest(
            @NotBlank @Size(max = 128) String key,
            @NotNull String value,
            Boolean isSecret,
            ValueType valueType
    ) {
    }

    public record SyncApplyRequest(
            @NotNull Long baseVersion,
            @Size(max = 500) String message,
            @Size(max = 1000) List<@Valid SyncUpsertRequest> upserts,
            @Size(max = 1000) List<@NotBlank @Size(max = 128) String> deletes
    ) {
    }

    public record SyncApplyView(
            long version,
            String etag,
            boolean changed,
            int added,
            int updated,
            int deleted,
            int unchanged,
            Map<String, Object> summary
    ) {
    }

    public record CliEnvironmentView(
            UUID id,
            String name,
            String slug,
            EnvironmentType type,
            AccessMode accessMode,
            RevealPolicy revealPolicy,
            long version,
            long variableCount,
            long secretCount,
            boolean canPull,
            boolean canWrite,
            boolean canReveal,
            boolean canManage
    ) {
    }

    public record CliProjectView(
            UUID id,
            String name,
            String slug,
            UUID organizationId,
            String organizationName,
            ProjectRole role,
            List<CliEnvironmentView> environments
    ) {
    }

    public record CliProjectsView(List<CliProjectView> projects) {
    }

    public record CliMeView(UUID userId, String name, String email, UUID tokenId, String tokenName, String tokenType,
                            List<String> scopes, Instant tokenExpiresAt, UUID projectId, UUID environmentId) {
    }
}
