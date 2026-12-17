package com.nexora.synchronization.controller;

import com.nexora.synchronization.service.SyncService;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.environments.dto.EnvironmentDtos.CompareView;
import com.nexora.synchronization.dto.SyncDtos.CliMeView;
import com.nexora.synchronization.dto.SyncDtos.CliProjectsView;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/cli")
public class CliController {

    private final SyncService syncService;

    public CliController(SyncService syncService) {
        this.syncService = syncService;
    }

    @GetMapping("/projects")
    public CliProjectsView projects(@AuthenticationPrincipal AuthPrincipal principal) {
        return syncService.cliProjects(principal);
    }

    @GetMapping("/me")
    public CliMeView me(@AuthenticationPrincipal AuthPrincipal principal) {
        return syncService.cliMe(principal);
    }

    @GetMapping("/projects/{projectId}/compare")
    public CompareView compare(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID projectId,
                               @RequestParam(required = false) UUID base,
                               @RequestParam(required = false) UUID target) {
        return syncService.cliCompare(principal, projectId, base, target);
    }
}
