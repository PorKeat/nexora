package com.nexora.organization.dto;

import com.nexora.organization.model.OrgRole;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class OrganizationDtos {

    private OrganizationDtos() {
    }

    public record OrganizationDetail(
            UUID id,
            String name,
            String slug,
            int sessionDurationHours,
            Instant createdAt,
            Instant updatedAt,
            OrgRole role,
            boolean canManage,
            long memberCount,
            long projectCount,
            long environmentCount,
            long variableCount,
            long secretCount
    ) {
    }

    public record UpdateOrganizationRequest(
            @Size(max = 80) String name,
            @Min(1) @Max(720) Integer sessionDurationHours
    ) {
    }

    public record CreateOrganizationRequest(@NotBlank @Size(min = 2, max = 80) String name) {
    }

    public record OrganizationList(java.util.List<com.nexora.auth.dto.AuthDtos.OrgMembershipView> items) {
    }

    public record OrgMemberView(UUID userId, String name, String email, OrgRole role, boolean mfaEnabled, Instant joinedAt) {
    }

    public record OrgMemberList(java.util.List<OrgMemberView> items) {
    }

    public record UpdateMemberRoleRequest(@NotNull OrgRole role) {
    }

    public record InviteRequest(@NotBlank @Email @Size(max = 320) String email, @NotNull OrgRole role) {
    }

    public record InvitationView(UUID id, String email, OrgRole role, Instant expiresAt, Instant createdAt, boolean expired) {
    }

    public record InvitationList(java.util.List<InvitationView> items) {
    }

    public record InvitationCreatedView(UUID id, String email, OrgRole role, Instant expiresAt, Instant createdAt, String inviteUrl) {
    }

    public record InvitationPublicView(String organizationName, String organizationSlug, String email, OrgRole role, Instant expiresAt) {
    }
}
