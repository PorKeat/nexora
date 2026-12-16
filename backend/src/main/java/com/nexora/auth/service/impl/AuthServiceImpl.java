package com.nexora.auth.service.impl;

import com.nexora.audit.service.AuditService;
import com.nexora.auth.dto.AuthDtos.ChangePasswordRequest;
import com.nexora.auth.dto.AuthDtos.CliLoginRequest;
import com.nexora.auth.dto.AuthDtos.CliLoginResponse;
import com.nexora.auth.dto.AuthDtos.ForgotPasswordResponse;
import com.nexora.auth.dto.AuthDtos.LoginRequest;
import com.nexora.auth.dto.AuthDtos.MeView;
import com.nexora.auth.dto.AuthDtos.MfaSetupResponse;
import com.nexora.auth.dto.AuthDtos.OrgMembershipView;
import com.nexora.auth.dto.AuthDtos.RegisterRequest;
import com.nexora.auth.dto.AuthDtos.SessionIssue;
import com.nexora.auth.dto.AuthDtos.SessionList;
import com.nexora.auth.dto.AuthDtos.SessionView;
import com.nexora.auth.dto.AuthDtos.UserView;
import com.nexora.auth.entity.MfaRecoveryCode;
import com.nexora.auth.entity.OAuthIdentity;
import com.nexora.auth.entity.PasswordResetToken;
import com.nexora.auth.entity.Session;
import com.nexora.auth.entity.User;
import com.nexora.auth.repository.MfaRecoveryCodeRepository;
import com.nexora.auth.repository.OAuthIdentityRepository;
import com.nexora.auth.repository.PasswordResetTokenRepository;
import com.nexora.auth.repository.SessionRepository;
import com.nexora.auth.repository.UserRepository;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.auth.service.AuthService;
import com.nexora.auth.service.TotpService;
import com.nexora.auth.util.PasswordPolicy;
import com.nexora.common.config.AppProperties;
import com.nexora.common.util.Hashes;
import com.nexora.common.util.Slugs;
import com.nexora.common.web.ApiException;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.common.web.RequestMeta;
import com.nexora.organization.entity.Organization;
import com.nexora.organization.entity.OrganizationInvitation;
import com.nexora.organization.entity.OrganizationMember;
import com.nexora.organization.model.OrgRole;
import com.nexora.organization.repository.OrganizationInvitationRepository;
import com.nexora.organization.repository.OrganizationMemberRepository;
import com.nexora.organization.repository.OrganizationRepository;
import com.nexora.secrets.service.EnvelopeCryptoService;
import com.nexora.tokens.entity.ApiToken;
import com.nexora.tokens.repository.ApiTokenRepository;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class AuthServiceImpl implements AuthService {

    private static final String RECOVERY_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final String EMAIL_PATTERN = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$";
    private final UserRepository userRepository;
    private final OAuthIdentityRepository oauthIdentityRepository;
    private final SessionRepository sessionRepository;
    private final PasswordResetTokenRepository resetTokenRepository;
    private final MfaRecoveryCodeRepository recoveryCodeRepository;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository organizationMemberRepository;
    private final OrganizationInvitationRepository invitationRepository;
    private final ApiTokenRepository apiTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final EnvelopeCryptoService crypto;
    private final TotpService totpService;
    private final AuditService auditService;
    private final AppProperties properties;
    private final Clock clock;

    private final SecureRandom random = new SecureRandom();

    private final String dummyHash;

    public AuthServiceImpl(UserRepository userRepository,
                           OAuthIdentityRepository oauthIdentityRepository,
                           SessionRepository sessionRepository,
                           PasswordResetTokenRepository resetTokenRepository,
                           MfaRecoveryCodeRepository recoveryCodeRepository,
                           OrganizationRepository organizationRepository,
                           OrganizationMemberRepository organizationMemberRepository,
                           OrganizationInvitationRepository invitationRepository,
                           ApiTokenRepository apiTokenRepository,
                           PasswordEncoder passwordEncoder,
                           EnvelopeCryptoService crypto,
                           TotpService totpService,
                           AuditService auditService,
                           AppProperties properties,
                           Clock clock) {
        this.userRepository = userRepository;
        this.oauthIdentityRepository = oauthIdentityRepository;
        this.sessionRepository = sessionRepository;
        this.resetTokenRepository = resetTokenRepository;
        this.recoveryCodeRepository = recoveryCodeRepository;
        this.organizationRepository = organizationRepository;
        this.organizationMemberRepository = organizationMemberRepository;
        this.invitationRepository = invitationRepository;
        this.apiTokenRepository = apiTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.crypto = crypto;
        this.totpService = totpService;
        this.auditService = auditService;
        this.properties = properties;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("nexora-not-a-real-password-2026");
    }

    @Override
    @Transactional
    public SessionIssue register(RegisterRequest request) {
        String email = normalizeEmail(request.email());
        String name = validateName(request.name());
        PasswordPolicy.validateOrThrow(request.password());
        if (userRepository.existsByEmail(email)) {
            throw ApiException.conflict("EMAIL_IN_USE", "An account with this email already exists");
        }
        Instant now = clock.instant();
        OrganizationInvitation invitation = null;
        Organization organization;
        OrgRole role = OrgRole.OWNER;
        if (request.inviteToken() != null && !request.inviteToken().isBlank()) {
            invitation = invitationRepository.findByTokenHash(Hashes.sha256Hex(request.inviteToken().trim()))
                    .orElseThrow(() -> ApiException.unprocessable("INVALID_INVITATION", "Invitation link is invalid"));
            if (invitation.getAcceptedAt() != null) {
                throw ApiException.gone("INVITATION_ACCEPTED", "This invitation has already been accepted");
            }
            if (!invitation.getExpiresAt().isAfter(now)) {
                throw ApiException.gone("INVITATION_EXPIRED", "This invitation has expired");
            }
            if (!invitation.getEmail().equalsIgnoreCase(email)) {
                throw ApiException.unprocessable("INVITE_EMAIL_MISMATCH", "Register with the email address that was invited");
            }
            organization = organizationRepository.findById(invitation.getOrganizationId())
                    .orElseThrow(() -> ApiException.notFound("Organization"));
            role = invitation.getRole();
        } else {
            String orgName = request.organizationName() == null ? "" : request.organizationName().trim();
            if (orgName.length() < 2 || orgName.length() > 80) {
                throw ApiException.unprocessable("INVALID_ORGANIZATION_NAME", "Organization name must be between 2 and 80 characters");
            }
            User user = createUser(email, name, request.password(), now);
            Organization created = createOrganization(orgName, user.getId(), now);
            createMembership(created.getId(), user.getId(), OrgRole.OWNER, now);
            Actor actor = RequestMeta.actor(user.getId(), email, name);
            auditService.record(actor, created.getId(), null, null, "ORGANIZATION_CREATED", "organization", created.getId(),
                    Map.of("name", created.getName(), "slug", created.getSlug()));
            auditService.record(actor, created.getId(), null, null, "REGISTERED", "user", user.getId(), Map.of("method", "password"));
            SessionIssue issue = issueSession(user, now);
            auditService.record(actor, created.getId(), null, null, "LOGIN_SUCCESS", "user", user.getId(),
                    Map.of("method", "password"));
            return issue;
        }

        User user = createUser(email, name, request.password(), now);
        organization = organizationRepository.findById(organization.getId()).orElseThrow(() -> ApiException.notFound("Organization"));
        createMembership(organization.getId(), user.getId(), role, now);
        invitation.setAcceptedAt(now);
        invitation.setAcceptedBy(user.getId());
        invitationRepository.save(invitation);
        Actor actor = RequestMeta.actor(user.getId(), email, name);
        auditService.record(actor, organization.getId(), null, null, "REGISTERED", "user", user.getId(), Map.of("method", "invitation"));
        auditService.record(actor, organization.getId(), null, null, "INVITATION_ACCEPTED", "invitation", invitation.getId(),
                Map.of("role", role.name()));
        SessionIssue issue = issueSession(user, now);
        auditService.record(actor, organization.getId(), null, null, "LOGIN_SUCCESS", "session", user.getId(), Map.of("method", "invitation"));
        return issue;
    }

    @Override
    @Transactional
    public SessionIssue login(LoginRequest request) {
        String email = normalizeEmail(request.email());
        Instant now = clock.instant();
        User user = userRepository.findByEmail(email).orElse(null);
        if (user == null) {
            passwordEncoder.matches(request.password(), dummyHash);
            auditService.recordIndependent(RequestMeta.anonymous(email), null, null, null, "LOGIN_FAILED", "session", null,
                    Map.of("reason", "invalid_credentials"));
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password");
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            auditService.recordIndependent(RequestMeta.anonymous(email), primaryOrganizationId(user.getId()), null, null, "LOGIN_FAILED", "session", null,
                    Map.of("reason", "invalid_credentials"));
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password");
        }
        String method = "password";
        if (user.isMfaEnabled()) {
            if (request.code() == null || request.code().isBlank()) {
                throw ApiException.unauthorized("MFA_REQUIRED", "Enter the code from your authenticator app");
            }
            String secondFactor = verifySecondFactor(user, request.code());
            if (secondFactor == null) {
                auditService.recordIndependent(RequestMeta.anonymous(email), primaryOrganizationId(user.getId()), null, null, "LOGIN_FAILED", "session", null,
                        Map.of("reason", "mfa_failed"));
                throw ApiException.unauthorized("INVALID_MFA_CODE", "The verification code is invalid or has expired");
            }
            method = secondFactor;
        }
        user.setLastLoginAt(now);
        userRepository.save(user);
        SessionIssue issue = issueSession(user, now);
        Actor actor = RequestMeta.actor(user.getId(), user.getEmail(), user.getName());
        auditService.record(actor, primaryOrganizationId(user.getId()), null, null, "LOGIN_SUCCESS", "session", user.getId(),
                Map.of("method", method));
        return issue;
    }

    @Override
    @Transactional
    public SessionIssue oauthLogin(String provider, String providerSubject, String email, String name) {
        String normalizedProvider = provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT);
        if (!normalizedProvider.equals("google") && !normalizedProvider.equals("github")) {
            throw ApiException.unprocessable("UNSUPPORTED_OAUTH_PROVIDER", "Unsupported sign-in provider");
        }
        if (providerSubject == null || providerSubject.isBlank() || providerSubject.length() > 255) {
            throw ApiException.unprocessable("INVALID_OAUTH_SUBJECT", "The sign-in provider returned an invalid account identifier");
        }
        String normalizedEmail = normalizeEmail(email);
        String displayName = oauthDisplayName(name, normalizedEmail);
        Instant now = clock.instant();
        OAuthIdentity identity = oauthIdentityRepository
                .findByProviderAndProviderSubject(normalizedProvider, providerSubject.trim())
                .orElse(null);
        User user;
        boolean created = false;
        if (identity != null) {
            user = userRepository.findById(identity.getUserId())
                    .orElseThrow(() -> ApiException.unauthorized("OAUTH_ACCOUNT_UNAVAILABLE", "The linked account is no longer available"));
            requireOAuthMfaPolicy(user);
            identity.setEmail(normalizedEmail);
            identity.setLastLoginAt(now);
            oauthIdentityRepository.save(identity);
        } else {
            user = userRepository.findByEmail(normalizedEmail).orElse(null);
            if (user == null) {
                user = new User();
                user.setId(UUID.randomUUID());
                user.setEmail(normalizedEmail);
                user.setName(displayName);
                // OAuth-only accounts receive an unguessable local password hash so password login never succeeds.
                user.setPasswordHash(passwordEncoder.encode(Hashes.randomToken(48)));
                user.setCreatedAt(now);
                user.setUpdatedAt(now);
                user = userRepository.saveAndFlush(user);
                created = true;
            } else {
                requireOAuthMfaPolicy(user);
            }
            OAuthIdentity linked = new OAuthIdentity();
            linked.setId(UUID.randomUUID());
            linked.setUserId(user.getId());
            linked.setProvider(normalizedProvider);
            linked.setProviderSubject(providerSubject.trim());
            linked.setEmail(normalizedEmail);
            linked.setCreatedAt(now);
            linked.setLastLoginAt(now);
            oauthIdentityRepository.save(linked);
        }
        user.setLastLoginAt(now);
        userRepository.save(user);
        SessionIssue issue = issueSession(user, now);
        Actor actor = RequestMeta.actor(user.getId(), user.getEmail(), user.getName());
        String method = "oauth_" + normalizedProvider;
        if (created) {
            auditService.record(actor, null, null, null, "REGISTERED", "user", user.getId(), Map.of("method", method));
        }
        auditService.record(actor, primaryOrganizationId(user.getId()), null, null, "LOGIN_SUCCESS", "session", user.getId(),
                Map.of("method", method));
        return issue;
    }

    /**
     * OAuth establishes control of the provider account, not the local TOTP factor.
     * Accounts with MFA enabled must complete the local password + authenticator flow.
     */
    private static void requireOAuthMfaPolicy(User user) {
        if (user.isMfaEnabled()) {
            throw ApiException.unauthorized("MFA_REQUIRED",
                    "This account requires password and authenticator sign-in");
        }
    }

    private static String oauthDisplayName(String name, String email) {
        String trimmed = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (trimmed.isEmpty()) {
            int at = email.indexOf('@');
            trimmed = at > 0 ? email.substring(0, at) : email;
        }
        return trimmed.length() > 120 ? trimmed.substring(0, 120) : trimmed;
    }

    @Override
    @Transactional
    public CliLoginResponse cliLogin(CliLoginRequest request) {
        String email = normalizeEmail(request.email());
        Instant now = clock.instant();
        User user = userRepository.findByEmail(email).orElse(null);
        if (user == null) {
            passwordEncoder.matches(request.password(), dummyHash);
            auditService.recordIndependent(RequestMeta.anonymous(email), null, null, null, "CLI_LOGIN_FAILED", "api_token", null,
                    Map.of("reason", "invalid_credentials"));
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password");
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            auditService.recordIndependent(RequestMeta.anonymous(email), primaryOrganizationId(user.getId()), null, null, "CLI_LOGIN_FAILED", "api_token", null,
                    Map.of("reason", "invalid_credentials"));
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password");
        }
        if (user.isMfaEnabled()) {
            if (request.code() == null || request.code().isBlank()) {
                throw ApiException.unauthorized("MFA_REQUIRED", "Enter the code from your authenticator app");
            }
            String secondFactor = verifySecondFactor(user, request.code());
            if (secondFactor == null) {
                auditService.recordIndependent(RequestMeta.anonymous(email), primaryOrganizationId(user.getId()), null, null, "CLI_LOGIN_FAILED", "api_token", null,
                        Map.of("reason", "mfa_failed"));
                throw ApiException.unauthorized("INVALID_MFA_CODE", "The verification code is invalid or has expired");
            }
        }
        String raw = "nexora_" + Hashes.randomToken(32);
        ApiToken token = new ApiToken();
        token.setId(UUID.randomUUID());
        token.setUserId(user.getId());
        token.setName(request.tokenName() == null || request.tokenName().isBlank() ? "Nexora CLI" : request.tokenName().trim());
        token.setTokenType(ApiToken.TYPE_CLI);
        token.setTokenPrefix(raw.substring(0, 15));
        token.setTokenHash(Hashes.sha256Hex(raw));
        token.setScopes(new ArrayList<>(List.of("cli", "sync:read", "sync:write")));
        token.setExpiresAt(now.plus(Duration.ofDays(Math.max(1, properties.getAuth().getCliTokenTtlDays()))));
        token.setCreatedAt(now);
        apiTokenRepository.save(token);
        user.setLastLoginAt(now);
        userRepository.save(user);
        Actor actor = RequestMeta.actor(user.getId(), user.getEmail(), user.getName());
        auditService.record(actor, primaryOrganizationId(user.getId()), null, null, "CLI_LOGIN", "api_token", token.getId(),
                Map.of("tokenPrefix", token.getTokenPrefix(), "name", token.getName(), "expiresAt", token.getExpiresAt().toString()));
        return new CliLoginResponse(raw, token.getTokenPrefix(), token.getExpiresAt(), UserView.from(user), membershipsFor(user.getId()));
    }

    @Override
    @Transactional
    public void logout(AuthPrincipal principal) {
        if (principal.sessionId() != null) {
            sessionRepository.findById(principal.sessionId()).ifPresent(session -> {
                if (session.getRevokedAt() == null) {
                    session.setRevokedAt(clock.instant());
                    sessionRepository.save(session);
                }
            });
        }
        auditService.record(RequestMeta.actor(principal), primaryOrganizationId(principal.userId()), null, null,
                "LOGOUT", "session", principal.sessionId(), Map.of());
    }

    @Override
    @Transactional
    public void cliLogout(AuthPrincipal principal) {
        if (principal.tokenId() == null) {
            throw ApiException.badRequest("NOT_A_TOKEN", "This endpoint requires an API token");
        }
        apiTokenRepository.findById(principal.tokenId()).ifPresent(token -> {
            if (token.getRevokedAt() == null) {
                token.setRevokedAt(clock.instant());
                apiTokenRepository.save(token);
            }
        });
        auditService.record(RequestMeta.actor(principal), primaryOrganizationId(principal.userId()), null, null,
                "CLI_LOGOUT", "api_token", principal.tokenId(), Map.of());
    }

    @Override
    @Transactional(readOnly = true)
    public MeView me(AuthPrincipal principal) {
        User user = requireUser(principal.userId());
        return new MeView(UserView.from(user), membershipsFor(user.getId()));
    }

    @Override
    @Transactional(readOnly = true)
    public SessionList sessions(AuthPrincipal principal) {
        Instant now = clock.instant();
        List<SessionView> items = sessionRepository.findByUserIdOrderByCreatedAtDesc(principal.userId()).stream()
                .filter(s -> s.getRevokedAt() == null && s.getExpiresAt().isAfter(now))
                .map(s -> new SessionView(s.getId(), s.getIpAddress(), s.getUserAgent(), s.getCreatedAt(), s.getLastUsedAt(),
                        s.getExpiresAt(), s.getId().equals(principal.sessionId())))
                .toList();
        return new SessionList(items);
    }

    @Override
    @Transactional
    public void revokeSession(AuthPrincipal principal, UUID sessionId) {
        Session session = sessionRepository.findByIdAndUserId(sessionId, principal.userId())
                .orElseThrow(() -> ApiException.notFound("Session"));
        if (session.getRevokedAt() == null) {
            session.setRevokedAt(clock.instant());
            sessionRepository.save(session);
            auditService.record(RequestMeta.actor(principal), primaryOrganizationId(principal.userId()), null, null,
                    "SESSION_REVOKED", "session", sessionId, Map.of());
        }
    }

    @Override
    @Transactional
    public int revokeOtherSessions(AuthPrincipal principal) {
        int count = sessionRepository.revokeAllExcept(principal.userId(), principal.sessionId(), clock.instant());
        auditService.record(RequestMeta.actor(principal), primaryOrganizationId(principal.userId()), null, null,
                "SESSION_REVOKED_OTHERS", "user", principal.userId(), Map.of("count", count));
        return count;
    }

    @Override
    @Transactional
    public UserView updateProfile(AuthPrincipal principal, String name) {
        User user = requireUser(principal.userId());
        user.setName(validateName(name));
        userRepository.save(user);
        auditService.record(RequestMeta.actor(principal), primaryOrganizationId(principal.userId()), null, null,
                "PROFILE_UPDATED", "user", user.getId(), Map.of());
        return UserView.from(user);
    }

    @Override
    @Transactional
    public void changePassword(AuthPrincipal principal, ChangePasswordRequest request) {
        User user = requireUser(principal.userId());
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw ApiException.unprocessable("INVALID_CURRENT_PASSWORD", "Current password is incorrect");
        }
        PasswordPolicy.validateOrThrow(request.newPassword());
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw ApiException.unprocessable("PASSWORD_REUSE", "New password must differ from the current password");
        }
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        userRepository.save(user);
        Instant now = clock.instant();
        sessionRepository.revokeAllExcept(user.getId(), principal.sessionId(), now);
        resetTokenRepository.invalidateAllForUser(user.getId(), now);
        int revokedTokens = apiTokenRepository.revokeAllForUser(user.getId(), now);
        auditService.record(RequestMeta.actor(principal), primaryOrganizationId(user.getId()), null, null,
                "PASSWORD_CHANGED", "user", user.getId(), Map.of("revokedApiTokens", revokedTokens));
    }

    @Override
    @Transactional
    public ForgotPasswordResponse forgotPassword(String rawEmail) {
        String email = normalizeEmail(rawEmail);
        Instant now = clock.instant();
        User user = userRepository.findByEmail(email).orElse(null);
        String devUrl = null;
        if (user != null) {
            String raw = Hashes.randomToken(32);
            PasswordResetToken token = new PasswordResetToken();
            token.setId(UUID.randomUUID());
            token.setUserId(user.getId());
            token.setTokenHash(Hashes.sha256Hex(raw));
            token.setExpiresAt(now.plus(Duration.ofMinutes(Math.max(5, properties.getAuth().getResetTokenTtlMinutes()))));
            token.setCreatedAt(now);
            resetTokenRepository.save(token);
            auditService.record(RequestMeta.anonymous(email), primaryOrganizationId(user.getId()), null, null,
                    "PASSWORD_RESET_REQUESTED", "user", user.getId(), Map.of());
            String base = properties.getAppUrl() == null ? "" : properties.getAppUrl().replaceAll("/+$", "");
            String url = base + "/reset-password?token=" + raw;
            if (properties.getAuth().isExposeResetToken()) {
                devUrl = url;
            }
            // An SMTP/mail adapter can be plugged in here for production delivery. The raw token is never logged.
        }
        return new ForgotPasswordResponse("If an account exists for that email, a password reset link has been issued.", devUrl);
    }

    @Override
    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        Instant now = clock.instant();
        PasswordResetToken token = resetTokenRepository.findByTokenHashForUpdate(Hashes.sha256Hex(rawToken.trim()))
                .orElseThrow(() -> ApiException.unprocessable("INVALID_RESET_TOKEN", "This password reset link is invalid or has expired"));
        if (token.getUsedAt() != null || !token.getExpiresAt().isAfter(now)) {
            throw ApiException.unprocessable("INVALID_RESET_TOKEN", "This password reset link is invalid or has expired");
        }
        PasswordPolicy.validateOrThrow(newPassword);
        User user = requireUser(token.getUserId());
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        token.setUsedAt(now);
        resetTokenRepository.save(token);
        resetTokenRepository.invalidateAllForUser(user.getId(), now);
        sessionRepository.revokeAll(user.getId(), now);
        int revokedTokens = apiTokenRepository.revokeAllForUser(user.getId(), now);
        auditService.record(RequestMeta.anonymous(user.getEmail()), primaryOrganizationId(user.getId()), null, null,
                "PASSWORD_RESET_COMPLETED", "user", user.getId(), Map.of("revokedApiTokens", revokedTokens));
    }

    @Override
    @Transactional
    public MfaSetupResponse mfaSetup(AuthPrincipal principal) {
        User user = requireUser(principal.userId());
        if (user.isMfaEnabled()) {
            throw ApiException.conflict("MFA_ALREADY_ENABLED", "Multi-factor authentication is already enabled");
        }
        String secret = totpService.generateSecret();
        Instant now = clock.instant();
        EnvelopeCryptoService.DirectCiphertext encrypted = crypto.encryptWithKek(mfaAad(user.getId()), secret);
        user.setMfaPendingCiphertext(encrypted.ciphertext());
        user.setMfaPendingNonce(encrypted.nonce());
        user.setMfaPendingKekId(encrypted.kekId());
        user.setMfaPendingCreatedAt(now);
        userRepository.save(user);
        return new MfaSetupResponse(secret, totpService.otpauthUri(user.getEmail(), secret));
    }

    @Override
    @Transactional
    public List<String> mfaConfirm(AuthPrincipal principal, String code) {
        User user = requireUser(principal.userId());
        if (user.isMfaEnabled()) {
            throw ApiException.conflict("MFA_ALREADY_ENABLED", "Multi-factor authentication is already enabled");
        }
        if (user.getMfaPendingCiphertext() == null || user.getMfaPendingCreatedAt() == null
                || user.getMfaPendingCreatedAt().plus(Duration.ofMinutes(10)).isBefore(clock.instant())) {
            throw ApiException.unprocessable("MFA_SETUP_EXPIRED", "Start MFA setup again to get a fresh secret");
        }
        String secret = crypto.decryptWithKek(mfaAad(user.getId()), user.getMfaPendingCiphertext(),
                user.getMfaPendingNonce(), user.getMfaPendingKekId());
        if (!totpService.verify(secret, code)) {
            throw ApiException.unprocessable("INVALID_MFA_CODE", "The verification code is invalid");
        }
        user.setMfaEnabled(true);
        user.setMfaSecretCiphertext(user.getMfaPendingCiphertext());
        user.setMfaSecretNonce(user.getMfaPendingNonce());
        user.setMfaKekId(user.getMfaPendingKekId());
        user.setMfaPendingCiphertext(null);
        user.setMfaPendingNonce(null);
        user.setMfaPendingKekId(null);
        user.setMfaPendingCreatedAt(null);
        userRepository.save(user);
        recoveryCodeRepository.deleteByUserId(user.getId());
        List<String> plainCodes = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String codeValue = generateRecoveryCode();
            plainCodes.add(codeValue);
            MfaRecoveryCode entity = new MfaRecoveryCode();
            entity.setId(UUID.randomUUID());
            entity.setUserId(user.getId());
            entity.setCodeHash(Hashes.sha256Hex(normalizeRecoveryCode(codeValue)));
            entity.setCreatedAt(clock.instant());
            recoveryCodeRepository.save(entity);
        }
        auditService.record(RequestMeta.actor(principal), primaryOrganizationId(user.getId()), null, null,
                "MFA_ENABLED", "user", user.getId(), Map.of());
        return plainCodes;
    }

    @Override
    @Transactional
    public void mfaDisable(AuthPrincipal principal, String password, String code) {
        User user = requireUser(principal.userId());
        if (!user.isMfaEnabled()) {
            throw ApiException.conflict("MFA_NOT_ENABLED", "Multi-factor authentication is not enabled");
        }
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw ApiException.unprocessable("INVALID_PASSWORD", "Password is incorrect");
        }
        if (verifySecondFactor(user, code) == null) {
            throw ApiException.unprocessable("INVALID_MFA_CODE", "The verification code is invalid or has expired");
        }
        user.setMfaEnabled(false);
        user.setMfaSecretCiphertext(null);
        user.setMfaSecretNonce(null);
        user.setMfaKekId(null);
        userRepository.save(user);
        recoveryCodeRepository.deleteByUserId(user.getId());
        auditService.record(RequestMeta.actor(principal), primaryOrganizationId(user.getId()), null, null,
                "MFA_DISABLED", "user", user.getId(), Map.of());
    }

    // --- internal helpers ---

    private User createUser(String email, String name, String password, Instant now) {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setName(name);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        return userRepository.saveAndFlush(user);
    }

    private Organization createOrganization(String name, UUID userId, Instant now) {
        Organization org = new Organization();
        org.setId(UUID.randomUUID());
        org.setName(name);
        org.setSlug(Slugs.uniqueSlug(name, "org", organizationRepository::existsBySlug));
        org.setCreatedBy(userId);
        org.setCreatedAt(now);
        org.setUpdatedAt(now);
        return organizationRepository.saveAndFlush(org);
    }

    private void createMembership(UUID orgId, UUID userId, OrgRole role, Instant now) {
        OrganizationMember member = new OrganizationMember();
        member.setId(UUID.randomUUID());
        member.setOrganizationId(orgId);
        member.setUserId(userId);
        member.setRole(role);
        member.setCreatedAt(now);
        member.setUpdatedAt(now);
        organizationMemberRepository.save(member);
    }

    private SessionIssue issueSession(User user, Instant now) {
        List<OrganizationMember> memberships = organizationMemberRepository.findByUserIdOrderByCreatedAtAsc(user.getId());
        long hours = 168;
        if (!memberships.isEmpty()) {
            Map<UUID, Organization> orgs = new LinkedHashMap<>();
            organizationRepository.findAllById(memberships.stream().map(OrganizationMember::getOrganizationId).toList())
                    .forEach(o -> orgs.put(o.getId(), o));
            hours = memberships.stream().map(m -> orgs.get(m.getOrganizationId()))
                    .filter(java.util.Objects::nonNull)
                    .mapToLong(Organization::getSessionDurationHours)
                    .min().orElse(168);
        }
        String rawToken = Hashes.randomToken(32);
        String rawCsrf = Hashes.randomToken(32);
        Session session = new Session();
        session.setId(UUID.randomUUID());
        session.setUserId(user.getId());
        session.setTokenHash(Hashes.sha256Hex(rawToken));
        session.setCsrfTokenHash(Hashes.sha256Hex(rawCsrf));
        Actor anonymous = RequestMeta.anonymous(user.getEmail());
        session.setIpAddress(anonymous.ipAddress());
        session.setUserAgent(anonymous.userAgent());
        session.setCreatedAt(now);
        session.setLastUsedAt(now);
        session.setExpiresAt(now.plus(Duration.ofHours(hours)));
        sessionRepository.save(session);
        return new SessionIssue(rawToken, rawCsrf, session.getExpiresAt(), new MeView(UserView.from(user), membershipsFor(user.getId())));
    }

    private List<OrgMembershipView> membershipsFor(UUID userId) {
        List<OrganizationMember> memberships = organizationMemberRepository.findByUserIdOrderByCreatedAtAsc(userId);
        Map<UUID, Organization> byId = new LinkedHashMap<>();
        organizationRepository.findAllById(memberships.stream().map(OrganizationMember::getOrganizationId).toList())
                .forEach(o -> byId.put(o.getId(), o));
        List<OrgMembershipView> views = new ArrayList<>();
        for (OrganizationMember member : memberships) {
            Organization org = byId.get(member.getOrganizationId());
            if (org != null) {
                views.add(new OrgMembershipView(org.getId(), org.getName(), org.getSlug(), member.getRole()));
            }
        }
        return views;
    }

    private UUID primaryOrganizationId(UUID userId) {
        return organizationMemberRepository.findByUserIdOrderByCreatedAtAsc(userId).stream()
                .findFirst().map(OrganizationMember::getOrganizationId).orElse(null);
    }

    private String verifySecondFactor(User user, String code) {
        if (code == null || code.isBlank() || !user.isMfaEnabled()) {
            return null;
        }
        String trimmed = code.trim();
        if (trimmed.matches("\\d{6}")) {
            try {
                String secret = crypto.decryptWithKek(mfaAad(user.getId()), user.getMfaSecretCiphertext(),
                        user.getMfaSecretNonce(), user.getMfaKekId());
                return totpService.verify(secret, trimmed) ? "totp" : null;
            } catch (RuntimeException e) {
                return null;
            }
        }
        String normalized = normalizeRecoveryCode(trimmed);
        if (normalized.length() < 6) {
            return null;
        }
        String candidateHash = Hashes.sha256Hex(normalized);
        for (MfaRecoveryCode recovery : recoveryCodeRepository.findByUserIdAndUsedAtIsNull(user.getId())) {
            if (Hashes.constantTimeEquals(recovery.getCodeHash(), candidateHash)) {
                recovery.setUsedAt(clock.instant());
                recoveryCodeRepository.save(recovery);
                return "recovery_code";
            }
        }
        return null;
    }

    private String generateRecoveryCode() {
        StringBuilder sb = new StringBuilder(11);
        for (int i = 0; i < 10; i++) {
            if (i == 5) {
                sb.append('-');
            }
            sb.append(RECOVERY_ALPHABET.charAt(random.nextInt(RECOVERY_ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String normalizeRecoveryCode(String code) {
        return code == null ? "" : code.replace("-", "").replace(" ", "").toLowerCase(Locale.ROOT);
    }

    private static String mfaAad(UUID userId) {
        return "nexora:mfa:" + userId;
    }

    private User requireUser(UUID userId) {
        return userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
    }

    private static String normalizeEmail(String email) {
        if (email == null) {
            throw ApiException.unprocessable("INVALID_EMAIL", "A valid email address is required");
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() > 320 || !normalized.matches(EMAIL_PATTERN)) {
            throw ApiException.unprocessable("INVALID_EMAIL", "A valid email address is required");
        }
        return normalized;
    }

    private static String validateName(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty() || trimmed.length() > 120) {
            throw ApiException.unprocessable("INVALID_NAME", "Name must be between 1 and 120 characters");
        }
        return trimmed;
    }
}
