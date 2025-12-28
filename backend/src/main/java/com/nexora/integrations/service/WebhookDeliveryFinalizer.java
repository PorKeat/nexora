package com.nexora.integrations.service;

import java.util.UUID;

public interface WebhookDeliveryFinalizer {

    public void finalizeDelivery(UUID deliveryId, boolean success, Integer responseStatus, String errorMessage, int attempts);
}
