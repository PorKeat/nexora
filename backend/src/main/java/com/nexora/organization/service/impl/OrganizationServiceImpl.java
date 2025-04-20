package com.nexora.organization.service.impl;

import com.nexora.access.model.EnvironmentAccessInfo;
import com.nexora.access.model.ProjectAccess;
import com.nexora.access.service.AccessService;
import com.nexora.audit.service.AuditService;
import com.nexora.auth.dto.AuthDtos.OrgMembershipView;
import com.nexora.auth.entity.User;
import com.nexora.auth.repository.UserRepository;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.config.AppProperties;
import com.nexora.common.util.Hashes;
import com.nexora.common.util.Slugs;
import com.nexora.common.web.ApiException;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.repository.EnvironmentAccessRepository;
import com.nexora.notifications.service.NotificationService;
import com.nexora.organization.dto.OrganizationDtos.CreateOrganizationRequest;
import com.nexora.organization.dto.OrganizationDtos.InvitationCreatedView;
import com.nexora.organization.dto.OrganizationDtos.InvitationList;
import com.nexora.organization.dto.OrganizationDtos.InvitationPublicView;
import com.nexora.organization.dto.OrganizationDtos.InvitationView;
import com.nexora.organization.dto.OrganizationDtos.InviteRequest;
import com.nexora.organization.dto.OrganizationDtos.OrganizationDetail;
import com.nexora.organization.dto.OrganizationDtos.OrganizationList;
import com.nexora.organization.dto.OrganizationDtos.OrgMemberList;
import com.nexora.organization.dto.OrganizationDtos.OrgMemberView;
import com.nexora.organization.dto.OrganizationDtos.UpdateMemberRoleRequest;
import com.nexora.organization.dto.OrganizationDtos.UpdateOrganizationRequest;
import com.nexora.organization.entity.Organization;
import com.nexora.organization.entity.OrganizationInvitation;
import com.nexora.organization.entity.OrganizationMember;
import com.nexora.organization.model.OrgRole;
import com.nexora.organization.repository.OrganizationInvitationRepository;
import com.nexora.organization.repository.OrganizationMemberRepository;
import com.nexora.organization.repository.OrganizationRepository;
import com.nexora.organization.service.OrganizationService;
import com.nexora.projects.repository.ProjectMemberRepository;
import com.nexora.tokens.repository.ApiTokenRepository;
import com.nexora.variables.repository.EnvironmentVariableAggregate;
import com.nexora.variables.repository.EnvironmentVariableRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class OrganizationServiceImpl implements OrganizationService {

    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository organizationMemberRepository;
    private final OrganizationInvitationRepository invitationRepository;
    private final UserRepository userRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final com.nexora.environments.repository.EnvironmentAccessRepository environmentAccessRepository;
    private final EnvironmentVariableRepository variableRepository;
    private final ApiTokenRepository apiTokenRepository;
    private final AccessService accessService;
    private final AuditService auditService;
    private final NotificationService notificationService;
    private final AppProperties properties;
    private final Clock clock;

    public OrganizationServiceImpl(OrganizationRepository organizationRepository,
                                   OrganizationMemberRepository organizationMemberRepository,
                                   OrganizationInvitationRepository invitationRepository,
                                   UserRepository userRepository,
                                   ProjectMemberRepository projectMemberRepository,
                                   com.nexora.environments.repository.EnvironmentAccessRepository environmentAccessRepository,
                                   EnvironmentVariableRepository variableRepository,
                                   ApiTokenRepository apiTokenRepository,
                                   AccessService accessService,
                                   AuditService auditService,
                                   NotificationService notificationService,
                                   AppProperties properties,
                                   Clock clock) {
        this.organizationRepository = organizationRepository;
        this.organizationMemberRepository = organizationMemberRepository;
        this.invitationRepository = invitationRepository;
        this.userRepository = userRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.environmentAccessRepository = environmentAccessRepository;
        this.variableRepository = variableRepository;
        this.apiTokenRepository = apiTokenRepository;
        this.accessService = accessService;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional
    public OrganizationDetail createOrganization(AuthPrincipal principal, Actor actor, CreateOrganizationRequest request) {
        String name = validateOrgName(request.name());
        Instant now = clock.instant();
        Organization org = new Organization();
        org.setId(UUID.randomUUID());
        org.setName(name);
        org.setSlug(Slugs.uniqueSlug(name, "org", organizationRepository::existsBySlug));
        org.setCreatedBy(principal.userId());
        org.setCreatedAt(now);
        org.setUpdatedAt(now);
        organizationRepository.save(org);
        OrganizationMember member = new OrganizationMember();
        member.setId(UUID.randomUUID());
        member.setOrganizationId(org.getId());
        member.setUserId(principal.userId());
        member.setRole(OrgRole.OWNER);
        member.setCreatedAt(now);
        member.setUpdatedAt(now);
        organizationMemberRepository.save(member);
        auditService.record(actor, org.getId(), null, null, "ORGANIZATION_CREATED", "organization", org.getId(),
                Map.of("name", org.getName(), "slug", org.getSlug()));
        return getOrganization(principal, org.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public OrganizationList listOrganizations(AuthPrincipal principal) {
        List<OrganizationMember> memberships = organizationMemberRepository.findByUserIdOrderByCreatedAtAsc(principal.userId());
        Map<UUID, Organization> orgs = new LinkedHashMap<>();
        organizationRepository.findAllById(memberships.stream().map(OrganizationMember::getOrganizationId).toList())
                .forEach(o -> orgs.put(o.getId(), o));
        List<OrgMembershipView> items = new ArrayList<>();
        for (OrganizationMember membership : memberships) {
            Organization org = orgs.get(membership.getOrganizationId());
            if (org != null) {
                items.add(new OrgMembershipView(org.getId(), org.getName(), org.getSlug(), membership.getRole()));
            }
        }
        return new OrganizationList(items);
    }

    @Override
    @Transactional(readOnly = true)
    public OrganizationDetail getOrganization(AuthPrincipal principal, UUID organizationId) {
        OrganizationMember membership = accessService.requireOrgMember(principal, organizationId);
        Organization org = organizationRepository.findById(organizationId).orElseThrow(() -> ApiException.notFound("Organization"));
        long memberCount = organizationMemberRepository.countByOrganizationId(organizationId);
        List<ProjectAccess> projects = accessService.accessibleProjects(principal, organizationId);
        List<UUID> environmentIds = new ArrayList<>();
        for (ProjectAccess project : projects) {
            for (EnvironmentAccessInfo info : accessService.accessibleEnvironments(project, principal)) {
                environmentIds.add(info.environment().getId());
            }
        }
        long variableCount = 0;
        long secretCount = 0;
        if (!environmentIds.isEmpty()) {
            for (EnvironmentVariableAggregate agg : variableRepository.aggregateByEnvironmentIds(environmentIds)) {
                variableCount += agg.getVariableCount();
                secretCount += agg.getSecretCount();
            }
        }
        return new OrganizationDetail(org.getId(), org.getName(), org.getSlug(), org.getSessionDurationHours(),
                org.getCreatedAt(), org.getUpdatedAt(), membership.getRole(), membership.getRole().isAdmin(),
                memberCount, projects.size(), environmentIds.size(), variableCount, secretCount);
    }

    @Override
    @Transactional
    public OrganizationDetail updateOrganization(AuthPrincipal principal, Actor actor, UUID organizationId,
                                                 UpdateOrganizationRequest request) {
        OrganizationMember membership = accessService.requireOrgRole(principal, organizationId, OrgRole.ADMIN);
        Organization org = organizationRepository.findById(organizationId).orElseThrow(() -> ApiException.notFound("Organization"));
        Map<String, Object> changed = new LinkedHashMap<>();
        if (request.name() != null) {
            String name = validateOrgName(request.name());
            if (!name.equals(org.getName())) {
                org.setName(name);
                changed.put("name", name);
            }
        }
        if (request.sessionDurationHours() != null) {
            if (request.sessionDurationHours() < 1 || request.sessionDurationHours() > 720) {
                throw ApiException.unprocessable("INVALID_SESSION_DURATION", "Session duration must be between 1 and 720 hours");
            }
            if (request.sessionDurationHours() != org.getSessionDurationHours()) {
                org.setSessionDurationHours(request.sessionDurationHours());
                changed.put("sessionDurationHours", request.sessionDurationHours());
            }
        }
        organizationRepository.save(org);
        if (!changed.isEmpty()) {
            auditService.record(actor, organizationId, null, null, "ORGANIZATION_UPDATED", "organization", organizationId, changed);
        }
        return getOrganization(principal, organizationId);
    }

    @Override
    @Transactional(readOnly = true)
    public OrgMemberList listMembers(AuthPrincipal principal, UUID organizationId) {
        accessService.requireOrgMember(principal, organizationId);
        List<OrganizationMember> members = organizationMemberRepository.findByOrganizationIdOrderByCreatedAtAsc(organizationId);
        Map<UUID, User> users = new LinkedHashMap<>();
        userRepository.findAllById(members.stream().map(OrganizationMember::getUserId).toList())
                .forEach(u -> users.put(u.getId(), u));
        List<OrgMemberView> items = new ArrayList<>();
        for (OrganizationMember member : members) {
            User user = users.get(member.getUserId());
            if (user != null) {
                items.add(new OrgMemberView(user.getId(), user.getName(), user.getEmail(), member.getRole(),
                        user.isMfaEnabled(), member.getCreatedAt()));
            }
        }
        return new OrgMemberList(items);
    }

    @Override
    @Transactional
    public OrgMemberView updateMemberRole(AuthPrincipal principal, Actor actor, UUID organizationId, UUID userId,
                                          UpdateMemberRoleRequest request) {
        OrganizationMember actorMembership = accessService.requireOrgRole(principal, organizationId, OrgRole.ADMIN);
        OrganizationMember target = organizationMemberRepository.findByOrganizationIdAndUserId(organizationId, userId)
                .orElseThrow(() -> ApiException.notFound("Member"));
        OrgRole newRole = request.role();
        if (newRole == null) {
            throw ApiException.unprocessable("INVALID_ROLE", "Role is required");
        }
        if ((target.getRole() == OrgRole.OWNER || newRole == OrgRole.OWNER) && actorMembership.getRole() != OrgRole.OWNER) {
            throw ApiException.forbidden("OWNER_ROLE_REQUIRED", "Only an organization owner can grant or change the owner role");
        }
        if (target.getRole() == newRole) {
            return toView(target);
        }
        if (target.getRole() == OrgRole.OWNER && organizationMemberRepository.countByOrganizationIdAndRole(organizationId, OrgRole.OWNER) <= 1) {
            throw ApiException.unprocessable("LAST_OWNER", "An organization must keep at least one owner");
        }
        OrgRole oldRole = target.getRole();
        target.setRole(newRole);
        organizationMemberRepository.save(target);
        auditService.record(actor, organizationId, null, null, "MEMBER_ROLE_CHANGED", "user", userId,
                Map.of("oldRole", oldRole.name(), "newRole", newRole.name()));
        Organization org = organizationRepository.findById(organizationId).orElse(null);
        if (org != null && !userId.equals(actor.userId())) {
            notificationService.notifyUser(userId, organizationId, null, null, "ROLE_CHANGED",
                    "Organization role updated", "You are now " + newRole + " in " + org.getName() + ".", "/app/organization");
        }
        return toView(target);
    }

    @Override
    @Transactional
    public void removeMember(AuthPrincipal principal, Actor actor, UUID organizationId, UUID userId) {
        OrganizationMember actorMembership = accessService.requireOrgRole(principal, organizationId, OrgRole.ADMIN);
        OrganizationMember target = organizationMemberRepository.findByOrganizationIdAndUserId(organizationId, userId)
                .orElseThrow(() -> ApiException.notFound("Member"));
        if (target.getRole() == OrgRole.OWNER && actorMembership.getRole() != OrgRole.OWNER) {
            throw ApiException.forbidden("OWNER_ROLE_REQUIRED", "Only an organization owner can remove another owner");
        }
        if (target.getRole() == OrgRole.OWNER && organizationMemberRepository.countByOrganizationIdAndRole(organizationId, OrgRole.OWNER) <= 1) {
            throw ApiException.unprocessable("LAST_OWNER", "An organization must keep at least one owner");
        }
        Instant now = clock.instant();
        projectMemberRepository.deleteByUserIdInOrganization(userId, organizationId);
        environmentAccessRepository.deleteByUserIdInOrganization(userId, organizationId);
        apiTokenRepository.revokeServiceTokensForOrgMember(userId, organizationId, now);
        organizationMemberRepository.delete(target);
        auditService.record(actor, organizationId, null, null, "MEMBER_REMOVED", "user", userId,
                Map.of("role", target.getRole().name()));
    }

    @Override
    @Transactional
    public InvitationCreatedView createInvitation(AuthPrincipal principal, Actor actor, UUID organizationId, InviteRequest request) {
        OrganizationMember actorMembership = accessService.requireOrgRole(principal, organizationId, OrgRole.ADMIN);
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        OrgRole role = request.role();
        if (role == OrgRole.OWNER && actorMembership.getRole() != OrgRole.OWNER) {
            throw ApiException.forbidden("OWNER_ROLE_REQUIRED", "Only an organization owner can invite another owner");
        }
        User existingUser = userRepository.findByEmail(email).orElse(null);
        if (existingUser != null && organizationMemberRepository.findByOrganizationIdAndUserId(organizationId, existingUser.getId()).isPresent()) {
            throw ApiException.conflict("ALREADY_MEMBER", "This user is already a member of the organization");
        }
        if (invitationRepository.existsByOrganizationIdAndEmailAndAcceptedAtIsNull(organizationId, email)) {
            throw ApiException.conflict("INVITATION_PENDING", "A pending invitation already exists for this email");
        }
        Instant now = clock.instant();
        String raw = Hashes.randomToken(32);
        OrganizationInvitation invitation = new OrganizationInvitation();
        invitation.setId(UUID.randomUUID());
        invitation.setOrganizationId(organizationId);
        invitation.setEmail(email);
        invitation.setRole(role);
        invitation.setTokenHash(Hashes.sha256Hex(raw));
        invitation.setInvitedBy(actor.userId());
        invitation.setExpiresAt(now.plus(Duration.ofHours(Math.max(1, properties.getAuth().getInvitationTtlHours()))));
        invitation.setCreatedAt(now);
        invitationRepository.saveAndFlush(invitation);
        auditService.record(actor, organizationId, null, null, "INVITATION_CREATED", "invitation", invitation.getId(),
                Map.of("email", email, "role", role.name()));
        String base = properties.getAppUrl() == null ? "" : properties.getAppUrl().replaceAll("/+$", "");
        return new InvitationCreatedView(invitation.getId(), email, role, invitation.getExpiresAt(), invitation.getCreatedAt(),
                base + "/invite/" + raw);
    }

    @Override
    @Transactional(readOnly = true)
    public InvitationList listInvitations(AuthPrincipal principal, UUID organizationId) {
        accessService.requireOrgRole(principal, organizationId, OrgRole.ADMIN);
        Instant now = clock.instant();
        List<InvitationView> items = invitationRepository.findByOrganizationIdAndAcceptedAtIsNullOrderByCreatedAtDesc(organizationId).stream()
                .map(i -> new InvitationView(i.getId(), i.getEmail(), i.getRole(), i.getExpiresAt(), i.getCreatedAt(), !i.getExpiresAt().isAfter(now)))
                .toList();
        return new InvitationList(items);
    }

    @Override
    @Transactional
    public void cancelInvitation(AuthPrincipal principal, Actor actor, UUID organizationId, UUID invitationId) {
        accessService.requireOrgRole(principal, organizationId, OrgRole.ADMIN);
        OrganizationInvitation invitation = invitationRepository.findByIdAndOrganizationId(invitationId, organizationId)
                .orElseThrow(() -> ApiException.notFound("Invitation"));
        if (invitation.getAcceptedAt() != null) {
            throw ApiException.conflict("INVITATION_ALREADY_ACCEPTED", "Accepted invitations cannot be cancelled");
        }
        invitationRepository.delete(invitation);
        auditService.record(actor, organizationId, null, null, "INVITATION_CANCELLED", "invitation", invitationId,
                Map.of("email", invitation.getEmail()));
    }

    @Override
    @Transactional(readOnly = true)
    public InvitationPublicView getInvitation(String rawToken) {
        OrganizationInvitation invitation = loadValidInvitation(rawToken, clock.instant());
        Organization org = organizationRepository.findById(invitation.getOrganizationId()).orElseThrow(() -> ApiException.notFound("Organization"));
        return new InvitationPublicView(org.getName(), org.getSlug(), invitation.getEmail(), invitation.getRole(), invitation.getExpiresAt());
    }

    @Override
    @Transactional
    public OrgMembershipView acceptInvitation(AuthPrincipal principal, Actor actor, String rawToken) {
        Instant now = clock.instant();
        OrganizationInvitation invitation = loadValidInvitation(rawToken, now);
        User user = userRepository.findById(principal.userId()).orElseThrow(() -> ApiException.notFound("User"));
        if (!invitation.getEmail().equalsIgnoreCase(user.getEmail())) {
            throw ApiException.forbidden("INVITE_EMAIL_MISMATCH", "This invitation was issued for a different email address");
        }
        OrganizationMember existing = organizationMemberRepository
                .findByOrganizationIdAndUserId(invitation.getOrganizationId(), user.getId()).orElse(null);
        OrganizationMember member;
        if (existing != null) {
            member = existing;
        } else {
            member = new OrganizationMember();
            member.setId(UUID.randomUUID());
            member.setOrganizationId(invitation.getOrganizationId());
            member.setUserId(user.getId());
            member.setRole(invitation.getRole());
            member.setCreatedAt(now);
            member.setUpdatedAt(now);
            organizationMemberRepository.save(member);
        }
        invitation.setAcceptedAt(now);
        invitation.setAcceptedBy(user.getId());
        invitationRepository.save(invitation);
        Organization org = organizationRepository.findById(invitation.getOrganizationId()).orElseThrow(() -> ApiException.notFound("Organization"));
        auditService.record(actor, org.getId(), null, null, "INVITATION_ACCEPTED", "invitation", invitation.getId(),
                Map.of("role", invitation.getRole().name()));
        return new OrgMembershipView(org.getId(), org.getName(), org.getSlug(), member.getRole());
    }

    private OrganizationInvitation loadValidInvitation(String rawToken, Instant now) {
        if (rawToken == null || rawToken.isBlank()) {
            throw ApiException.notFound("Invitation");
        }
        OrganizationInvitation invitation = invitationRepository.findByTokenHash(Hashes.sha256Hex(rawToken.trim()))
                .orElseThrow(() -> ApiException.notFound("Invitation"));
        if (invitation.getAcceptedAt() != null) {
            throw ApiException.gone("INVITATION_ACCEPTED", "This invitation has already been accepted");
        }
        if (!invitation.getExpiresAt().isAfter(now)) {
            throw ApiException.gone("INVITATION_EXPIRED", "This invitation has expired");
        }
        return invitation;
    }

    private OrgMemberView toView(OrganizationMember member) {
        User user = userRepository.findById(member.getUserId()).orElseThrow(() -> ApiException.notFound("Member"));
        return new OrgMemberView(user.getId(), user.getName(), user.getEmail(), member.getRole(), user.isMfaEnabled(), member.getCreatedAt());
    }

    private static String validateOrgName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.length() < 2 || name.length() > 80) {
            throw ApiException.unprocessable("INVALID_ORGANIZATION_NAME", "Organization name must be between 2 and 80 characters");
        }
        return name;
    }
}
