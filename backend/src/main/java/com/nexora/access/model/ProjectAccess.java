package com.nexora.access.model;

import com.nexora.organization.model.OrgRole;
import com.nexora.projects.entity.Project;
import com.nexora.projects.model.ProjectRole;

public record ProjectAccess(Project project, OrgRole orgRole, ProjectRole projectRole) {

    public boolean isAdmin() {
        return projectRole == ProjectRole.ADMIN;
    }

    public boolean archived() {
        return Project.ARCHIVED.equals(project.getStatus());
    }

    public boolean canManageProject() {
        return projectRole == ProjectRole.ADMIN;
    }
}
