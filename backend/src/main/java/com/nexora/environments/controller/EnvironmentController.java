package com.nexora.environments.controller;

import com.nexora.environments.service.EnvironmentService;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta;
import com.nexora.environments.dto.EnvironmentDtos.CreateEnvironmentRequest;
import com.nexora.environments.dto.EnvironmentDtos.EnvironmentAccessView;
import com.nexora.environments.dto.EnvironmentDtos.EnvironmentDetail;
import com.nexora.environments.dto.EnvironmentDtos.SetEnvironmentAccessRequest;
import com.nexora.environments.dto.EnvironmentDtos.UpdateEnvironmentRequest;
import com.nexora.variables.service.VariableCommandService;
import com.nexora.variables.dto.VariableDtos.CopyResult;
import com.nexora.variables.dto.VariableDtos.CopyVariablesRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/environments")
public class EnvironmentController {

    private final EnvironmentService environmentService;
    private final VariableCommandService commandService;

    public EnvironmentController(EnvironmentService environmentService, VariableCommandService commandService) {
        this.environmentService = environmentService;
        this.commandService = commandService;
    }

    @GetMapping("/{environmentId}")
    public EnvironmentDetail get(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId) {
        return environmentService.getEnvironment(principal, environmentId);
    }

    @PatchMapping("/{environmentId}")
    public EnvironmentDetail update(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                    @Valid @RequestBody UpdateEnvironmentRequest request) {
        return environmentService.updateEnvironment(principal, RequestMeta.actor(principal), environmentId, request);
    }

    @DeleteMapping("/{environmentId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId) {
        environmentService.deleteEnvironment(principal, RequestMeta.actor(principal), environmentId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{environmentId}/access")
    public EnvironmentAccessView access(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId) {
        return environmentService.getEnvironmentAccess(principal, environmentId);
    }

    @PutMapping("/{environmentId}/access/{userId}")
    public EnvironmentAccessView grantAccess(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                             @PathVariable UUID userId, @Valid @RequestBody SetEnvironmentAccessRequest request) {
        return environmentService.setEnvironmentAccess(principal, RequestMeta.actor(principal), environmentId, userId, request);
    }

    @DeleteMapping("/{environmentId}/access/{userId}")
    public EnvironmentAccessView revokeAccess(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                              @PathVariable UUID userId) {
        return environmentService.removeEnvironmentAccess(principal, RequestMeta.actor(principal), environmentId, userId);
    }

    @PostMapping("/{environmentId}/copy")
    public CopyResult copy(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                           @Valid @RequestBody CopyVariablesRequest request) {
        return commandService.copyVariables(principal, RequestMeta.actor(principal), environmentId, request);
    }
}
