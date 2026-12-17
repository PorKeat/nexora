package com.nexora.notifications.service.impl;

import com.nexora.access.service.AccessService;
import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.ApiException;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.entity.Environment;
import com.nexora.notifications.dto.NotificationPage;
import com.nexora.notifications.dto.NotificationView;
import com.nexora.notifications.entity.Notification;
import com.nexora.notifications.repository.NotificationRepository;
import com.nexora.notifications.service.NotificationService;
import com.nexora.organization.model.OrgRole;
import com.nexora.organization.repository.OrganizationMemberRepository;
import com.nexora.projects.entity.Project;
import com.nexora.projects.repository.ProjectMemberRepository;
import com.nexora.realtime.RealtimeNotifier;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class NotificationServiceImpl implements NotificationService {

    private final NotificationRepository repository;
    private final ProjectMemberRepository projectMemberRepository;
    private final OrganizationMemberRepository organizationMemberRepository;
    private final AccessService accessService;
    private final RealtimeNotifier realtimeNotifier;

    public NotificationServiceImpl(NotificationRepository repository,
                                   ProjectMemberRepository projectMemberRepository,
                                   OrganizationMemberRepository organizationMemberRepository,
                                   AccessService accessService,
                                   RealtimeNotifier realtimeNotifier) {
        this.repository = repository;
        this.projectMemberRepository = projectMemberRepository;
        this.organizationMemberRepository = organizationMemberRepository;
        this.accessService = accessService;
        this.realtimeNotifier = realtimeNotifier;
    }

    @Override
    @Transactional
    public void notifyEnvironmentUpdated(Project project, Environment environment, Actor actor, long version,
                                         String message) {
        Set<UUID> recipients = new LinkedHashSet<>(projectMemberRepository.findUserIdsByProjectId(project.getId()));
        recipients.remove(actor.userId());
        String who = displayActor(actor);
        String body = truncate(who + " " + lowerFirst(message) + " (v" + version + ").", 500);
        String link = "/app/projects/" + project.getId() + "/environments/" + environment.getId();
        for (UUID userId : recipients) {
            create(userId, project.getOrganizationId(), project.getId(), environment.getId(),
                    "ENVIRONMENT_UPDATED", environment.getName() + " updated in " + project.getName(), body, link);
        }
    }

    @Override
    @Transactional
    public void notifySecretRevealed(Project project, Environment environment, Actor actor, String key) {
        Set<UUID> recipients = new LinkedHashSet<>();
        recipients.addAll(projectMemberRepository.findProjectAdminIds(project.getId()));
        recipients.addAll(organizationMemberRepository.findUserIdsByOrganizationIdAndRoleIn(project.getOrganizationId(),
                List.of(OrgRole.OWNER, OrgRole.ADMIN)));
        recipients.remove(actor.userId());
        String body = truncate(displayActor(actor) + " revealed " + key + " in " + environment.getName() + " (" + project.getName() + ").", 500);
        String link = "/app/projects/" + project.getId() + "/environments/" + environment.getId();
        for (UUID userId : recipients) {
            create(userId, project.getOrganizationId(), project.getId(), environment.getId(),
                    "SECRET_REVEALED", "Secret revealed", body, link);
        }
    }

    @Override
    @Transactional
    public void notifySecretsExported(Project project, Environment environment, Actor actor, int secretCount) {
        if (secretCount <= 0) {
            return;
        }
        Set<UUID> recipients = new LinkedHashSet<>(organizationMemberRepository
                .findUserIdsByOrganizationIdAndRoleIn(project.getOrganizationId(), List.of(OrgRole.OWNER, OrgRole.ADMIN)));
        recipients.addAll(projectMemberRepository.findProjectAdminIds(project.getId()));
        recipients.remove(actor.userId());
        String body = truncate(displayActor(actor) + " exported " + secretCount + " secret" + (secretCount == 1 ? "" : "s")
                + " from " + environment.getName() + " (" + project.getName() + ").", 500);
        String link = "/app/projects/" + project.getId() + "/environments/" + environment.getId();
        for (UUID userId : recipients) {
            create(userId, project.getOrganizationId(), project.getId(), environment.getId(),
                    "SECRETS_EXPORTED", "Secrets exported", body, link);
        }
    }

    @Override
    @Transactional
    public void notifyWebhookFailure(UUID organizationId, String webhookName, String event, String errorSummary) {
        List<UUID> recipients = organizationMemberRepository.findUserIdsByOrganizationIdAndRoleIn(organizationId,
                List.of(OrgRole.OWNER, OrgRole.ADMIN));
        String body = truncate("Webhook '" + webhookName + "' failed to deliver '" + event + "': " + errorSummary, 500);
        for (UUID userId : recipients) {
            create(userId, organizationId, null, null, "WEBHOOK_DELIVERY_FAILED", "Webhook delivery failed", body, "/app/audit");
        }
    }

    @Override
    @Transactional
    public void notifyUser(UUID userId, UUID organizationId, UUID projectId, UUID environmentId, String type,
                           String title, String body, String link) {
        create(userId, organizationId, projectId, environmentId, type, truncate(title, 160), truncate(body, 500), link);
    }

    @Override
    @Transactional
    public NotificationPage list(AuthPrincipal principal, boolean unreadOnly, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        PageRequest pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<Notification> result = unreadOnly
                ? repository.findByUserIdAndReadAtIsNullOrderByCreatedAtDesc(principal.userId(), pageable)
                : repository.findByUserIdOrderByCreatedAtDesc(principal.userId(), pageable);
        long unread = repository.countByUserIdAndReadAtIsNull(principal.userId());
        List<NotificationView> items = result.getContent().stream().map(NotificationView::from).toList();
        return new NotificationPage(items, result.getTotalElements(), result.getNumber(), result.getSize(),
                result.getTotalPages(), unread);
    }

    @Override
    @Transactional
    public long unreadCount(AuthPrincipal principal) {
        return repository.countByUserIdAndReadAtIsNull(principal.userId());
    }

    @Override
    @Transactional
    public void markRead(AuthPrincipal principal, UUID id) {
        Notification notification = repository.findByIdAndUserId(id, principal.userId())
                .orElseThrow(() -> ApiException.notFound("Notification"));
        if (notification.getReadAt() == null) {
            notification.setReadAt(Instant.now());
            repository.save(notification);
        }
    }

    @Override
    @Transactional
    public int markAllRead(AuthPrincipal principal) {
        return repository.markAllRead(principal.userId(), Instant.now());
    }

    private void create(UUID userId, UUID organizationId, UUID projectId, UUID environmentId, String type,
                       String title, String body, String link) {
        if (userId == null) {
            return;
        }
        Notification notification = new Notification();
        notification.setId(UUID.randomUUID());
        notification.setUserId(userId);
        notification.setOrganizationId(organizationId);
        notification.setProjectId(projectId);
        notification.setEnvironmentId(environmentId);
        notification.setType(type);
        notification.setTitle(title);
        notification.setBody(body);
        notification.setLink(link);
        notification.setCreatedAt(Instant.now());
        repository.save(notification);
        realtimeNotifier.notificationCreated(userId);
    }

    private static String displayActor(Actor actor) {
        if (actor == null) {
            return "Someone";
        }
        if (actor.name() != null && !actor.name().isBlank()) {
            return actor.name();
        }
        return actor.email() != null ? actor.email() : "An API token";
    }

    private static String lowerFirst(String value) {
        if (value == null || value.isEmpty()) {
            return "updated the environment";
        }
        return Character.toLowerCase(value.charAt(0)) + value.substring(1);
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max - 1) + "…";
    }
}
