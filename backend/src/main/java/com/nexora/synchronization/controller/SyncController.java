package com.nexora.synchronization.controller;

import com.nexora.synchronization.service.SyncService;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta;
import com.nexora.synchronization.dto.SyncDtos.SyncApplyRequest;
import com.nexora.synchronization.dto.SyncDtos.SyncApplyView;
import com.nexora.synchronization.dto.SyncDtos.SyncConfigView;
import com.nexora.synchronization.dto.SyncDtos.SyncPlanRequest;
import com.nexora.synchronization.dto.SyncDtos.SyncPlanView;
import com.nexora.synchronization.dto.SyncDtos.SyncStatusView;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/sync/environments/{environmentId}")
public class SyncController {

    private final SyncService syncService;

    public SyncController(SyncService syncService) {
        this.syncService = syncService;
    }

    @GetMapping("/status")
    public ResponseEntity<SyncStatusView> status(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId) {
        SyncStatusView status = syncService.status(principal, environmentId);
        return ResponseEntity.ok().header(HttpHeaders.ETAG, "\"" + status.etag() + "\"").body(status);
    }

    @GetMapping
    public ResponseEntity<SyncConfigView> pull(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                                               @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        SyncService.PullOutcome outcome = syncService.pull(principal, RequestMeta.actor(principal), environmentId, ifNoneMatch);
        if (outcome.notModified()) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).header(HttpHeaders.ETAG, outcome.quotedEtag()).build();
        }
        return ResponseEntity.ok().header(HttpHeaders.ETAG, outcome.quotedEtag()).body(outcome.config());
    }

    @PostMapping("/plan")
    public SyncPlanView plan(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                             @Valid @RequestBody SyncPlanRequest request) {
        return syncService.plan(principal, environmentId, request);
    }

    @PostMapping("/apply")
    public SyncApplyView apply(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID environmentId,
                               @Valid @RequestBody SyncApplyRequest request) {
        return syncService.apply(principal, RequestMeta.actor(principal), environmentId, request);
    }
}
