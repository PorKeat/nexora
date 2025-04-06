package com.nexora.access.service;

import com.nexora.access.model.EnvironmentAccessInfo;
import com.nexora.access.model.ProjectAccess;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.environments.entity.Environment;
import com.nexora.environments.entity.EnvironmentAccess;
import com.nexora.organization.entity.OrganizationMember;
import com.nexora.organization.model.OrgRole;
import com.nexora.projects.entity.Project;
import com.nexora.projects.model.ProjectRole;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Single source of truth for organization, project, and environment authorization.
 * Controllers never make access decisions; services call this interface for every operation.
 */
public interface AccessService {

    public OrganizationMember requireOrgMember(AuthPrincipal principal, UUID organizationId);

    public OrganizationMember requireOrgRole(AuthPrincipal principal, UUID organizationId, OrgRole minimum);

    public ProjectAccess requireProject(AuthPrincipal principal, UUID projectId);

    public ProjectAccess requireProjectAdmin(AuthPrincipal principal, UUID projectId);

    public EnvironmentAccessInfo resolveEnvironment(AuthPrincipal principal, UUID environmentId);

    public List<ProjectAccess> accessibleProjects(AuthPrincipal principal, UUID organizationId);

    public List<EnvironmentAccessInfo> accessibleEnvironments(ProjectAccess projectAccess, AuthPrincipal principal);

    public List<EnvironmentAccessInfo> accessibleEnvironmentsInOrganization(AuthPrincipal principal, UUID organizationId);

    /**
     * Batched equivalent of calling {@link #accessibleEnvironments} per project: two queries regardless of project count.
     */
    public List<EnvironmentAccessInfo> accessibleEnvironmentsBatch(AuthPrincipal principal, List<ProjectAccess> projects);

    public EnvironmentAccessInfo buildInfo(Environment environment, Project project, OrgRole orgRole,
                                           ProjectRole projectRole, EnvironmentAccess grant);

    public void assertTokenScope(AuthPrincipal principal, String scope);

    public void assertTokenEnvironmentBinding(AuthPrincipal principal, EnvironmentAccessInfo info);

    public Map<UUID, EnvironmentAccess> grantsByEnvironment(AuthPrincipal principal);

    public Optional<EnvironmentAccess> explicitGrant(UUID environmentId, UUID userId);

    /**
     * Env access is computed from batched data in this variant for dashboard use.
     */
    public EnvironmentAccessInfo buildInfoForDashboard(Environment environment, Project project, OrgRole orgRole,
                                                       ProjectRole projectRole, EnvironmentAccess grant);
}
