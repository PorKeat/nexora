package com.nexora.access.model;

import com.nexora.environments.model.EnvRole;
import com.nexora.environments.entity.Environment;
import com.nexora.environments.entity.EnvironmentAccess;
import com.nexora.organization.model.OrgRole;
import com.nexora.projects.entity.Project;
import com.nexora.projects.model.ProjectRole;

public record EnvironmentAccessInfo(
        Environment environment,
        Project project,
        OrgRole orgRole,
        ProjectRole projectRole,
        EnvRole environmentRole,
        boolean canRead,
        boolean canWrite,
        boolean canReveal,
        boolean canManage,
        EnvironmentAccess explicitGrant,
        boolean archived
) {
    public ProjectAccess projectAccess() {
        return new ProjectAccess(project, orgRole, projectRole);
    }
}
