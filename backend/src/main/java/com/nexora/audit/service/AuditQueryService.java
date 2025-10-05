package com.nexora.audit.service;

import com.nexora.audit.dto.AuditView;
import com.nexora.auth.security.AuthPrincipal;

import org.springframework.data.domain.Page;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AuditQueryService {

    public Page<AuditView> listOrganizationAudit(AuthPrincipal principal, UUID organizationId, UUID projectId,
                                                 UUID environmentId, String action, UUID actorUserId,
                                                 Instant from, Instant to, int page, int size);

    public List<AuditView> projectActivity(AuthPrincipal principal, UUID projectId, int limit);
}
