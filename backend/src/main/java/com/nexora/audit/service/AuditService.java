package com.nexora.audit.service;

import com.nexora.common.web.RequestMeta.Actor;

import java.util.Map;
import java.util.UUID;

public interface AuditService {

    /**
     * Append an audit event. Callers must only pass non-sensitive metadata (never values, tokens, or keys).
     */
    public void record(Actor actor, UUID organizationId, UUID projectId, UUID environmentId,
                       String action, String resourceType, UUID resourceId, Map<String, Object> metadata);

    /**
     * Persist an event even when the caller's transaction rolls back (used for failed authentication attempts).
     */
    public void recordIndependent(Actor actor, UUID organizationId, UUID projectId, UUID environmentId,
                                  String action, String resourceType, UUID resourceId, Map<String, Object> metadata);
}
