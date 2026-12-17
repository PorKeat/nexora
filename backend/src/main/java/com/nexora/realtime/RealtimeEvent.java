package com.nexora.realtime;

import java.time.Instant;
import java.util.UUID;

/**
 * Server-sent event payload for real-time UI refresh. Contains only identifiers,
 * versions, action names and display metadata — never secret values, tokens, or keys.
 */
public record RealtimeEvent(
        String type,
        UUID organizationId,
        UUID projectId,
        UUID environmentId,
        Long version,
        String action,
        UUID actorId,
        String actorName,
        Instant occurredAt
) {

    public static RealtimeEvent environmentChanged(UUID organizationId, UUID projectId, UUID environmentId,
                                                   Long version, String action, UUID actorId, String actorName,
                                                   Instant occurredAt) {
        return new RealtimeEvent("environment.changed", organizationId, projectId, environmentId, version,
                action, actorId, actorName, occurredAt);
    }

    public static RealtimeEvent notificationCreated(Instant occurredAt) {
        return new RealtimeEvent("notification.created", null, null, null, null, null, null, null, occurredAt);
    }
}
