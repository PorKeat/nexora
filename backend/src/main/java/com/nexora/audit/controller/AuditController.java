package com.nexora.audit.controller;

import com.nexora.audit.dto.AuditView;
import com.nexora.audit.service.AuditQueryService;

import com.nexora.auth.security.AuthPrincipal;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {

    private final AuditQueryService auditQueryService;

    public AuditController(AuditQueryService auditQueryService) {
        this.auditQueryService = auditQueryService;
    }

    public record AuditPage(List<AuditView> items, long total, int page, int size, int totalPages) {
    }

    @GetMapping
    public AuditPage list(@AuthenticationPrincipal AuthPrincipal principal,
                          @RequestParam UUID orgId,
                          @RequestParam(required = false) UUID projectId,
                          @RequestParam(required = false) UUID environmentId,
                          @RequestParam(required = false) String action,
                          @RequestParam(required = false) UUID actorId,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                          @RequestParam(defaultValue = "0") int page,
                          @RequestParam(defaultValue = "30") int size) {
        Page<AuditView> result = auditQueryService.listOrganizationAudit(principal, orgId, projectId, environmentId,
                action, actorId, from, to, page, size);
        return new AuditPage(result.getContent(), result.getTotalElements(), result.getNumber(), result.getSize(), result.getTotalPages());
    }
}
