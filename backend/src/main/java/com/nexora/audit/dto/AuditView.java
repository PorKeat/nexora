package com.nexora.audit.dto;

import com.nexora.audit.entity.AuditLog;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AuditView(
        UUID id,
        String action,
        String actorName,
        String actorEmail,
        UUID actorUserId,
        UUID projectId,
        UUID environmentId,
        String resourceType,
        UUID resourceId,
        Map<String, Object> metadata,
        String ipAddress,
        Instant createdAt
) {
    public static AuditView from(AuditLog log) {
        return new AuditView(log.getId(), log.getAction(), log.getActorName(), log.getActorEmail(), log.getActorUserId(),
                log.getProjectId(), log.getEnvironmentId(), log.getResourceType(), log.getResourceId(),
                log.getMetadata(), log.getIpAddress(), log.getCreatedAt());
    }
}
