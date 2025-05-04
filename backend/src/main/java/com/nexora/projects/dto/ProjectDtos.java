package com.nexora.projects.dto;

import com.nexora.projects.model.ProjectRole;

import com.nexora.environments.dto.EnvironmentDtos.EnvironmentSummary;
import com.nexora.organization.model.OrgRole;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ProjectDtos {

    private ProjectDtos() {
    }

    public record CreateProjectRequest(
            @NotBlank @Size(min = 2, max = 120) String name,
            @Pattern(regexp = "^[a-z0-9][a-z0-9-]{0,58}$", message = "Slug must be lowercase letters, digits, and hyphens") String slug,
            @Size(max = 500) String description,
            Boolean createDefaultEnvironments
    ) {
    }

    public record UpdateProjectRequest(
            @Size(max = 120) String name,
            @Size(max = 500) String description,
            String status
    ) {
    }

    public record ProjectSummary(
            UUID id,
            UUID organizationId,
            String name,
            String slug,
            String description,
            String status,
            long environmentCount,
            long revisionSum,
            long variableCount,
            long secretCount,
            long memberCount,
            ProjectRole role,
            Instant createdAt,
            Instant updatedAt,
            Instant archivedAt
    ) {
    }

    public record ProjectPage(List<ProjectSummary> items, long total, int page, int size, int totalPages) {
    }

    public record ProjectCapabilities(boolean canManageProject, boolean canManageMembers, boolean canCreateEnvironment,
                                      boolean canDeleteProject, boolean canManageAccess) {
    }

    public record ProjectDetail(
            UUID id,
            UUID organizationId,
            String organizationName,
            String name,
            String slug,
            String description,
            String status,
            OrgRole orgRole,
            ProjectRole projectRole,
            ProjectCapabilities capabilities,
            long memberCount,
            List<EnvironmentSummary> environments,
            Instant createdAt,
            Instant updatedAt,
            Instant archivedAt
    ) {
    }

    public record ProjectMemberView(UUID userId, String name, String email, ProjectRole projectRole, OrgRole orgRole,
                                    boolean implicitAdmin, Instant joinedAt) {
    }

    public record ProjectMemberCandidate(UUID userId, String name, String email, OrgRole orgRole) {
    }

    public record ProjectMembersView(List<ProjectMemberView> members, List<ProjectMemberCandidate> candidates) {
    }

    public record UpsertProjectMemberRequest(@NotNull UUID userId, @NotNull ProjectRole role) {
    }

    public record UpdateProjectMemberRequest(@NotNull ProjectRole role) {
    }
}
