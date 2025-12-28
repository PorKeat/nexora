package com.nexora.integrations.service.impl;

import com.nexora.integrations.entity.Webhook;
import com.nexora.integrations.entity.WebhookDelivery;
import com.nexora.integrations.repository.WebhookDeliveryRepository;
import com.nexora.integrations.repository.WebhookRepository;
import com.nexora.integrations.service.WebhookDeliveryFinalizer;
import com.nexora.notifications.service.NotificationService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class WebhookDeliveryFinalizerImpl implements WebhookDeliveryFinalizer {

    private final WebhookRepository webhookRepository;
    private final WebhookDeliveryRepository deliveryRepository;
    private final NotificationService notificationService;

    public WebhookDeliveryFinalizerImpl(WebhookRepository webhookRepository,
                                        WebhookDeliveryRepository deliveryRepository,
                                        NotificationService notificationService) {
        this.webhookRepository = webhookRepository;
        this.deliveryRepository = deliveryRepository;
        this.notificationService = notificationService;
    }

    @Override
    @Transactional
    public void finalizeDelivery(UUID deliveryId, boolean success, Integer responseStatus, String errorMessage, int attempts) {
        WebhookDelivery delivery = deliveryRepository.findById(deliveryId).orElse(null);
        if (delivery == null) {
            return;
        }
        Instant now = Instant.now();
        delivery.setStatus(success ? "SUCCESS" : "FAILED");
        delivery.setResponseStatus(responseStatus);
        delivery.setErrorMessage(errorMessage == null ? null : truncate(errorMessage, 500));
        delivery.setAttempts(attempts);
        delivery.setDeliveredAt(now);
        deliveryRepository.save(delivery);
        Webhook webhook = webhookRepository.findById(delivery.getWebhookId()).orElse(null);
        if (webhook != null) {
            webhook.setLastDeliveryAt(now);
            webhook.setLastDeliveryStatus(delivery.getStatus());
            webhookRepository.save(webhook);
            if (!success) {
                notificationService.notifyWebhookFailure(webhook.getOrganizationId(), webhook.getName(), delivery.getEvent(),
                        errorMessage == null ? "delivery failed" : errorMessage);
            }
        }
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }
}
