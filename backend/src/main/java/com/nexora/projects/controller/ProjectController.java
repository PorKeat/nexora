package com.nexora.projects.controller;

import com.nexora.projects.service.ProjectService;

import com.nexora.audit.service.AuditQueryService;
import com.nexora.audit.dto.AuditView;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta;
import com.nexora.environments.dto.EnvironmentDtos.CompareView;
import com.nexora.environments.dto.EnvironmentDtos.CreateEnvironmentRequest;
import com.nexora.environments.dto.EnvironmentDtos.EnvironmentDetail;
import com.nexora.environments.service.EnvironmentService;
import com.nexora.projects.dto.ProjectDtos.CreateProjectRequest;
import com.nexora.projects.dto.ProjectDtos.ProjectDetail;
import com.nexora.projects.dto.ProjectDtos.ProjectMemberView;
import com.nexora.projects.dto.ProjectDtos.ProjectMembersView;
import com.nexora.projects.dto.ProjectDtos.ProjectPage;
import com.nexora.projects.dto.ProjectDtos.UpdateProjectMemberRequest;
import com.nexora.projects.dto.ProjectDtos.UpdateProjectRequest;
import com.nexora.projects.dto.ProjectDtos.UpsertProjectMemberRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class ProjectController {

    private final ProjectService projectService;
    private final EnvironmentService environmentService;
    private final AuditQueryService auditQueryService;

    public ProjectController(ProjectService projectService, EnvironmentService environmentService,
                             AuditQueryService auditQueryService) {
        this.projectService = projectService;
        this.environmentService = environmentService;
        this.auditQueryService = auditQueryService;
    }

    public record ActivityList(List<AuditView> items) {
    }

    @GetMapping("/organizations/{organizationId}/projects")
    public ProjectPage list(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId,
                            @RequestParam(required = false) String status,
                            @RequestParam(defaultValue = "0") int page,
                            @RequestParam(defaultValue = "24") int size) {
        return projectService.listProjects(principal, organizationId, status, page, size);
    }

    @PostMapping("/organizations/{organizationId}/projects")
    public ResponseEntity<ProjectDetail> create(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID organizationId,
                                                @Valid @RequestBody CreateProjectRequest request) {
        ProjectDetail detail = projectService.createProject(principal, RequestMeta.actor(principal), organizationId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(detail);
    }

    @GetMapping("/projects/{projectId}")
    public ProjectDetail get(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID projectId) {
        return projectService.getProject(principal, projectId);
    }

    @PatchMapping("/projects/{projectId}")
    public ProjectDetail update(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID projectId,
                                @Valid @RequestBody UpdateProjectRequest request) {
        return projectService.updateProject(principal, RequestMeta.actor(principal), projectId, request);
    }

    @DeleteMapping("/projects/{projectId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID projectId) {
        projectService.deleteProject(principal, RequestMeta.actor(principal), projectId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/projects/{projectId}/members")
    public ProjectMembersView members(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID projectId) {
        return projectService.listProjectMembers(principal, projectId);
    }

    @PostMapping("/projects/{projectId}/members")
    public ResponseEntity<ProjectMemberView> addMember(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID projectId,
                                                       @Valid @RequestBody UpsertProjectMemberRequest request) {
        ProjectMemberView view = projectService.addProjectMember(principal, RequestMeta.actor(principal), projectId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(view);
    }

    @PatchMapping("/projects/{projectId}/members/{userId}")
    public ProjectMemberView updateMember(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID projectId,
                                          @PathVariable UUID userId, @Valid @RequestBody UpdateProjectMemberRequest request) {
        return projectService.updateProjectMemberRole(principal, RequestMeta.actor(principal), projectId, userId, request);
    }

    @DeleteMapping("/projects/{projectId}/members/{userId}")
    public ResponseEntity<Void> removeMember(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID projectId,
                                             @PathVariable UUID userId) {
        projectService.removeProjectMember(principal, RequestMeta.actor(principal), projectId, userId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/projects/{projectId}/activity")
    public ActivityList activity(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID projectId,
                                 @RequestParam(defaultValue = "20") int limit) {
        return new ActivityList(auditQueryService.projectActivity(principal, projectId, limit));
    }

    @PostMapping("/projects/{projectId}/environments")
    public ResponseEntity<EnvironmentDetail> createEnvironment(@AuthenticationPrincipal AuthPrincipal principal,
                                                                @PathVariable UUID projectId,
                                                                @Valid @RequestBody CreateEnvironmentRequest request) {
        EnvironmentDetail detail = environmentService.createEnvironment(principal, RequestMeta.actor(principal), projectId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(detail);
    }

    @GetMapping("/projects/{projectId}/compare")
    public CompareView compare(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID projectId,
                               @RequestParam UUID base, @RequestParam UUID target) {
        return environmentService.compare(principal, projectId, base, target);
    }
}
