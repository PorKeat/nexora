package com.nexora.integrations.config;

import com.nexora.integrations.entity.Webhook;
import com.nexora.integrations.entity.WebhookDelivery;
import com.nexora.integrations.repository.WebhookRepository;
import com.nexora.integrations.repository.WebhookDeliveryRepository;
import com.nexora.integrations.service.WebhookDeliveryFinalizer;
import com.nexora.integrations.support.WebhookUrlValidator;

import com.nexora.common.config.AppProperties;
import com.nexora.common.util.Hashes;
import com.nexora.secrets.service.EnvelopeCryptoService;
import tools.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;

/**
 * Delivers signed webhook payloads after commit. Never includes secret values in payloads or logs.
 */
@Slf4j
@Component
public class WebhookDeliveryWorker {

    private static final int MAX_ATTEMPTS = 3;

    private final WebhookRepository webhookRepository;
    private final WebhookDeliveryRepository deliveryRepository;
    private final EnvelopeCryptoService crypto;
    private final WebhookUrlValidator urlValidator;
    private final WebhookDeliveryFinalizer finalizer;
    private final AppProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public WebhookDeliveryWorker(WebhookRepository webhookRepository,
                                 WebhookDeliveryRepository deliveryRepository,
                                 EnvelopeCryptoService crypto,
                                 WebhookUrlValidator urlValidator,
                                 WebhookDeliveryFinalizer finalizer,
                                 AppProperties properties,
                                 ObjectMapper objectMapper) {
        this.webhookRepository = webhookRepository;
        this.deliveryRepository = deliveryRepository;
        this.crypto = crypto;
        this.urlValidator = urlValidator;
        this.finalizer = finalizer;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Async("webhookExecutor")
    public void deliver(UUID deliveryId) {
        WebhookDelivery delivery = deliveryRepository.findById(deliveryId).orElse(null);
        if (delivery == null || !"PENDING".equals(delivery.getStatus())) {
            return;
        }
        Webhook webhook = webhookRepository.findById(delivery.getWebhookId()).orElse(null);
        if (webhook == null || !webhook.isEnabled()) {
            finalizer.finalizeDelivery(deliveryId, false, null, "Webhook is disabled or no longer exists", 0);
            return;
        }
        byte[] secretBytes = null;
        try {
            String payload;
            try {
                payload = objectMapper.writeValueAsString(delivery.getPayload());
            } catch (Exception e) {
                finalizer.finalizeDelivery(deliveryId, false, null, "Payload serialization failed", 0);
                return;
            }
            String secret = crypto.decrypt(webhook.getOrganizationId(), "webhook-secret", webhook.getId().toString(),
                    webhook.getSigningSecretCiphertext(), webhook.getSigningSecretNonce(), webhook.getSigningSecretKeyId());
            secretBytes = secret.getBytes(StandardCharsets.UTF_8);
            boolean success = false;
            Integer lastStatus = null;
            String lastError = null;
            int attempts = 0;
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                attempts = attempt;
                try {
                    urlValidator.validate(webhook.getUrl(), properties.getWebhooks().isAllowHttp(),
                            properties.getWebhooks().isAllowPrivateTargets());
                    String signature = "sha256=" + Hashes.hmacSha256Hex(secretBytes, payload.getBytes(StandardCharsets.UTF_8));
                    HttpRequest request = HttpRequest.newBuilder(URI.create(webhook.getUrl()))
                            .timeout(Duration.ofSeconds(Math.max(1, properties.getWebhooks().getTimeoutSeconds())))
                            .header("Content-Type", "application/json")
                            .header("User-Agent", "Nexora-Webhook/1.0")
                            .header("X-Nexora-Event", delivery.getEvent())
                            .header("X-Nexora-Delivery", delivery.getId().toString())
                            .header("X-Nexora-Signature", signature)
                            .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                            .build();
                    HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
                    lastStatus = response.statusCode();
                    if (lastStatus >= 200 && lastStatus < 300) {
                        success = true;
                        lastError = null;
                        break;
                    }
                    lastError = "Target responded with HTTP " + lastStatus;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    lastError = "Delivery interrupted";
                    break;
                } catch (Exception e) {
                    lastError = "Delivery failed (" + e.getClass().getSimpleName() + ")";
                }
                if (attempt < MAX_ATTEMPTS) {
                    try {
                        Thread.sleep(200L * attempt);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            finalizer.finalizeDelivery(deliveryId, success, lastStatus, lastError, attempts);
        } catch (RuntimeException e) {
            // Never log the URL/secret; record a generic failure for operators.
            log.warn("Webhook delivery {} could not be processed", deliveryId);
            finalizer.finalizeDelivery(deliveryId, false, null, "Delivery could not be processed", 0);
        } finally {
            if (secretBytes != null) {
                Arrays.fill(secretBytes, (byte) 0);
            }
        }
    }
}
