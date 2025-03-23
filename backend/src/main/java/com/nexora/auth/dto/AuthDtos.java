package com.nexora.auth.dto;

import com.nexora.auth.entity.User;

import com.nexora.organization.model.OrgRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Size(max = 128) String password,
            @Size(max = 80) String organizationName,
            @Size(max = 256) String inviteToken
    ) {
    }

    public record LoginRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 128) String password,
            @Size(max = 32) String code
    ) {
    }

    public record CliLoginRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 128) String password,
            @Size(max = 32) String code,
            @Size(max = 80) String tokenName
    ) {
    }

    public record UserView(UUID id, String email, String name, boolean mfaEnabled, Instant createdAt, Instant lastLoginAt) {
        public static UserView from(User user) {
            return new UserView(user.getId(), user.getEmail(), user.getName(), user.isMfaEnabled(), user.getCreatedAt(), user.getLastLoginAt());
        }
    }

    public record OrgMembershipView(UUID id, String name, String slug, OrgRole role) {
    }

    public record MeView(UserView user, List<OrgMembershipView> organizations) {
    }

    public record SessionView(UUID id, String ipAddress, String userAgent, Instant createdAt, Instant lastUsedAt,
                              Instant expiresAt, boolean current) {
    }

    public record SessionList(List<SessionView> items) {
    }

    public record UpdateProfileRequest(@NotBlank @Size(max = 120) String name) {
    }

    public record ChangePasswordRequest(@NotBlank @Size(max = 128) String currentPassword,
                                        @NotBlank @Size(max = 128) String newPassword) {
    }

    public record ForgotPasswordRequest(@NotBlank @Email @Size(max = 320) String email) {
    }

    public record ForgotPasswordResponse(String message, String devResetUrl) {
    }

    public record ResetPasswordRequest(@NotBlank @Size(max = 256) String token,
                                       @NotBlank @Size(max = 128) String newPassword) {
    }

    public record MfaSetupResponse(String secret, String otpauthUri) {
    }

    public record MfaConfirmRequest(@NotBlank @Size(max = 32) String code) {
    }

    public record MfaConfirmResponse(List<String> recoveryCodes) {
    }

    public record MfaDisableRequest(@NotBlank @Size(max = 128) String password, @NotBlank @Size(max = 32) String code) {
    }

    public record CliLoginResponse(String token, String tokenPrefix, Instant expiresAt, UserView user,
                                   List<OrgMembershipView> organizations) {
    }

    public record SessionIssue(String sessionToken, String csrfToken, Instant expiresAt, MeView me) {
    }
}
