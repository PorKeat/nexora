package com.nexora.environments.dto;

import com.nexora.environments.model.AccessMode;
import com.nexora.environments.model.EnvAccessLevel;
import com.nexora.environments.model.EnvRole;
import com.nexora.environments.model.EnvironmentType;
import com.nexora.environments.model.RevealPolicy;

import com.nexora.organization.model.OrgRole;
import com.nexora.projects.model.ProjectRole;
import com.nexora.variables.model.ValueType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class EnvironmentDtos {

    private EnvironmentDtos() {
    }

    public record CreateEnvironmentRequest(
            @NotBlank @Size(max = 80) String name,
            @Pattern(regexp = "^[a-z0-9][a-z0-9-]{0,58}$", message = "Slug must be lowercase letters, digits, and hyphens") String slug,
            EnvironmentType type,
            @Size(max = 300) String description,
            AccessMode accessMode,
            RevealPolicy revealPolicy
    ) {
    }

    public record UpdateEnvironmentRequest(
            @Size(max = 80) String name,
            @Size(max = 300) String description,
            EnvironmentType type,
            AccessMode accessMode,
            RevealPolicy revealPolicy
    ) {
    }

    public record EnvironmentSummary(
            UUID id,
            UUID projectId,
            String name,
            String slug,
            EnvironmentType type,
            String description,
            int position,
            AccessMode accessMode,
            RevealPolicy revealPolicy,
            long version,
            long variableCount,
            long secretCount,
            Instant lastSyncedAt,
            Instant updatedAt,
            boolean canWrite,
            boolean canReveal,
            boolean canManage
    ) {
    }

    public record EnvGrantView(UUID userId, String name, String email, EnvAccessLevel accessLevel,
                               boolean canRevealSecrets, ProjectRole projectRole) {
    }

    public record EnvironmentDetail(
            UUID id,
            UUID projectId,
            String projectName,
            UUID organizationId,
            String name,
            String slug,
            EnvironmentType type,
            String description,
            int position,
            AccessMode accessMode,
            RevealPolicy revealPolicy,
            long version,
            long variableCount,
            long secretCount,
            Instant lastSyncedAt,
            Instant createdAt,
            Instant updatedAt,
            OrgRole orgRole,
            ProjectRole projectRole,
            EnvRole effectiveRole,
            boolean canWrite,
            boolean canReveal,
            boolean canManage,
            boolean archived,
            EnvGrantView explicitGrant
    ) {
    }

    public record SetEnvironmentAccessRequest(@NotNull EnvAccessLevel accessLevel, @NotNull Boolean canRevealSecrets) {
    }

    public record ProjectMemberEnvAccess(
            UUID userId,
            String name,
            String email,
            OrgRole orgRole,
            ProjectRole projectRole,
            boolean implicitAdmin,
            EnvRole effectiveRole,
            boolean effectiveCanReveal,
            EnvGrantView explicitGrant
    ) {
    }

    public record EnvironmentAccessView(
            UUID environmentId,
            String environmentName,
            AccessMode accessMode,
            RevealPolicy revealPolicy,
            boolean canManage,
            List<ProjectMemberEnvAccess> members
    ) {
    }

    public record CompareEnvironmentRef(UUID id, String name, String slug, long version, AccessMode accessMode,
                                        RevealPolicy revealPolicy, boolean canWrite, boolean canReveal) {
    }

    public record CompareEntry(
            String key,
            String status,
            boolean changed,
            String baseValue,
            String targetValue,
            boolean baseMasked,
            boolean targetMasked,
            boolean baseIsSecret,
            boolean targetIsSecret,
            ValueType baseValueType,
            ValueType targetValueType
    ) {
    }

    public record CompareSummary(long total, long same, long changed, long onlyBase, long onlyTarget, long missing) {
    }

    public record CompareView(CompareEnvironmentRef base, CompareEnvironmentRef target, CompareSummary summary,
                              List<CompareEntry> entries) {
    }

    public record AccessEnvironmentView(UUID id, String name, String slug, AccessMode accessMode, RevealPolicy revealPolicy,
                                        long version, List<EnvGrantView> grants) {
    }

    public record AccessibleProjectAccess(UUID projectId, String projectName, String projectSlug, String projectStatus,
                                          List<AccessEnvironmentView> environments) {
    }

    public record AccessOverview(List<AccessibleProjectAccess> projects, Map<String, Object> policy) {
    }
}
