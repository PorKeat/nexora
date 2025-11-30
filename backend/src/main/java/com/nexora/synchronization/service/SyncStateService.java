package com.nexora.synchronization.service;

import com.nexora.common.web.RequestMeta.Actor;

import java.time.Instant;
import java.util.UUID;

/**
 * Records pull side effects (last-synced timestamp + audit) in an independent transaction so the read-consistent
 * pull snapshot is not disturbed by concurrent configuration writers.
 */
public interface SyncStateService {

    public void recordPull(UUID organizationId, UUID projectId, UUID environmentId, Actor actor, long version,
                           int variableCount, int secretCount, Instant now);
}
