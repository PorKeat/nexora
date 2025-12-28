package com.nexora.integrations.controller;

import com.nexora.integrations.service.WebhookService;
import com.nexora.integrations.dto.WebhookView;
import com.nexora.integrations.support.WebhookEvents;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta;
import com.nexora.integrations.dto.WebhookRequests.CreateWebhookRequest;
import com.nexora.integrations.dto.WebhookRequests.UpdateWebhookRequest;
import com.nexora.integrations.service.WebhookService.DeliveryView;
import com.nexora.integrations.service.WebhookService.WebhookSecretView;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/webhooks")
public class WebhookController {

    private final WebhookService webhookService;

    public WebhookController(WebhookService webhookService) {
        this.webhookService = webhookService;
    }

    public record WebhookList(List<WebhookView> items, List<String> availableEvents) {
    }

    public record DeliveryPage(List<DeliveryView> items, long total, int page, int size, int totalPages) {
    }

    @GetMapping
    public WebhookList list(@AuthenticationPrincipal AuthPrincipal principal, @RequestParam UUID orgId) {
        return new WebhookList(webhookService.list(principal, orgId), WebhookEvents.SUBSCRIBABLE);
    }

    @PostMapping
    public ResponseEntity<WebhookSecretView> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                    @Valid @RequestBody CreateWebhookRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(webhookService.create(principal, RequestMeta.actor(principal), request));
    }

    @PatchMapping("/{webhookId}")
    public WebhookView update(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID webhookId,
                              @Valid @RequestBody UpdateWebhookRequest request) {
        return webhookService.update(principal, RequestMeta.actor(principal), webhookId, request);
    }

    @DeleteMapping("/{webhookId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID webhookId) {
        webhookService.delete(principal, RequestMeta.actor(principal), webhookId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{webhookId}/test")
    public ResponseEntity<Map<String, Object>> test(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID webhookId) {
        UUID deliveryId = webhookService.test(principal, RequestMeta.actor(principal), webhookId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("deliveryId", deliveryId));
    }

    @GetMapping("/{webhookId}/deliveries")
    public DeliveryPage deliveries(@AuthenticationPrincipal AuthPrincipal principal, @PathVariable UUID webhookId,
                                   @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        Page<DeliveryView> result = webhookService.deliveries(principal, webhookId, page, size);
        return new DeliveryPage(result.getContent(), result.getTotalElements(), result.getNumber(), result.getSize(), result.getTotalPages());
    }
}
