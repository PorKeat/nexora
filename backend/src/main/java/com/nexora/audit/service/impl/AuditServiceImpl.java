package com.nexora.audit.service.impl;

import com.nexora.audit.entity.AuditLog;
import com.nexora.audit.repository.AuditLogRepository;
import com.nexora.audit.service.AuditService;
import com.nexora.common.web.RequestMeta.Actor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class AuditServiceImpl implements AuditService {

    private final AuditLogRepository auditLogRepository;

    public AuditServiceImpl(AuditLogRepository auditLogRepository) {
            this.auditLogRepository = auditLogRepository;
        }

        /**
         * Append an audit event. Callers must only pass non-sensitive metadata (never values, tokens, or keys).
         */
        @Override
        @Transactional
        public void record(Actor actor, UUID organizationId, UUID projectId, UUID environmentId,
                           String action, String resourceType, UUID resourceId, Map<String, Object> metadata) {
        persist(actor, organizationId, projectId, environmentId, action, resourceType, resourceId, metadata);
    }

    /**
     * Persist an event even when the caller's transaction rolls back (used for failed authentication attempts).
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependent(Actor actor, UUID organizationId, UUID projectId, UUID environmentId,
                                  String action, String resourceType, UUID resourceId, Map<String, Object> metadata) {
        persist(actor, organizationId, projectId, environmentId, action, resourceType, resourceId, metadata);
    }

    private void persist(Actor actor, UUID organizationId, UUID projectId, UUID environmentId,
                         String action, String resourceType, UUID resourceId, Map<String, Object> metadata) {
        AuditLog log = new AuditLog();
        log.setId(UUID.randomUUID());
        log.setOrganizationId(organizationId);
        log.setProjectId(projectId);
        log.setEnvironmentId(environmentId);
        if (actor != null) {
            log.setActorUserId(actor.userId());
            log.setActorTokenId(actor.tokenId());
            log.setActorEmail(actor.email());
            log.setActorName(actor.name());
            log.setIpAddress(actor.ipAddress());
            log.setUserAgent(actor.userAgent());
        }
        log.setAction(action);
        log.setResourceType(resourceType);
        log.setResourceId(resourceId);
        Map<String, Object> safe = new LinkedHashMap<>();
        if (metadata != null) {
            metadata.forEach((k, v) -> {
                if (v != null) {
                    safe.put(k, v);
                }
            });
        }
        log.setMetadata(safe);
        log.setCreatedAt(Instant.now());
        auditLogRepository.save(log);
    }
}
