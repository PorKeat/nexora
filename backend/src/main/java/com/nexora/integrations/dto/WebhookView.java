package com.nexora.integrations.dto;

import com.nexora.integrations.entity.Webhook;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record WebhookView(
        UUID id,
        UUID organizationId,
        String name,
        String url,
        List<String> events,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt,
        Instant lastDeliveryAt,
        String lastDeliveryStatus
) {
    public static WebhookView from(Webhook w) {
        return new WebhookView(w.getId(), w.getOrganizationId(), w.getName(), w.getUrl(), w.getEvents(), w.isEnabled(),
                w.getCreatedAt(), w.getUpdatedAt(), w.getLastDeliveryAt(), w.getLastDeliveryStatus());
    }
}
