package com.nexora.projects.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.projects.dto.ProjectDtos.CreateProjectRequest;
import com.nexora.projects.dto.ProjectDtos.ProjectDetail;
import com.nexora.projects.dto.ProjectDtos.ProjectMembersView;
import com.nexora.projects.dto.ProjectDtos.ProjectMemberView;
import com.nexora.projects.dto.ProjectDtos.ProjectPage;
import com.nexora.projects.dto.ProjectDtos.UpdateProjectMemberRequest;
import com.nexora.projects.dto.ProjectDtos.UpdateProjectRequest;
import com.nexora.projects.dto.ProjectDtos.UpsertProjectMemberRequest;

import java.util.UUID;

public interface ProjectService {

    public ProjectDetail createProject(AuthPrincipal principal, Actor actor, UUID organizationId, CreateProjectRequest request);

    public ProjectPage listProjects(AuthPrincipal principal, UUID organizationId, String status, int page, int size);

    public ProjectDetail getProject(AuthPrincipal principal, UUID projectId);

    public ProjectDetail updateProject(AuthPrincipal principal, Actor actor, UUID projectId, UpdateProjectRequest request);

    public void deleteProject(AuthPrincipal principal, Actor actor, UUID projectId);

    public ProjectMembersView listProjectMembers(AuthPrincipal principal, UUID projectId);

    public ProjectMemberView addProjectMember(AuthPrincipal principal, Actor actor, UUID projectId, UpsertProjectMemberRequest request);

    public ProjectMemberView updateProjectMemberRole(AuthPrincipal principal, Actor actor, UUID projectId, UUID userId,
                                                     UpdateProjectMemberRequest request);

    public void removeProjectMember(AuthPrincipal principal, Actor actor, UUID projectId, UUID userId);
}
