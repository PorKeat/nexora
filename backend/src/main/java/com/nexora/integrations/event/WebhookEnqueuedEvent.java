package com.nexora.integrations.event;

import java.util.List;
import java.util.UUID;

public record WebhookEnqueuedEvent(List<UUID> deliveryIds) {
}
