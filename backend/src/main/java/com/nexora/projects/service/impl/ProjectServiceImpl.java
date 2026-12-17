package com.nexora.projects.service.impl;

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
import com.nexora.environments.dto.EnvironmentDtos.EnvironmentSummary;
import com.nexora.environments.entity.Environment;
import com.nexora.environments.model.AccessMode;
import com.nexora.environments.model.EnvironmentType;
import com.nexora.environments.model.RevealPolicy;
import com.nexora.environments.repository.EnvironmentAccessRepository;
import com.nexora.environments.repository.EnvironmentRepository;
import com.nexora.notifications.service.NotificationService;
import com.nexora.organization.entity.Organization;
import com.nexora.organization.entity.OrganizationMember;
import com.nexora.organization.model.OrgRole;
import com.nexora.organization.repository.OrganizationMemberRepository;
import com.nexora.organization.repository.OrganizationRepository;
import com.nexora.projects.dto.ProjectDtos.CreateProjectRequest;
import com.nexora.projects.dto.ProjectDtos.ProjectCapabilities;
import com.nexora.projects.dto.ProjectDtos.ProjectDetail;
import com.nexora.projects.dto.ProjectDtos.ProjectMemberCandidate;
import com.nexora.projects.dto.ProjectDtos.ProjectMembersView;
import com.nexora.projects.dto.ProjectDtos.ProjectMemberView;
import com.nexora.projects.dto.ProjectDtos.ProjectPage;
import com.nexora.projects.dto.ProjectDtos.ProjectSummary;
import com.nexora.projects.dto.ProjectDtos.UpdateProjectMemberRequest;
import com.nexora.projects.dto.ProjectDtos.UpdateProjectRequest;
import com.nexora.projects.dto.ProjectDtos.UpsertProjectMemberRequest;
import com.nexora.projects.entity.Project;
import com.nexora.projects.entity.ProjectMember;
import com.nexora.projects.model.ProjectRole;
import com.nexora.projects.repository.ProjectEnvironmentAggregate;
import com.nexora.projects.repository.ProjectMemberRepository;
import com.nexora.projects.repository.ProjectRepository;
import com.nexora.projects.service.ProjectService;
import com.nexora.variables.repository.EnvironmentVariableAggregate;
import com.nexora.variables.repository.EnvironmentVariableRepository;
import com.nexora.variables.repository.ProjectVariableAggregate;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class ProjectServiceImpl implements ProjectService {

    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository organizationMemberRepository;
    private final UserRepository userRepository;
    private final EnvironmentRepository environmentRepository;
    private final EnvironmentAccessRepository environmentAccessRepository;
    private final EnvironmentVariableRepository variableRepository;
    private final AccessService accessService;
    private final AuditService auditService;
    private final NotificationService notificationService;
    private final AppProperties properties;
    private final Clock clock;

    public ProjectServiceImpl(ProjectRepository projectRepository,
                              ProjectMemberRepository projectMemberRepository,
                              OrganizationRepository organizationRepository,
                              OrganizationMemberRepository organizationMemberRepository,
                              UserRepository userRepository,
                              EnvironmentRepository environmentRepository,
                              EnvironmentAccessRepository environmentAccessRepository,
                              EnvironmentVariableRepository variableRepository,
                              AccessService accessService,
                              AuditService auditService,
                              NotificationService notificationService,
                              AppProperties properties,
                              Clock clock) {
        this.projectRepository = projectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.organizationRepository = organizationRepository;
        this.organizationMemberRepository = organizationMemberRepository;
        this.userRepository = userRepository;
        this.environmentRepository = environmentRepository;
        this.environmentAccessRepository = environmentAccessRepository;
        this.variableRepository = variableRepository;
        this.accessService = accessService;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional
    public ProjectDetail createProject(AuthPrincipal principal, Actor actor, UUID organizationId, CreateProjectRequest request) {
        OrganizationMember orgMember = accessService.requireOrgMember(principal, organizationId);
        if (!orgMember.getRole().atLeast(OrgRole.DEVELOPER)) {
            throw ApiException.forbidden("ORG_ROLE_REQUIRED", "Developer role or higher is required to create projects");
        }
        String name = validateProjectName(request.name());
        String description = request.description() == null ? "" : request.description().trim();
        if (description.length() > 500) {
            throw ApiException.unprocessable("INVALID_DESCRIPTION", "Description must be at most 500 characters");
        }
        if (projectRepository.countByOrganizationId(organizationId) >= properties.getLimits().getMaxProjectsPerOrg()) {
            throw ApiException.unprocessable("PROJECT_LIMIT_REACHED", "Organization has reached the project limit");
        }
        Instant now = clock.instant();
        String requestedSlug = request.slug() == null || request.slug().isBlank() ? null : request.slug().trim().toLowerCase(Locale.ROOT);
        String slug = Slugs.uniqueSlug(requestedSlug != null ? requestedSlug : name, "project",
                candidate -> projectRepository.existsByOrganizationIdAndSlug(organizationId, candidate));
        Project project = new Project();
        project.setId(UUID.randomUUID());
        project.setOrganizationId(organizationId);
        project.setName(name);
        project.setSlug(slug);
        project.setDescription(description);
        project.setStatus(Project.ACTIVE);
        project.setCreatedBy(actor.userId());
        project.setCreatedAt(now);
        project.setUpdatedAt(now);
        projectRepository.saveAndFlush(project);

        ProjectMember creatorMembership = new ProjectMember();
        creatorMembership.setId(UUID.randomUUID());
        creatorMembership.setProjectId(project.getId());
        creatorMembership.setUserId(actor.userId());
        creatorMembership.setRole(ProjectRole.ADMIN);
        creatorMembership.setCreatedAt(now);
        creatorMembership.setUpdatedAt(now);
        projectMemberRepository.save(creatorMembership);

        List<Environment> defaults = List.of(
                defaultEnvironment(project.getId(), "Development", "development", EnvironmentType.DEVELOPMENT,
                        "Local and shared development configuration", AccessMode.OPEN, RevealPolicy.DEVELOPERS, 1,
                        actor.userId(), now),
                defaultEnvironment(project.getId(), "Staging", "staging", EnvironmentType.STAGING,
                        "Pre-production verification", AccessMode.OPEN, RevealPolicy.DEVELOPERS, 2,
                        actor.userId(), now),
                defaultEnvironment(project.getId(), "Production", "production", EnvironmentType.PRODUCTION,
                        "Restricted production configuration", AccessMode.RESTRICTED, RevealPolicy.ADMINS, 3,
                        actor.userId(), now));
        environmentRepository.saveAll(defaults);

        auditService.record(actor, organizationId, project.getId(), null, "PROJECT_CREATED", "project", project.getId(),
                Map.of("name", project.getName(), "slug", project.getSlug(), "environments", defaults.size()));
        for (Environment env : defaults) {
            auditService.record(actor, organizationId, project.getId(), env.getId(), "ENVIRONMENT_CREATED", "environment", env.getId(),
                    Map.of("name", env.getName(), "slug", env.getSlug(), "type", env.getType().name(),
                            "accessMode", env.getAccessMode().name(), "revealPolicy", env.getRevealPolicy().name(),
                            "default", true));
        }
        return getProject(principal, project.getId());
    }

    private static Environment defaultEnvironment(UUID projectId, String name, String slug, EnvironmentType type,
                                                  String description, AccessMode accessMode, RevealPolicy revealPolicy,
                                                  int position, UUID userId, Instant now) {
        Environment env = new Environment();
        env.setId(UUID.randomUUID());
        env.setProjectId(projectId);
        env.setName(name);
        env.setSlug(slug);
        env.setType(type);
        env.setDescription(description);
        env.setAccessMode(accessMode);
        env.setRevealPolicy(revealPolicy);
        env.setPosition(position);
        env.setVersion(0);
        env.setCreatedBy(userId);
        env.setCreatedAt(now);
        env.setUpdatedAt(now);
        return env;
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectPage listProjects(AuthPrincipal principal, UUID organizationId, String status, int page, int size) {
        OrganizationMember orgMember = accessService.requireOrgMember(principal, organizationId);
        String statusFilter = null;
        if (status != null && !status.isBlank()) {
            statusFilter = status.trim().toUpperCase(Locale.ROOT);
            if (!statusFilter.equals(Project.ACTIVE) && !statusFilter.equals(Project.ARCHIVED)) {
                throw ApiException.unprocessable("INVALID_STATUS", "Status must be ACTIVE or ARCHIVED");
            }
        }
        int safeSize = Math.min(Math.max(size, 1), 48);
        int safePage = Math.max(page, 0);
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "updatedAt"));
        Page<Project> result;
        Map<UUID, ProjectRole> roleMap = new HashMap<>();
        if (orgMember.getRole().isAdmin()) {
            result = statusFilter == null
                    ? projectRepository.findByOrganizationId(organizationId, pageable)
                    : projectRepository.findByOrganizationIdAndStatus(organizationId, statusFilter, pageable);
        } else {
            Set<UUID> memberProjectIds = new HashSet<>(projectMemberRepository.findProjectIdsByUserId(principal.userId()));
            for (ProjectMember member : projectMemberRepository.findByUserId(principal.userId())) {
                roleMap.put(member.getProjectId(), member.getRole());
            }
            if (memberProjectIds.isEmpty()) {
                return new ProjectPage(List.of(), 0, safePage, safeSize, 0);
            }
            result = statusFilter == null
                    ? projectRepository.findByOrganizationIdAndIdIn(organizationId, memberProjectIds, pageable)
                    : projectRepository.findByOrganizationIdAndIdInAndStatus(organizationId, memberProjectIds, statusFilter, pageable);
        }
        List<UUID> projectIds = result.getContent().stream().map(Project::getId).toList();
        Map<UUID, ProjectEnvironmentAggregate> envAggs = new HashMap<>();
        Map<UUID, ProjectVariableAggregate> varAggs = new HashMap<>();
        Map<UUID, Long> memberCounts = new HashMap<>();
        if (!projectIds.isEmpty()) {
            environmentRepository.aggregateByProjectIds(projectIds).forEach(a -> envAggs.put(a.getProjectId(), a));
            variableRepository.aggregateByProjectIds(projectIds).forEach(a -> varAggs.put(a.getProjectId(), a));
            projectMemberRepository.countByProjectIds(projectIds).forEach(a -> memberCounts.put(a.getProjectId(), a.getMemberCount()));
        }
        boolean admin = orgMember.getRole().isAdmin();
        List<ProjectSummary> items = new ArrayList<>();
        for (Project project : result.getContent()) {
            ProjectEnvironmentAggregate envAgg = envAggs.get(project.getId());
            ProjectVariableAggregate varAgg = varAggs.get(project.getId());
            items.add(new ProjectSummary(project.getId(), project.getOrganizationId(), project.getName(), project.getSlug(),
                    project.getDescription(), project.getStatus(),
                    envAgg == null ? 0 : envAgg.getEnvironmentCount(), envAgg == null ? 0 : envAgg.getVersionSum(),
                    varAgg == null ? 0 : varAgg.getVariableCount(), varAgg == null ? 0 : varAgg.getSecretCount(),
                    memberCounts.getOrDefault(project.getId(), 0L),
                    admin ? ProjectRole.ADMIN : roleMap.getOrDefault(project.getId(), ProjectRole.VIEWER),
                    project.getCreatedAt(), project.getUpdatedAt(), project.getArchivedAt()));
        }
        return new ProjectPage(items, result.getTotalElements(), result.getNumber(), result.getSize(), result.getTotalPages());
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectDetail getProject(AuthPrincipal principal, UUID projectId) {
        ProjectAccess access = accessService.requireProject(principal, projectId);
        Project project = access.project();
        Organization org = organizationRepository.findById(project.getOrganizationId()).orElseThrow(() -> ApiException.notFound("Organization"));
        List<EnvironmentAccessInfo> envInfos = accessService.accessibleEnvironments(access, principal);
        List<UUID> envIds = envInfos.stream().map(i -> i.environment().getId()).toList();
        Map<UUID, EnvironmentVariableAggregate> aggs = new HashMap<>();
        if (!envIds.isEmpty()) {
            variableRepository.aggregateByEnvironmentIds(envIds).forEach(a -> aggs.put(a.getEnvironmentId(), a));
        }
        List<EnvironmentSummary> environments = new ArrayList<>();
        for (EnvironmentAccessInfo info : envInfos) {
            Environment env = info.environment();
            EnvironmentVariableAggregate agg = aggs.get(env.getId());
            environments.add(new EnvironmentSummary(env.getId(), env.getProjectId(), env.getName(), env.getSlug(), env.getType(),
                    env.getDescription(), env.getPosition(), env.getAccessMode(), env.getRevealPolicy(), env.getVersion(),
                    agg == null ? 0 : agg.getVariableCount(), agg == null ? 0 : agg.getSecretCount(), env.getLastSyncedAt(),
                    env.getUpdatedAt(), info.canWrite(), info.canReveal(), info.canManage()));
        }
        boolean canManage = access.isAdmin();
        boolean canDelete = access.orgRole().isAdmin();
        ProjectCapabilities capabilities = new ProjectCapabilities(canManage, canManage, !access.archived(),
                canDelete, canManage);
        return new ProjectDetail(project.getId(), project.getOrganizationId(), org.getName(), project.getName(), project.getSlug(),
                project.getDescription(), project.getStatus(), access.orgRole(), access.projectRole(), capabilities,
                projectMemberRepository.countByProjectId(projectId), environments, project.getCreatedAt(), project.getUpdatedAt(), project.getArchivedAt());
    }

    @Override
    @Transactional
    public ProjectDetail updateProject(AuthPrincipal principal, Actor actor, UUID projectId, UpdateProjectRequest request) {
        ProjectAccess access = accessService.requireProjectAdmin(principal, projectId);
        Project project = access.project();
        Map<String, Object> changed = new LinkedHashMap<>();
        if (request.name() != null) {
            String name = validateProjectName(request.name());
            if (!name.equals(project.getName())) {
                project.setName(name);
                changed.put("name", name);
            }
        }
        if (request.description() != null) {
            if (request.description().length() > 500) {
                throw ApiException.unprocessable("INVALID_DESCRIPTION", "Description must be at most 500 characters");
            }
            if (!request.description().trim().equals(project.getDescription())) {
                project.setDescription(request.description().trim());
                changed.put("description", "updated");
            }
        }
        String auditAction = null;
        if (request.status() != null) {
            String status = request.status().trim().toUpperCase(Locale.ROOT);
            if (!status.equals(Project.ACTIVE) && !status.equals(Project.ARCHIVED)) {
                throw ApiException.unprocessable("INVALID_STATUS", "Status must be ACTIVE or ARCHIVED");
            }
            if (!status.equals(project.getStatus())) {
                project.setStatus(status);
                if (status.equals(Project.ARCHIVED)) {
                    project.setArchivedAt(clock.instant());
                    auditAction = "PROJECT_ARCHIVED";
                } else {
                    project.setArchivedAt(null);
                    auditAction = "PROJECT_RESTORED";
                }
                changed.put("status", status);
            }
        }
        project.setUpdatedAt(clock.instant());
        projectRepository.save(project);
        if (!changed.isEmpty()) {
            auditService.record(actor, project.getOrganizationId(), project.getId(), null,
                    auditAction != null ? auditAction : "PROJECT_UPDATED", "project", project.getId(), changed);
        }
        return getProject(principal, projectId);
    }

    @Override
    @Transactional
    public void deleteProject(AuthPrincipal principal, Actor actor, UUID projectId) {
        ProjectAccess access = accessService.requireProject(principal, projectId);
        if (!access.orgRole().isAdmin()) {
            throw ApiException.forbidden("ORG_ADMIN_REQUIRED", "Only organization owners and admins can delete projects");
        }
        Project project = access.project();
        UUID orgId = project.getOrganizationId();
        String name = project.getName();
        String slug = project.getSlug();
        projectRepository.delete(project);
        auditService.record(actor, orgId, projectId, null, "PROJECT_DELETED", "project", projectId,
                Map.of("name", name, "slug", slug));
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectMembersView listProjectMembers(AuthPrincipal principal, UUID projectId) {
        ProjectAccess access = accessService.requireProject(principal, projectId);
        List<ProjectMember> explicit = projectMemberRepository.findByProjectIdOrderByCreatedAtAsc(projectId);
        Map<UUID, User> users = new LinkedHashMap<>();
        userRepository.findAllById(explicit.stream().map(ProjectMember::getUserId).toList()).forEach(u -> users.put(u.getId(), u));
        Map<UUID, OrgRole> orgRoles = new HashMap<>();
        organizationMemberRepository.findByOrganizationIdOrderByCreatedAtAsc(access.project().getOrganizationId())
                .forEach(m -> orgRoles.put(m.getUserId(), m.getRole()));
        List<ProjectMemberView> members = new ArrayList<>();
        Set<UUID> explicitUserIds = new HashSet<>();
        for (ProjectMember member : explicit) {
            User user = users.get(member.getUserId());
            if (user == null) {
                continue;
            }
            explicitUserIds.add(member.getUserId());
            OrgRole orgRole = orgRoles.getOrDefault(member.getUserId(), OrgRole.VIEWER);
            boolean implicitAdmin = orgRole.isAdmin();
            ProjectRole effectiveRole = implicitAdmin ? ProjectRole.ADMIN : member.getRole();
            members.add(new ProjectMemberView(user.getId(), user.getName(), user.getEmail(), effectiveRole, orgRole,
                    implicitAdmin, member.getCreatedAt()));
        }
        List<ProjectMemberCandidate> candidates = new ArrayList<>();
        if (access.isAdmin()) {
            List<UUID> candidateIds = orgRoles.entrySet().stream()
                    .filter(e -> !e.getValue().isAdmin() && !explicitUserIds.contains(e.getKey()))
                    .map(Map.Entry::getKey).toList();
            Map<UUID, User> candidateUsers = new LinkedHashMap<>();
            userRepository.findAllById(candidateIds).forEach(u -> candidateUsers.put(u.getId(), u));
            for (UUID id : candidateIds) {
                User user = candidateUsers.get(id);
                if (user != null) {
                    candidates.add(new ProjectMemberCandidate(user.getId(), user.getName(), user.getEmail(), orgRoles.get(id)));
                }
            }
        }
        return new ProjectMembersView(members, candidates);
    }

    @Override
    @Transactional
    public ProjectMemberView addProjectMember(AuthPrincipal principal, Actor actor, UUID projectId, UpsertProjectMemberRequest request) {
        ProjectAccess access = accessService.requireProjectAdmin(principal, projectId);
        UUID orgId = access.project().getOrganizationId();
        OrganizationMember orgMember = organizationMemberRepository.findByOrganizationIdAndUserId(orgId, request.userId())
                .orElseThrow(() -> ApiException.unprocessable("ORG_MEMBER_NOT_FOUND", "User must be a member of the organization first"));
        if (orgMember.getRole().isAdmin()) {
            throw ApiException.unprocessable("IMPLICIT_PROJECT_ADMIN", "Organization owners and admins already have project admin access");
        }
        Instant now = clock.instant();
        ProjectMember member = projectMemberRepository.findByProjectIdAndUserId(projectId, request.userId()).orElse(null);
        boolean created = member == null;
        if (member == null) {
            member = new ProjectMember();
            member.setId(UUID.randomUUID());
            member.setProjectId(projectId);
            member.setUserId(request.userId());
            member.setCreatedAt(now);
        }
        member.setRole(request.role());
        member.setUpdatedAt(now);
        projectMemberRepository.save(member);
        User user = userRepository.findById(request.userId()).orElseThrow(() -> ApiException.notFound("User"));
        auditService.record(actor, orgId, projectId, null, created ? "PROJECT_MEMBER_ADDED" : "PROJECT_MEMBER_UPDATED",
                "user", request.userId(), Map.of("role", request.role().name(), "email", user.getEmail()));
        notificationService.notifyUser(request.userId(), orgId, projectId, null, "PROJECT_ACCESS_CHANGED",
                "Project access updated", "You now have " + request.role() + " access to " + access.project().getName() + ".",
                "/app/projects/" + projectId);
        return new ProjectMemberView(user.getId(), user.getName(), user.getEmail(), request.role(), orgMember.getRole(), false, member.getCreatedAt());
    }

    @Override
    @Transactional
    public ProjectMemberView updateProjectMemberRole(AuthPrincipal principal, Actor actor, UUID projectId, UUID userId,
                                                     UpdateProjectMemberRequest request) {
        ProjectAccess access = accessService.requireProjectAdmin(principal, projectId);
        UUID orgId = access.project().getOrganizationId();
        OrganizationMember orgMember = organizationMemberRepository.findByOrganizationIdAndUserId(orgId, userId)
                .orElseThrow(() -> ApiException.notFound("Member"));
        if (orgMember.getRole().isAdmin()) {
            throw ApiException.unprocessable("IMPLICIT_PROJECT_ADMIN", "Organization owners and admins always have project admin access");
        }
        ProjectMember member = projectMemberRepository.findByProjectIdAndUserId(projectId, userId)
                .orElseThrow(() -> ApiException.notFound("Project member"));
        ProjectRole oldRole = member.getRole();
        if (oldRole != request.role()) {
            member.setRole(request.role());
            member.setUpdatedAt(clock.instant());
            projectMemberRepository.save(member);
            User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
            auditService.record(actor, orgId, projectId, null, "PROJECT_MEMBER_UPDATED", "user", userId,
                    Map.of("oldRole", oldRole.name(), "newRole", request.role().name(), "email", user.getEmail()));
            notificationService.notifyUser(userId, orgId, projectId, null, "PROJECT_ACCESS_CHANGED",
                    "Project role updated", "You are now " + request.role() + " on " + access.project().getName() + ".",
                    "/app/projects/" + projectId);
        }
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        return new ProjectMemberView(user.getId(), user.getName(), user.getEmail(), member.getRole(), orgMember.getRole(), false, member.getCreatedAt());
    }

    @Override
    @Transactional
    public void removeProjectMember(AuthPrincipal principal, Actor actor, UUID projectId, UUID userId) {
        ProjectAccess access = accessService.requireProjectAdmin(principal, projectId);
        ProjectMember member = projectMemberRepository.findByProjectIdAndUserId(projectId, userId)
                .orElseThrow(() -> ApiException.notFound("Project member"));
        projectMemberRepository.delete(member);
        environmentAccessRepository.deleteByUserIdInProject(userId, projectId);
        auditService.record(actor, access.project().getOrganizationId(), projectId, null, "PROJECT_MEMBER_REMOVED", "user", userId,
                Map.of("role", member.getRole().name()));
        notificationService.notifyUser(userId, access.project().getOrganizationId(), projectId, null, "PROJECT_ACCESS_CHANGED",
                "Project access removed", "Your access to " + access.project().getName() + " was removed.", "/app/projects");
    }

    private static String validateProjectName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.length() < 2 || name.length() > 120) {
            throw ApiException.unprocessable("INVALID_PROJECT_NAME", "Project name must be between 2 and 120 characters");
        }
        return name;
    }
}
