package com.nexora.environments.service.impl;

import com.nexora.access.model.EnvironmentAccessInfo;
import com.nexora.access.model.ProjectAccess;
import com.nexora.access.service.AccessService;
import com.nexora.audit.service.AuditService;
import com.nexora.auth.entity.User;
import com.nexora.auth.repository.UserRepository;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.config.AppProperties;
import com.nexora.common.util.Slugs;
import com.nexora.common.web.ApiException;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.dto.EnvironmentDtos.AccessEnvironmentView;
import com.nexora.environments.dto.EnvironmentDtos.AccessibleProjectAccess;
import com.nexora.environments.dto.EnvironmentDtos.AccessOverview;
import com.nexora.environments.dto.EnvironmentDtos.CompareEntry;
import com.nexora.environments.dto.EnvironmentDtos.CompareEnvironmentRef;
import com.nexora.environments.dto.EnvironmentDtos.CompareSummary;
import com.nexora.environments.dto.EnvironmentDtos.CompareView;
import com.nexora.environments.dto.EnvironmentDtos.CreateEnvironmentRequest;
import com.nexora.environments.dto.EnvironmentDtos.EnvGrantView;
import com.nexora.environments.dto.EnvironmentDtos.EnvironmentAccessView;
import com.nexora.environments.dto.EnvironmentDtos.EnvironmentDetail;
import com.nexora.environments.dto.EnvironmentDtos.ProjectMemberEnvAccess;
import com.nexora.environments.dto.EnvironmentDtos.SetEnvironmentAccessRequest;
import com.nexora.environments.dto.EnvironmentDtos.UpdateEnvironmentRequest;
import com.nexora.environments.entity.Environment;
import com.nexora.environments.entity.EnvironmentAccess;
import com.nexora.environments.model.AccessMode;
import com.nexora.environments.model.EnvAccessLevel;
import com.nexora.environments.model.EnvironmentType;
import com.nexora.environments.model.RevealPolicy;
import com.nexora.environments.repository.EnvironmentAccessRepository;
import com.nexora.environments.repository.EnvironmentRepository;
import com.nexora.environments.service.EnvironmentService;
import com.nexora.notifications.service.NotificationService;
import com.nexora.organization.entity.OrganizationMember;
import com.nexora.organization.model.OrgRole;
import com.nexora.organization.repository.OrganizationMemberRepository;
import com.nexora.projects.entity.Project;
import com.nexora.projects.entity.ProjectMember;
import com.nexora.projects.model.ProjectRole;
import com.nexora.projects.repository.ProjectMemberRepository;
import com.nexora.realtime.RealtimeNotifier;
import com.nexora.secrets.service.EnvelopeCryptoService;
import com.nexora.variables.entity.EnvironmentVariable;
import com.nexora.variables.repository.EnvironmentVariableRepository;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

@Service
public class EnvironmentServiceImpl implements EnvironmentService {

    private final EnvironmentRepository environmentRepository;
    private final EntityManager entityManager;
    private final EnvironmentAccessRepository environmentAccessRepository;
    private final EnvironmentVariableRepository variableRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final OrganizationMemberRepository organizationMemberRepository;
    private final UserRepository userRepository;
    private final AccessService accessService;
    private final EnvelopeCryptoService crypto;
    private final AuditService auditService;
    private final NotificationService notificationService;
    private final RealtimeNotifier realtimeNotifier;
    private final AppProperties properties;
    private final Clock clock;

    public EnvironmentServiceImpl(EnvironmentRepository environmentRepository,
                                  EntityManager entityManager,
                                  EnvironmentAccessRepository environmentAccessRepository,
                                  EnvironmentVariableRepository variableRepository,
                                  ProjectMemberRepository projectMemberRepository,
                                  OrganizationMemberRepository organizationMemberRepository,
                                  UserRepository userRepository,
                                  AccessService accessService,
                                  EnvelopeCryptoService crypto,
                                  AuditService auditService,
                                  NotificationService notificationService,
                                  RealtimeNotifier realtimeNotifier,
                                  AppProperties properties,
                                  Clock clock) {
        this.environmentRepository = environmentRepository;
        this.entityManager = entityManager;
        this.environmentAccessRepository = environmentAccessRepository;
        this.variableRepository = variableRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.organizationMemberRepository = organizationMemberRepository;
        this.userRepository = userRepository;
        this.accessService = accessService;
        this.crypto = crypto;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.realtimeNotifier = realtimeNotifier;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional
    public EnvironmentDetail createEnvironment(AuthPrincipal principal, Actor actor, UUID projectId, CreateEnvironmentRequest request) {
        ProjectAccess projectAccess = accessService.requireProject(principal, projectId);
        Project project = projectAccess.project();
        if (projectAccess.archived()) {
            throw ApiException.unprocessable("PROJECT_ARCHIVED", "Restore the project before adding environments");
        }
        if (environmentRepository.countByProjectId(projectId) >= properties.getLimits().getMaxEnvironmentsPerProject()) {
            throw ApiException.unprocessable("ENVIRONMENT_LIMIT_REACHED", "Project has reached the environment limit");
        }
        String name = validateEnvironmentName(request.name());
        String requestedSlug = request.slug() == null || request.slug().isBlank() ? null : request.slug().trim().toLowerCase(Locale.ROOT);
        if (requestedSlug != null && !requestedSlug.matches("^[a-z0-9][a-z0-9-]{0,58}$")) {
            throw ApiException.unprocessable("INVALID_SLUG", "Slug must contain lowercase letters, digits, and hyphens");
        }
        String slug = Slugs.uniqueSlug(requestedSlug != null ? requestedSlug : name, "env",
                candidate -> environmentRepository.existsByProjectIdAndSlug(projectId, candidate));
        Instant now = clock.instant();
        Environment env = new Environment();
        env.setId(UUID.randomUUID());
        env.setProjectId(projectId);
        env.setName(name);
        env.setSlug(slug);
        EnvironmentType type = request.type() == null ? EnvironmentType.CUSTOM : request.type();
        AccessMode accessMode = request.accessMode() == null ? defaultPolicy(type).accessMode() : request.accessMode();
        RevealPolicy revealPolicy = request.revealPolicy() == null
                ? defaultRevealPolicy(type, accessMode)
                : request.revealPolicy();
        env.setType(type);
        env.setDescription(request.description() == null ? "" : trimDescription(request.description()));
        env.setAccessMode(accessMode);
        env.setRevealPolicy(revealPolicy);
        env.setPosition(environmentRepository.maxPosition(projectId) + 1);
        env.setVersion(0);
        env.setCreatedBy(actor.userId());
        env.setCreatedAt(now);
        env.setUpdatedAt(now);
        environmentRepository.save(env);

        // The creator keeps access to a restricted environment through an explicit grant.
        // Developers get developer access; project viewers get a read-only viewer grant.
        EnvAccessLevel creatorGrantLevel = null;
        if (env.getAccessMode() == AccessMode.RESTRICTED) {
            if (projectAccess.projectRole() == ProjectRole.DEVELOPER) {
                creatorGrantLevel = EnvAccessLevel.DEVELOPER;
            } else if (projectAccess.projectRole() == ProjectRole.VIEWER) {
                creatorGrantLevel = EnvAccessLevel.VIEWER;
            }
        }
        if (creatorGrantLevel != null) {
            EnvironmentAccess grant = new EnvironmentAccess();
            grant.setId(UUID.randomUUID());
            grant.setEnvironmentId(env.getId());
            grant.setUserId(principal.userId());
            grant.setAccessLevel(creatorGrantLevel);
            grant.setCanRevealSecrets(false);
            grant.setCreatedBy(actor.userId());
            grant.setCreatedAt(now);
            grant.setUpdatedAt(now);
            environmentAccessRepository.save(grant);
        }
        auditService.record(actor, project.getOrganizationId(), projectId, env.getId(), "ENVIRONMENT_CREATED", "environment", env.getId(),
                Map.of("name", env.getName(), "slug", env.getSlug(), "type", env.getType().name(),
                        "accessMode", env.getAccessMode().name(), "revealPolicy", env.getRevealPolicy().name()));
        if (creatorGrantLevel != null) {
            auditService.record(actor, project.getOrganizationId(), projectId, env.getId(), "ENV_ACCESS_GRANTED", "user",
                    principal.userId(), Map.of("accessLevel", creatorGrantLevel.name(), "canRevealSecrets", false,
                            "reason", "RESTRICTED_ENVIRONMENT_CREATOR"));
        }
        realtimeNotifier.environmentChanged(project.getOrganizationId(), projectId, env.getId(), env.getVersion(),
                "ENVIRONMENT_CREATED", actor);
        return getEnvironment(principal, env.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public EnvironmentDetail getEnvironment(AuthPrincipal principal, UUID environmentId) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        Environment env = info.environment();
        long variableCount = variableRepository.countByEnvironmentId(env.getId());
        long secretCount = variableRepository.countByEnvironmentIdAndSecretTrue(env.getId());
        EnvGrantView explicitGrant = null;
        if (info.explicitGrant() != null) {
            explicitGrant = toGrantView(info.explicitGrant(), info.projectRole(), userRepository.findById(info.explicitGrant().getUserId()).orElse(null));
        }
        return new EnvironmentDetail(env.getId(), env.getProjectId(), info.project().getName(), info.project().getOrganizationId(),
                env.getName(), env.getSlug(), env.getType(), env.getDescription(), env.getPosition(), env.getAccessMode(),
                env.getRevealPolicy(), env.getVersion(), variableCount, secretCount, env.getLastSyncedAt(), env.getCreatedAt(),
                env.getUpdatedAt(), info.orgRole(), info.projectRole(), info.environmentRole(), info.canWrite(), info.canReveal(),
                info.canManage(), info.archived(), explicitGrant);
    }

    @Override
    @Transactional
    public EnvironmentDetail updateEnvironment(AuthPrincipal principal, Actor actor, UUID environmentId, UpdateEnvironmentRequest request) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        if (!info.canManage()) {
            throw ApiException.forbidden("PROJECT_ADMIN_REQUIRED", "Project administrator access is required to change environment settings");
        }
        Environment env = lockEnvironment(environmentId);
        Map<String, Object> changed = new LinkedHashMap<>();
        if (request.name() != null) {
            String name = validateEnvironmentName(request.name());
            if (!name.equals(env.getName())) {
                env.setName(name);
                changed.put("name", name);
            }
        }
        if (request.description() != null) {
            String desc = trimDescription(request.description());
            if (!desc.equals(env.getDescription())) {
                env.setDescription(desc);
                changed.put("description", "updated");
            }
        }
        if (request.type() != null && request.type() != env.getType()) {
            env.setType(request.type());
            changed.put("type", request.type().name());
        }
        if (request.accessMode() != null && request.accessMode() != env.getAccessMode()) {
            env.setAccessMode(request.accessMode());
            changed.put("accessMode", request.accessMode().name());
        }
        boolean revealPolicyChanged = false;
        if (request.revealPolicy() != null && request.revealPolicy() != env.getRevealPolicy()) {
            env.setRevealPolicy(request.revealPolicy());
            changed.put("revealPolicy", request.revealPolicy().name());
            revealPolicyChanged = true;
        }
        if (!changed.isEmpty()) {
            env.setUpdatedAt(clock.instant());
            environmentRepository.save(env);
            if (revealPolicyChanged && env.getRevealPolicy() != RevealPolicy.EXPLICIT) {
                int cleared = environmentAccessRepository.clearRevealFlags(environmentId);
                if (cleared > 0) {
                    changed.put("clearedRevealGrants", cleared);
                }
            }
            auditService.record(actor, info.project().getOrganizationId(), info.project().getId(), env.getId(),
                    "ENVIRONMENT_UPDATED", "environment", env.getId(), changed);
            realtimeNotifier.environmentChanged(info.project().getOrganizationId(), info.project().getId(), env.getId(),
                    env.getVersion(), "ENVIRONMENT_UPDATED", actor);
        } else if (env.getRevealPolicy() != RevealPolicy.EXPLICIT) {
            // Defensive cleanup for legacy rows: reveal flags only apply under EXPLICIT.
            environmentAccessRepository.clearRevealFlags(environmentId);
        }
        return getEnvironment(principal, environmentId);
    }

    @Override
    @Transactional
    public void deleteEnvironment(AuthPrincipal principal, Actor actor, UUID environmentId) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        if (!info.canManage()) {
            throw ApiException.forbidden("PROJECT_ADMIN_REQUIRED", "Project administrator access is required to delete environments");
        }
        UUID projectId = info.project().getId();
        Environment env = lockEnvironment(environmentId);
        environmentRepository.delete(env);
        auditService.record(actor, info.project().getOrganizationId(), projectId, environmentId, "ENVIRONMENT_DELETED",
                "environment", environmentId, Map.of("name", env.getName(), "slug", env.getSlug(), "version", env.getVersion()));
        realtimeNotifier.environmentChanged(info.project().getOrganizationId(), projectId, environmentId, env.getVersion(),
                "ENVIRONMENT_DELETED", actor);
    }

    @Override
    @Transactional(readOnly = true)
    public EnvironmentAccessView getEnvironmentAccess(AuthPrincipal principal, UUID environmentId) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        if (!info.canManage()) {
            throw ApiException.forbidden("PROJECT_ADMIN_REQUIRED", "Project administrator access is required to manage environment access");
        }
        Project project = info.project();
        Environment env = info.environment();
        List<ProjectMember> explicit = projectMemberRepository.findByProjectIdOrderByCreatedAtAsc(project.getId());
        Map<UUID, OrganizationMember> orgMemberships = new HashMap<>();
        organizationMemberRepository.findByOrganizationIdOrderByCreatedAtAsc(project.getOrganizationId())
                .forEach(m -> orgMemberships.put(m.getUserId(), m));
        List<EnvironmentAccess> grants = environmentAccessRepository.findByEnvironmentIdOrderByCreatedAtAsc(environmentId);
        Map<UUID, EnvironmentAccess> grantByUser = new HashMap<>();
        grants.forEach(g -> grantByUser.put(g.getUserId(), g));
        Set<UUID> userIds = new LinkedHashSet<>();
        explicit.forEach(m -> userIds.add(m.getUserId()));
        grants.forEach(g -> userIds.add(g.getUserId()));
        Map<UUID, User> users = new HashMap<>();
        userRepository.findAllById(userIds).forEach(u -> users.put(u.getId(), u));
        List<ProjectMemberEnvAccess> members = new ArrayList<>();
        for (ProjectMember member : explicit) {
            User user = users.get(member.getUserId());
            OrganizationMember orgMember = orgMemberships.get(member.getUserId());
            if (user == null || orgMember == null) {
                continue;
            }
            boolean orgAdmin = orgMember.getRole().isAdmin();
            EnvironmentAccess grant = grantByUser.get(member.getUserId());
            EnvironmentAccessInfo effective = accessService.buildInfo(env, project, orgMember.getRole(),
                    orgAdmin ? ProjectRole.ADMIN : member.getRole(), grant);
            EnvGrantView grantView = grant == null ? null : toGrantView(grant, member.getRole(), user);
            members.add(new ProjectMemberEnvAccess(user.getId(), user.getName(), user.getEmail(), orgMember.getRole(),
                    orgAdmin ? ProjectRole.ADMIN : member.getRole(), orgAdmin, effective.environmentRole(),
                    effective.canReveal(), grantView));
        }
        return new EnvironmentAccessView(env.getId(), env.getName(), env.getAccessMode(), env.getRevealPolicy(), true, members);
    }

    @Override
    @Transactional
    public EnvironmentAccessView setEnvironmentAccess(AuthPrincipal principal, Actor actor, UUID environmentId, UUID userId,
                                                       SetEnvironmentAccessRequest request) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        if (!info.canManage()) {
            throw ApiException.forbidden("PROJECT_ADMIN_REQUIRED", "Project administrator access is required to manage environment access");
        }
        Environment env = lockEnvironment(environmentId);
        Project project = info.project();
        OrganizationMember orgMember = organizationMemberRepository.findByOrganizationIdAndUserId(project.getOrganizationId(), userId)
                .orElseThrow(() -> ApiException.unprocessable("ORG_MEMBER_NOT_FOUND", "User is not a member of the organization"));
        if (orgMember.getRole().isAdmin()) {
            throw ApiException.unprocessable("ADMIN_ALWAYS_HAS_ACCESS", "Organization owners and admins always have full environment access");
        }
        ProjectMember projectMember = projectMemberRepository.findByProjectIdAndUserId(project.getId(), userId)
                .orElseThrow(() -> ApiException.unprocessable("NOT_PROJECT_MEMBER", "Add the user to the project before granting environment access"));
        if (projectMember.getRole() == ProjectRole.ADMIN) {
            throw ApiException.unprocessable("PROJECT_ADMIN_ALWAYS_HAS_ACCESS", "Project admins always have full environment access");
        }
        boolean canReveal = Boolean.TRUE.equals(request.canRevealSecrets());
        if (projectMember.getRole() == ProjectRole.VIEWER && (request.accessLevel() == EnvAccessLevel.DEVELOPER || canReveal)) {
            throw ApiException.unprocessable("PROJECT_ROLE_TOO_LOW", "Project viewers cannot receive developer or secret-reveal access");
        }
        if (canReveal && env.getRevealPolicy() != RevealPolicy.EXPLICIT) {
            throw ApiException.unprocessable("REVEAL_POLICY_NOT_EXPLICIT",
                    "Per-member reveal requires the Explicit secret reveal policy");
        }
        Instant now = clock.instant();
        EnvironmentAccess access = environmentAccessRepository.findByEnvironmentIdAndUserId(environmentId, userId).orElse(null);
        boolean created = access == null;
        if (access == null) {
            access = new EnvironmentAccess();
            access.setId(UUID.randomUUID());
            access.setEnvironmentId(environmentId);
            access.setUserId(userId);
            access.setCreatedBy(actor.userId());
            access.setCreatedAt(now);
        }
        access.setAccessLevel(request.accessLevel());
        access.setCanRevealSecrets(canReveal);
        access.setUpdatedAt(now);
        environmentAccessRepository.save(access);
        User user = userRepository.findById(userId).orElse(null);
        auditService.record(actor, project.getOrganizationId(), project.getId(), environmentId,
                created ? "ENV_ACCESS_GRANTED" : "ENV_ACCESS_UPDATED", "user", userId,
                Map.of("accessLevel", request.accessLevel().name(), "canRevealSecrets", canReveal,
                        "email", user == null ? "" : user.getEmail()));
        if (user != null) {
            String message = "Your access to " + env.getName() + " in " + project.getName() + " is "
                    + request.accessLevel().name() + (canReveal ? " with secret reveal." : ".");
            // In-app only; never include secret values or environment values.
            notificationService.notifyUser(userId, project.getOrganizationId(), project.getId(), environmentId,
                    "ENV_ACCESS_CHANGED", "Environment access updated", message,
                    "/app/projects/" + project.getId() + "/environments/" + environmentId);
        }
        realtimeNotifier.environmentChanged(project.getOrganizationId(), project.getId(), environmentId, env.getVersion(),
                "ENV_ACCESS_CHANGED", actor);
        return getEnvironmentAccess(principal, environmentId);
    }

    @Override
    @Transactional
    public EnvironmentAccessView removeEnvironmentAccess(AuthPrincipal principal, Actor actor, UUID environmentId, UUID userId) {
        EnvironmentAccessInfo info = accessService.resolveEnvironment(principal, environmentId);
        if (!info.canManage()) {
            throw ApiException.forbidden("PROJECT_ADMIN_REQUIRED", "Project administrator access is required to manage environment access");
        }
        Environment env = lockEnvironment(environmentId);
        EnvironmentAccess access = environmentAccessRepository.findByEnvironmentIdAndUserId(environmentId, userId)
                .orElseThrow(() -> ApiException.notFound("Environment access grant"));
        environmentAccessRepository.delete(access);
        auditService.record(actor, info.project().getOrganizationId(), info.project().getId(), environmentId,
                "ENV_ACCESS_REVOKED", "user", userId, Map.of());
        User user = userRepository.findById(userId).orElse(null);
        if (user != null) {
            notificationService.notifyUser(userId, info.project().getOrganizationId(), info.project().getId(), environmentId,
                    "ENV_ACCESS_CHANGED", "Environment access updated",
                    "Your explicit access grant for " + env.getName() + " was removed.",
                    "/app/projects/" + info.project().getId() + "/environments/" + environmentId);
        }
        realtimeNotifier.environmentChanged(info.project().getOrganizationId(), info.project().getId(), environmentId,
                env.getVersion(), "ENV_ACCESS_REMOVED", actor);
        return getEnvironmentAccess(principal, environmentId);
    }

    private Environment lockEnvironment(UUID environmentId) {
        Environment env = environmentRepository.findByIdForUpdate(environmentId)
                .orElseThrow(() -> ApiException.notFound("Environment"));
        entityManager.refresh(env);
        return env;
    }

    @Override
    @Transactional(readOnly = true)
    public CompareView compare(AuthPrincipal principal, UUID projectId, UUID baseEnvironmentId, UUID targetEnvironmentId) {
        accessService.requireProject(principal, projectId);
        if (baseEnvironmentId == null || targetEnvironmentId == null) {
            throw ApiException.unprocessable("MISSING_ENVIRONMENTS", "Select two environments to compare");
        }
        EnvironmentAccessInfo baseInfo = accessService.resolveEnvironment(principal, baseEnvironmentId);
        EnvironmentAccessInfo targetInfo = accessService.resolveEnvironment(principal, targetEnvironmentId);
        if (!baseInfo.project().getId().equals(projectId) || !targetInfo.project().getId().equals(projectId)) {
            throw ApiException.notFound("Environment");
        }
        Map<String, EnvironmentVariable> baseMap = new LinkedHashMap<>();
        variableRepository.findByEnvironmentIdOrderByKeyAsc(baseEnvironmentId).forEach(v -> baseMap.put(v.getKey(), v));
        Map<String, EnvironmentVariable> targetMap = new LinkedHashMap<>();
        variableRepository.findByEnvironmentIdOrderByKeyAsc(targetEnvironmentId).forEach(v -> targetMap.put(v.getKey(), v));
        TreeSet<String> keys = new TreeSet<>();
        keys.addAll(baseMap.keySet());
        keys.addAll(targetMap.keySet());
        UUID orgId = baseInfo.project().getOrganizationId();
        List<CompareEntry> entries = new ArrayList<>();
        long same = 0, changedCount = 0, onlyBase = 0, onlyTarget = 0;
        for (String key : keys) {
            EnvironmentVariable b = baseMap.get(key);
            EnvironmentVariable t = targetMap.get(key);
            String status;
            boolean changed;
            if (b != null && t != null) {
                boolean valueChanged = !readComparableValue(orgId, b).equals(readComparableValue(orgId, t));
                changed = valueChanged || b.isSecret() != t.isSecret() || b.getValueType() != t.getValueType();
                status = changed ? "CHANGED" : "SAME";
                if (changed) {
                    changedCount++;
                } else {
                    same++;
                }
            } else if (b != null) {
                status = "ONLY_BASE";
                changed = true;
                onlyBase++;
            } else {
                status = "ONLY_TARGET";
                changed = true;
                onlyTarget++;
            }
            String baseValue = (b == null || b.isSecret()) ? null : b.getPlainValue();
            String targetValue = (t == null || t.isSecret()) ? null : t.getPlainValue();
            entries.add(new CompareEntry(key, status, changed, baseValue, targetValue,
                    b != null && b.isSecret(), t != null && t.isSecret(),
                    b != null && b.isSecret(), t != null && t.isSecret(),
                    b == null ? null : b.getValueType(), t == null ? null : t.getValueType()));
        }
        CompareEnvironmentRef baseRef = new CompareEnvironmentRef(baseInfo.environment().getId(), baseInfo.environment().getName(),
                baseInfo.environment().getSlug(), baseInfo.environment().getVersion(), baseInfo.environment().getAccessMode(),
                baseInfo.environment().getRevealPolicy(), baseInfo.canWrite(), baseInfo.canReveal());
        CompareEnvironmentRef targetRef = new CompareEnvironmentRef(targetInfo.environment().getId(), targetInfo.environment().getName(),
                targetInfo.environment().getSlug(), targetInfo.environment().getVersion(), targetInfo.environment().getAccessMode(),
                targetInfo.environment().getRevealPolicy(), targetInfo.canWrite(), targetInfo.canReveal());
        CompareSummary summary = new CompareSummary(entries.size(), same, changedCount, onlyBase, onlyTarget, onlyBase + onlyTarget);
        return new CompareView(baseRef, targetRef, summary, entries);
    }

    private String readComparableValue(UUID orgId, EnvironmentVariable variable) {
        if (!variable.isSecret()) {
            return variable.getPlainValue() == null ? "" : variable.getPlainValue();
        }
        return crypto.decrypt(orgId, "variable", variable.getKey(), variable.getSecretCiphertext(),
                variable.getSecretNonce(), variable.getSecretKeyId());
    }

    @Override
    @Transactional(readOnly = true)
    public AccessOverview getAccessOverview(AuthPrincipal principal, UUID organizationId) {
        accessService.requireOrgMember(principal, organizationId);
        List<ProjectAccess> accessible = accessService.accessibleProjects(principal, organizationId);
        List<AccessibleProjectAccess> projects = new ArrayList<>();
        for (ProjectAccess projectAccess : accessible) {
            if (!projectAccess.isAdmin()) {
                continue;
            }
            Project project = projectAccess.project();
            List<Environment> environments = environmentRepository.findByProjectIdOrderByPositionAscNameAsc(project.getId());
            List<UUID> envIds = environments.stream().map(Environment::getId).toList();
            List<EnvironmentAccess> allGrants = envIds.isEmpty() ? List.of() : environmentAccessRepository.findByEnvironmentIdInOrderByCreatedAtAsc(envIds);
            Map<UUID, List<EnvGrantView>> byEnv = new HashMap<>();
            Set<UUID> grantUserIds = new LinkedHashSet<>();
            allGrants.forEach(g -> grantUserIds.add(g.getUserId()));
            Map<UUID, User> users = new HashMap<>();
            userRepository.findAllById(grantUserIds).forEach(u -> users.put(u.getId(), u));
            Map<UUID, ProjectRole> projectRoles = new HashMap<>();
            for (ProjectMember pm : projectMemberRepository.findByProjectIdOrderByCreatedAtAsc(project.getId())) {
                projectRoles.put(pm.getUserId(), pm.getRole());
            }
            for (EnvironmentAccess grant : allGrants) {
                User user = users.get(grant.getUserId());
                if (user != null) {
                    byEnv.computeIfAbsent(grant.getEnvironmentId(), k -> new ArrayList<>())
                            .add(toGrantView(grant, projectRoles.getOrDefault(grant.getUserId(), ProjectRole.VIEWER), user));
                }
            }
            List<AccessEnvironmentView> envViews = new ArrayList<>();
            for (Environment env : environments) {
                envViews.add(new AccessEnvironmentView(env.getId(), env.getName(), env.getSlug(), env.getAccessMode(),
                        env.getRevealPolicy(), env.getVersion(), byEnv.getOrDefault(env.getId(), List.of())));
            }
            projects.add(new AccessibleProjectAccess(project.getId(), project.getName(), project.getSlug(), project.getStatus(), envViews));
        }
        Map<String, Object> policy = new LinkedHashMap<>();
        policy.put("accessModes", List.of("OPEN", "RESTRICTED"));
        policy.put("revealPolicies", List.of("DEVELOPERS", "ADMINS", "EXPLICIT"));
        policy.put("organizationAdminsAlwaysHaveAccess", true);
        policy.put("projectViewersNeverRevealSecrets", true);
        return new AccessOverview(projects, policy);
    }

    private EnvGrantView toGrantView(EnvironmentAccess grant, ProjectRole projectRole, User user) {
        return new EnvGrantView(grant.getUserId(), user == null ? "Unknown user" : user.getName(),
                user == null ? "" : user.getEmail(), grant.getAccessLevel(), grant.isCanRevealSecrets(), projectRole);
    }

    private record PolicyDefaults(AccessMode accessMode, RevealPolicy revealPolicy) {
    }

    private static PolicyDefaults defaultPolicy(EnvironmentType type) {
        boolean collaborative = type == EnvironmentType.DEVELOPMENT || type == EnvironmentType.TESTING;
        return collaborative
                ? new PolicyDefaults(AccessMode.OPEN, RevealPolicy.DEVELOPERS)
                : new PolicyDefaults(AccessMode.RESTRICTED, RevealPolicy.EXPLICIT);
    }

    private static RevealPolicy defaultRevealPolicy(EnvironmentType type, AccessMode accessMode) {
        if (accessMode == AccessMode.RESTRICTED) {
            return RevealPolicy.EXPLICIT;
        }
        return type == EnvironmentType.DEVELOPMENT || type == EnvironmentType.TESTING
                ? RevealPolicy.DEVELOPERS
                : RevealPolicy.EXPLICIT;
    }

    private static String validateEnvironmentName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty() || name.length() > 80) {
            throw ApiException.unprocessable("INVALID_ENVIRONMENT_NAME", "Environment name must be between 1 and 80 characters");
        }
        return name;
    }

    private static String trimDescription(String raw) {
        String value = raw.trim();
        if (value.length() > 300) {
            throw ApiException.unprocessable("INVALID_DESCRIPTION", "Description must be at most 300 characters");
        }
        return value;
    }
}
