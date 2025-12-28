package com.nexora.integrations.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.integrations.dto.WebhookRequests;
import com.nexora.integrations.dto.WebhookView;
import com.nexora.integrations.entity.WebhookDelivery;

import org.springframework.data.domain.Page;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface WebhookService {

    public record WebhookSecretView(WebhookView webhook, String signingSecret) {
    }

    public record DeliveryView(UUID id, UUID webhookId, String event, Map<String, Object> payload, String status,
                               Integer responseStatus, String errorMessage, int attempts, Instant createdAt,
                               Instant deliveredAt) {
        public static DeliveryView from(WebhookDelivery d) {
            return new DeliveryView(d.getId(), d.getWebhookId(), d.getEvent(), d.getPayload(), d.getStatus(),
                    d.getResponseStatus(), d.getErrorMessage(), d.getAttempts(), d.getCreatedAt(), d.getDeliveredAt());
        }
    }

    public List<WebhookView> list(AuthPrincipal principal, UUID organizationId);

    public WebhookSecretView create(AuthPrincipal principal, Actor actor, WebhookRequests.CreateWebhookRequest request);

    public WebhookView update(AuthPrincipal principal, Actor actor, UUID id, WebhookRequests.UpdateWebhookRequest request);

    public void delete(AuthPrincipal principal, Actor actor, UUID id);

    public UUID test(AuthPrincipal principal, Actor actor, UUID id);

    public Page<DeliveryView> deliveries(AuthPrincipal principal, UUID id, int page, int size);

    /**
     * Enqueue signed webhook deliveries inside the caller's transaction. Payloads must never contain secret values.
     * Delivery happens only after the surrounding transaction commits.
     */
    public void enqueueEvent(UUID organizationId, String event, Map<String, Object> data);
}
