package com.nexora.notifications.service;

import com.nexora.auth.security.AuthPrincipal;
import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.environments.entity.Environment;
import com.nexora.notifications.dto.NotificationPage;
import com.nexora.projects.entity.Project;

import java.util.UUID;

public interface NotificationService {

    public void notifyEnvironmentUpdated(Project project, Environment environment, Actor actor, long version,
                                         String message);

    public void notifySecretRevealed(Project project, Environment environment, Actor actor, String key);

    public void notifySecretsExported(Project project, Environment environment, Actor actor, int secretCount);

    public void notifyWebhookFailure(UUID organizationId, String webhookName, String event, String errorSummary);

    public void notifyUser(UUID userId, UUID organizationId, UUID projectId, UUID environmentId, String type,
                           String title, String body, String link);

    public NotificationPage list(AuthPrincipal principal, boolean unreadOnly, int page, int size);

    public long unreadCount(AuthPrincipal principal);

    public void markRead(AuthPrincipal principal, UUID id);

    public int markAllRead(AuthPrincipal principal);
}
