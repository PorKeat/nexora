package com.nexora.notifications.dto;

import com.nexora.notifications.entity.Notification;

import java.time.Instant;
import java.util.UUID;

public record NotificationView(
        UUID id,
        String type,
        String title,
        String body,
        String link,
        UUID projectId,
        UUID environmentId,
        boolean read,
        Instant readAt,
        Instant createdAt
) {
    public static NotificationView from(Notification n) {
        return new NotificationView(n.getId(), n.getType(), n.getTitle(), n.getBody(), n.getLink(),
                n.getProjectId(), n.getEnvironmentId(), n.getReadAt() != null, n.getReadAt(), n.getCreatedAt());
    }
}
