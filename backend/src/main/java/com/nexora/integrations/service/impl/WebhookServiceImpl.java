package com.nexora.integrations.service.impl;

import com.nexora.access.service.AccessService;
import com.nexora.audit.service.AuditService;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.config.AppProperties;
import com.nexora.common.util.Hashes;
import com.nexora.common.web.ApiException;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.integrations.dto.WebhookRequests;
import com.nexora.integrations.dto.WebhookView;
import com.nexora.integrations.entity.Webhook;
import com.nexora.integrations.entity.WebhookDelivery;
import com.nexora.integrations.event.WebhookEnqueuedEvent;
import com.nexora.integrations.repository.WebhookDeliveryRepository;
import com.nexora.integrations.repository.WebhookRepository;
import com.nexora.integrations.service.WebhookService;
import com.nexora.integrations.support.WebhookEvents;
import com.nexora.integrations.support.WebhookUrlValidator;
import com.nexora.organization.model.OrgRole;
import com.nexora.secrets.model.EncryptedPayload;
import com.nexora.secrets.service.EnvelopeCryptoService;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class WebhookServiceImpl implements WebhookService {

    private final WebhookRepository webhookRepository;
    private final WebhookDeliveryRepository deliveryRepository;
    private final EnvelopeCryptoService crypto;
    private final AccessService accessService;
    private final AuditService auditService;
    private final AppProperties properties;
    private final WebhookUrlValidator urlValidator;
    private final ApplicationEventPublisher eventPublisher;

    public WebhookServiceImpl(WebhookRepository webhookRepository,
                              WebhookDeliveryRepository deliveryRepository,
                              EnvelopeCryptoService crypto,
                              AccessService accessService,
                              AuditService auditService,
                              AppProperties properties,
                              WebhookUrlValidator urlValidator,
                              ApplicationEventPublisher eventPublisher) {
        this.webhookRepository = webhookRepository;
        this.deliveryRepository = deliveryRepository;
        this.crypto = crypto;
        this.accessService = accessService;
        this.auditService = auditService;
        this.properties = properties;
        this.urlValidator = urlValidator;
        this.eventPublisher = eventPublisher;
    }

    @Override
    @Transactional(readOnly = true)
    public List<WebhookView> list(AuthPrincipal principal, UUID organizationId) {
        accessService.requireOrgRole(principal, organizationId, OrgRole.ADMIN);
        return webhookRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId).stream().map(WebhookView::from).toList();
    }

    @Override
    @Transactional
    public WebhookSecretView create(AuthPrincipal principal, Actor actor, WebhookRequests.CreateWebhookRequest request) {
        accessService.requireOrgRole(principal, request.organizationId(), OrgRole.ADMIN);
        List<String> events = validateEvents(request.events());
        String url = request.url().trim();
        urlValidator.validate(url, properties.getWebhooks().isAllowHttp(), properties.getWebhooks().isAllowPrivateTargets());
        UUID id = UUID.randomUUID();
        String secret = "whsec_" + Hashes.randomToken(32);
        EncryptedPayload encrypted = crypto.encrypt(request.organizationId(), "webhook-secret", id.toString(), secret);
        Webhook webhook = new Webhook();
        webhook.setId(id);
        webhook.setOrganizationId(request.organizationId());
        webhook.setName(request.name().trim());
        webhook.setUrl(url);
        webhook.setEvents(events);
        webhook.setSigningSecretCiphertext(encrypted.ciphertext());
        webhook.setSigningSecretNonce(encrypted.nonce());
        webhook.setSigningSecretKeyId(encrypted.keyId());
        webhook.setEnabled(true);
        webhook.setCreatedBy(actor.userId());
        webhookRepository.save(webhook);
        auditService.record(actor, request.organizationId(), null, null, "WEBHOOK_CREATED", "webhook", id,
                Map.of("name", webhook.getName(), "events", events));
        // Flush so createdAt is populated in the response view.
        webhookRepository.flush();
        return new WebhookSecretView(WebhookView.from(webhook), secret);
    }

    @Override
    @Transactional
    public WebhookView update(AuthPrincipal principal, Actor actor, UUID id, WebhookRequests.UpdateWebhookRequest request) {
        Webhook webhook = webhookRepository.findById(id).orElseThrow(() -> ApiException.notFound("Webhook"));
        accessService.requireOrgRole(principal, webhook.getOrganizationId(), OrgRole.ADMIN);
        if (request.name() != null) {
            if (request.name().isBlank()) {
                throw ApiException.unprocessable("INVALID_NAME", "Webhook name cannot be blank");
            }
            webhook.setName(request.name().trim());
        }
        if (request.url() != null) {
            String url = request.url().trim();
            urlValidator.validate(url, properties.getWebhooks().isAllowHttp(), properties.getWebhooks().isAllowPrivateTargets());
            webhook.setUrl(url);
        }
        if (request.events() != null) {
            webhook.setEvents(validateEvents(request.events()));
        }
        if (request.enabled() != null) {
            webhook.setEnabled(request.enabled());
        }
        webhookRepository.save(webhook);
        auditService.record(actor, webhook.getOrganizationId(), null, null, "WEBHOOK_UPDATED", "webhook", id,
                Map.of("name", webhook.getName(), "enabled", webhook.isEnabled()));
        return WebhookView.from(webhook);
    }

    @Override
    @Transactional
    public void delete(AuthPrincipal principal, Actor actor, UUID id) {
        Webhook webhook = webhookRepository.findById(id).orElseThrow(() -> ApiException.notFound("Webhook"));
        accessService.requireOrgRole(principal, webhook.getOrganizationId(), OrgRole.ADMIN);
        webhookRepository.delete(webhook);
        auditService.record(actor, webhook.getOrganizationId(), null, null, "WEBHOOK_DELETED", "webhook", id,
                Map.of("name", webhook.getName()));
    }

    @Override
    @Transactional
    public UUID test(AuthPrincipal principal, Actor actor, UUID id) {
        Webhook webhook = webhookRepository.findById(id).orElseThrow(() -> ApiException.notFound("Webhook"));
        accessService.requireOrgRole(principal, webhook.getOrganizationId(), OrgRole.ADMIN);
        WebhookDelivery delivery = newDelivery(webhook, WebhookEvents.WEBHOOK_TEST,
                Map.of("message", "This is a test delivery from Nexora", "triggeredBy", actor.email() == null ? "admin" : actor.email()));
        deliveryRepository.save(delivery);
        auditService.record(actor, webhook.getOrganizationId(), null, null, "WEBHOOK_TESTED", "webhook", id,
                Map.of("deliveryId", delivery.getId()));
        eventPublisher.publishEvent(new WebhookEnqueuedEvent(List.of(delivery.getId())));
        return delivery.getId();
    }

    @Override
    @Transactional(readOnly = true)
    public Page<DeliveryView> deliveries(AuthPrincipal principal, UUID id, int page, int size) {
        Webhook webhook = webhookRepository.findById(id).orElseThrow(() -> ApiException.notFound("Webhook"));
        accessService.requireOrgRole(principal, webhook.getOrganizationId(), OrgRole.ADMIN);
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 50), Sort.by(Sort.Direction.DESC, "createdAt"));
        return deliveryRepository.findByWebhookIdOrderByCreatedAtDesc(id, pageable).map(DeliveryView::from);
    }

    /**
     * Enqueue signed webhook deliveries inside the caller's transaction. Payloads must never contain secret values.
     * Delivery happens only after the surrounding transaction commits.
     */
    @Override
    @Transactional
    public void enqueueEvent(UUID organizationId, String event, Map<String, Object> data) {
        List<Webhook> webhooks = webhookRepository.findByOrganizationIdAndEnabledTrue(organizationId);
        List<UUID> deliveryIds = new ArrayList<>();
        for (Webhook webhook : webhooks) {
            if (webhook.getEvents() != null && webhook.getEvents().contains(event)) {
                WebhookDelivery delivery = newDelivery(webhook, event, data == null ? Map.of() : data);
                deliveryRepository.save(delivery);
                deliveryIds.add(delivery.getId());
            }
        }
        if (!deliveryIds.isEmpty()) {
            eventPublisher.publishEvent(new WebhookEnqueuedEvent(List.copyOf(deliveryIds)));
        }
    }

    private WebhookDelivery newDelivery(Webhook webhook, String event, Map<String, Object> data) {
        UUID deliveryId = UUID.randomUUID();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", deliveryId.toString());
        payload.put("event", event);
        payload.put("createdAt", Instant.now().toString());
        payload.put("organizationId", webhook.getOrganizationId().toString());
        payload.put("data", data);
        WebhookDelivery delivery = new WebhookDelivery();
        delivery.setId(deliveryId);
        delivery.setWebhookId(webhook.getId());
        delivery.setEvent(event);
        delivery.setPayload(payload);
        delivery.setStatus("PENDING");
        delivery.setAttempts(0);
        delivery.setCreatedAt(Instant.now());
        return delivery;
    }

    private List<String> validateEvents(List<String> events) {
        if (events == null || events.isEmpty()) {
            throw ApiException.unprocessable("INVALID_WEBHOOK_EVENTS", "Select at least one webhook event");
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String event : events) {
            if (!WebhookEvents.SUBSCRIBABLE.contains(event)) {
                throw ApiException.unprocessable("INVALID_WEBHOOK_EVENTS", "Unsupported webhook event");
            }
            unique.add(event);
        }
        return new ArrayList<>(unique);
    }
}
