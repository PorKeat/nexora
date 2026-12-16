package com.nexora.access.service.impl;

import com.nexora.access.model.EnvironmentAccessInfo;
import com.nexora.access.model.ProjectAccess;
import com.nexora.access.service.AccessService;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.ApiException;
import com.nexora.environments.entity.Environment;
import com.nexora.environments.entity.EnvironmentAccess;
import com.nexora.environments.model.AccessMode;
import com.nexora.environments.model.EnvAccessLevel;
import com.nexora.environments.model.EnvRole;
import com.nexora.environments.model.RevealPolicy;
import com.nexora.environments.repository.EnvironmentAccessRepository;
import com.nexora.environments.repository.EnvironmentRepository;
import com.nexora.organization.entity.OrganizationMember;
import com.nexora.organization.model.OrgRole;
import com.nexora.organization.repository.OrganizationMemberRepository;
import com.nexora.projects.entity.Project;
import com.nexora.projects.entity.ProjectMember;
import com.nexora.projects.model.ProjectRole;
import com.nexora.projects.repository.ProjectMemberRepository;
import com.nexora.projects.repository.ProjectRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class AccessServiceImpl implements AccessService {

    private final OrganizationMemberRepository organizationMemberRepository;
    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final EnvironmentRepository environmentRepository;
    private final EnvironmentAccessRepository environmentAccessRepository;

    public AccessServiceImpl(OrganizationMemberRepository organizationMemberRepository,
                             ProjectRepository projectRepository,
                             ProjectMemberRepository projectMemberRepository,
                             EnvironmentRepository environmentRepository,
                             EnvironmentAccessRepository environmentAccessRepository) {
        this.organizationMemberRepository = organizationMemberRepository;
        this.projectRepository = projectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.environmentRepository = environmentRepository;
        this.environmentAccessRepository = environmentAccessRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public OrganizationMember requireOrgMember(AuthPrincipal principal, UUID organizationId) {
        return organizationMemberRepository.findByOrganizationIdAndUserId(organizationId, principal.userId())
                .orElseThrow(() -> ApiException.notFound("Organization"));
    }

    @Override
    @Transactional(readOnly = true)
    public OrganizationMember requireOrgRole(AuthPrincipal principal, UUID organizationId, OrgRole minimum) {
        OrganizationMember membership = requireOrgMember(principal, organizationId);
        if (!membership.getRole().atLeast(minimum)) {
            throw ApiException.forbidden("ORG_ROLE_REQUIRED", "Your organization role does not permit this action");
        }
        return membership;
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectAccess requireProject(AuthPrincipal principal, UUID projectId) {
        Project project = projectRepository.findById(projectId).orElseThrow(() -> ApiException.notFound("Project"));
        OrganizationMember orgMember = organizationMemberRepository
                .findByOrganizationIdAndUserId(project.getOrganizationId(), principal.userId())
                .orElseThrow(() -> ApiException.notFound("Project"));
        if (orgMember.getRole().isAdmin()) {
            return new ProjectAccess(project, orgMember.getRole(), ProjectRole.ADMIN);
        }
        ProjectMember projectMember = projectMemberRepository.findByProjectIdAndUserId(projectId, principal.userId())
                .orElseThrow(() -> ApiException.notFound("Project"));
        return new ProjectAccess(project, orgMember.getRole(), projectMember.getRole());
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectAccess requireProjectAdmin(AuthPrincipal principal, UUID projectId) {
        ProjectAccess access = requireProject(principal, projectId);
        if (!access.isAdmin()) {
            throw ApiException.forbidden("PROJECT_ADMIN_REQUIRED", "Project administrator access is required");
        }
        return access;
    }

    @Override
    @Transactional(readOnly = true)
    public EnvironmentAccessInfo resolveEnvironment(AuthPrincipal principal, UUID environmentId) {
        Environment environment = environmentRepository.findById(environmentId).orElseThrow(() -> ApiException.notFound("Environment"));
        Project project = projectRepository.findById(environment.getProjectId()).orElseThrow(() -> ApiException.notFound("Environment"));
        OrganizationMember orgMember = organizationMemberRepository
                .findByOrganizationIdAndUserId(project.getOrganizationId(), principal.userId())
                .orElseThrow(() -> ApiException.notFound("Environment"));
        EnvironmentAccess grant;
        ProjectRole projectRole;
        if (orgMember.getRole().isAdmin()) {
            projectRole = ProjectRole.ADMIN;
            grant = environmentAccessRepository.findByEnvironmentIdAndUserId(environmentId, principal.userId()).orElse(null);
        } else {
            ProjectMember projectMember = projectMemberRepository.findByProjectIdAndUserId(project.getId(), principal.userId())
                    .orElseThrow(() -> ApiException.notFound("Environment"));
            projectRole = projectMember.getRole();
            grant = environmentAccessRepository.findByEnvironmentIdAndUserId(environmentId, principal.userId()).orElse(null);
        }
        EnvironmentAccessInfo info = buildInfo(environment, project, orgMember.getRole(), projectRole, grant);
        if (!info.canRead()) {
            throw ApiException.notFound("Environment");
        }
        return info;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProjectAccess> accessibleProjects(AuthPrincipal principal, UUID organizationId) {
        OrganizationMember orgMember = requireOrgMember(principal, organizationId);
        List<Project> projects = projectRepository.findByOrganizationIdOrderByUpdatedAtDesc(organizationId);
        if (orgMember.getRole().isAdmin()) {
            return projects.stream().map(p -> new ProjectAccess(p, orgMember.getRole(), ProjectRole.ADMIN)).toList();
        }
        Map<UUID, ProjectRole> roles = new HashMap<>();
        for (ProjectMember member : projectMemberRepository.findByUserId(principal.userId())) {
            roles.put(member.getProjectId(), member.getRole());
        }
        List<ProjectAccess> result = new ArrayList<>();
        for (Project project : projects) {
            ProjectRole role = roles.get(project.getId());
            if (role != null) {
                result.add(new ProjectAccess(project, orgMember.getRole(), role));
            }
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<EnvironmentAccessInfo> accessibleEnvironments(ProjectAccess projectAccess, AuthPrincipal principal) {
        List<Environment> environments = environmentRepository.findByProjectIdOrderByPositionAscNameAsc(projectAccess.project().getId());
        Map<UUID, EnvironmentAccess> grants = new HashMap<>();
        if (!projectAccess.isAdmin()) {
            for (EnvironmentAccess grant : environmentAccessRepository.findByUserId(principal.userId())) {
                grants.put(grant.getEnvironmentId(), grant);
            }
        }
        List<EnvironmentAccessInfo> result = new ArrayList<>();
        for (Environment environment : environments) {
            EnvironmentAccessInfo info = buildInfo(environment, projectAccess.project(), projectAccess.orgRole(),
                    projectAccess.projectRole(), grants.get(environment.getId()));
            if (info.canRead()) {
                result.add(info);
            }
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<EnvironmentAccessInfo> accessibleEnvironmentsInOrganization(AuthPrincipal principal, UUID organizationId) {
        return accessibleEnvironmentsBatch(principal, accessibleProjects(principal, organizationId));
    }

    /**
     * Batched equivalent of calling {@link #accessibleEnvironments} per project: two queries regardless of project count.
     */
    @Override
    @Transactional(readOnly = true)
    public List<EnvironmentAccessInfo> accessibleEnvironmentsBatch(AuthPrincipal principal, List<ProjectAccess> projects) {
        if (projects.isEmpty()) {
            return List.of();
        }
        Map<UUID, ProjectAccess> projectById = new LinkedHashMap<>();
        List<UUID> projectIds = new ArrayList<>();
        for (ProjectAccess project : projects) {
            projectById.put(project.project().getId(), project);
            projectIds.add(project.project().getId());
        }
        List<Environment> environments = environmentRepository.findByProjectIdIn(projectIds);
        Map<UUID, List<Environment>> envsByProject = new LinkedHashMap<>();
        for (Environment env : environments) {
            envsByProject.computeIfAbsent(env.getProjectId(), k -> new ArrayList<>()).add(env);
        }
        for (List<Environment> list : envsByProject.values()) {
            list.sort(java.util.Comparator.comparingInt(Environment::getPosition).thenComparing(Environment::getName));
        }
        Map<UUID, EnvironmentAccess> grants = new HashMap<>();
        for (EnvironmentAccess grant : environmentAccessRepository.findByUserId(principal.userId())) {
            grants.put(grant.getEnvironmentId(), grant);
        }
        List<EnvironmentAccessInfo> result = new ArrayList<>();
        for (UUID projectId : projectIds) {
            ProjectAccess projectAccess = projectById.get(projectId);
            for (Environment environment : envsByProject.getOrDefault(projectId, List.of())) {
                EnvironmentAccessInfo info = buildInfo(environment, projectAccess.project(), projectAccess.orgRole(),
                        projectAccess.projectRole(), grants.get(environment.getId()));
                if (info.canRead()) {
                    result.add(info);
                }
            }
        }
        return result;
    }

    @Override
    public EnvironmentAccessInfo buildInfo(Environment environment, Project project, OrgRole orgRole,
                                           ProjectRole projectRole, EnvironmentAccess grant) {
        boolean archived = Project.ARCHIVED.equals(project.getStatus());
        EnvRole envRole;
        if (projectRole == ProjectRole.ADMIN) {
            envRole = EnvRole.ADMIN;
        } else if (projectRole == ProjectRole.VIEWER) {
            // Project viewers can read open environments and restricted environments they are explicitly granted.
            // Grants never elevate them above read-only.
            envRole = environment.getAccessMode() == AccessMode.OPEN || grant != null ? EnvRole.VIEWER : EnvRole.NONE;
        } else { // project DEVELOPER
            if (environment.getAccessMode() == AccessMode.OPEN) {
                envRole = EnvRole.DEVELOPER;
            } else {
                if (grant == null) {
                    envRole = EnvRole.NONE;
                } else {
                    envRole = grant.getAccessLevel() == EnvAccessLevel.DEVELOPER ? EnvRole.DEVELOPER : EnvRole.VIEWER;
                }
            }
        }
        boolean canRead = envRole != EnvRole.NONE;
        boolean canManage = projectRole == ProjectRole.ADMIN;
        boolean canWrite = canRead && envRole.canWrite() && !archived;
        boolean canReveal = false;
        if (canRead) {
            if (projectRole == ProjectRole.ADMIN) {
                canReveal = true;
            } else if (projectRole == ProjectRole.DEVELOPER) {
                RevealPolicy policy = environment.getRevealPolicy();
                if (policy == RevealPolicy.DEVELOPERS) {
                    canReveal = envRole.atLeast(EnvRole.DEVELOPER);
                } else if (policy == RevealPolicy.EXPLICIT) {
                    canReveal = grant != null && grant.isCanRevealSecrets();
                }
            }
        }
        return new EnvironmentAccessInfo(environment, project, orgRole, projectRole, envRole,
                canRead, canWrite, canReveal, canManage, grant, archived);
    }

    @Override
    public void assertTokenScope(AuthPrincipal principal, String scope) {
        if (principal.isToken() && !principal.hasScope(scope)) {
            throw ApiException.forbidden("TOKEN_SCOPE_REQUIRED", "API token is missing required scope: " + scope);
        }
    }

    @Override
    public void assertTokenEnvironmentBinding(AuthPrincipal principal, EnvironmentAccessInfo info) {
        if (!principal.isToken()) {
            return;
        }
        if (principal.tokenOrganizationId() != null && !principal.tokenOrganizationId().equals(info.project().getOrganizationId())) {
            throw ApiException.forbidden("TOKEN_BINDING_MISMATCH", "API token is not valid for this organization");
        }
        if (principal.tokenProjectId() != null && !principal.tokenProjectId().equals(info.project().getId())) {
            throw ApiException.forbidden("TOKEN_BINDING_MISMATCH", "API token is not valid for this project");
        }
        if (principal.tokenEnvironmentId() != null && !principal.tokenEnvironmentId().equals(info.environment().getId())) {
            throw ApiException.forbidden("TOKEN_BINDING_MISMATCH", "API token is not valid for this environment");
        }
    }

    @Override
    public Map<UUID, EnvironmentAccess> grantsByEnvironment(AuthPrincipal principal) {
        Map<UUID, EnvironmentAccess> map = new LinkedHashMap<>();
        for (EnvironmentAccess grant : environmentAccessRepository.findByUserId(principal.userId())) {
            map.put(grant.getEnvironmentId(), grant);
        }
        return map;
    }

    @Override
    public Optional<EnvironmentAccess> explicitGrant(UUID environmentId, UUID userId) {
        return environmentAccessRepository.findByEnvironmentIdAndUserId(environmentId, userId);
    }

    /**
     * Env access is computed from batched data in this variant for dashboard use.
     */
    @Override
    public EnvironmentAccessInfo buildInfoForDashboard(Environment environment, Project project, OrgRole orgRole,
                                                       ProjectRole projectRole, EnvironmentAccess grant) {
        return buildInfo(environment, project, orgRole, projectRole, grant);
    }
}
