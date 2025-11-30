package com.nexora.synchronization.service.impl;

import com.nexora.audit.service.AuditService;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.entity.Environment;
import com.nexora.environments.repository.EnvironmentRepository;
import com.nexora.synchronization.service.SyncStateService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class SyncStateServiceImpl implements SyncStateService {

    private final EnvironmentRepository environmentRepository;
    private final AuditService auditService;

    public SyncStateServiceImpl(EnvironmentRepository environmentRepository, AuditService auditService) {
            this.environmentRepository = environmentRepository;
            this.auditService = auditService;
        }

        @Override
        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void recordPull(UUID organizationId, UUID projectId, UUID environmentId, Actor actor, long version,
                               int variableCount, int secretCount, Instant now) {
        environmentRepository.findById(environmentId).ifPresent(env -> {
            env.setLastSyncedAt(now);
            environmentRepository.save(env);
        });
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("version", version);
        meta.put("variableCount", variableCount);
        meta.put("secretCount", secretCount);
        if (actor != null && actor.tokenId() != null) {
            meta.put("via", "api_token");
        } else {
            meta.put("via", "session");
        }
        auditService.record(actor, organizationId, projectId, environmentId, "SYNC_PULL", "environment", environmentId, meta);
    }
}
