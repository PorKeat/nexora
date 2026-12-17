package com.nexora.realtime;

import com.nexora.common.web.RequestMeta.Actor;
import com.nexora.organization.model.OrgRole;
import com.nexora.organization.repository.OrganizationMemberRepository;
import com.nexora.projects.repository.ProjectMemberRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves event recipients and emits real-time refresh signals after transaction commit.
 */
@Component
public class RealtimeNotifier {

    private final RealtimeEventPublisher publisher;
    private final ProjectMemberRepository projectMemberRepository;
    private final OrganizationMemberRepository organizationMemberRepository;
    private final Clock clock;

    public RealtimeNotifier(RealtimeEventPublisher publisher,
                            ProjectMemberRepository projectMemberRepository,
                            OrganizationMemberRepository organizationMemberRepository,
                            Clock clock) {
        this.publisher = publisher;
        this.projectMemberRepository = projectMemberRepository;
        this.organizationMemberRepository = organizationMemberRepository;
        this.clock = clock;
    }

    public void environmentChanged(UUID organizationId, UUID projectId, UUID environmentId, Long version,
                                   String action, Actor actor) {
        if (organizationId == null || projectId == null || environmentId == null) {
            return;
        }
        Set<UUID> recipients = new LinkedHashSet<>(projectMemberRepository.findUserIdsByProjectId(projectId));
        recipients.addAll(organizationMemberRepository.findUserIdsByOrganizationIdAndRoleIn(
                organizationId, List.of(OrgRole.OWNER, OrgRole.ADMIN)));
        if (recipients.isEmpty()) {
            return;
        }
        RealtimeEvent event = RealtimeEvent.environmentChanged(organizationId, projectId, environmentId, version,
                action, actor == null ? null : actor.userId(), displayActor(actor), Instant.now(clock));
        runAfterCommit(() -> publisher.broadcast(recipients, event));
    }

    public void notificationCreated(UUID userId) {
        if (userId == null) {
            return;
        }
        RealtimeEvent event = RealtimeEvent.notificationCreated(Instant.now(clock));
        runAfterCommit(() -> publisher.broadcast(List.of(userId), event));
    }

    private static void runAfterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private static String displayActor(Actor actor) {
        if (actor == null) {
            return "Someone";
        }
        if (actor.name() != null && !actor.name().isBlank()) {
            return actor.name();
        }
        if (actor.email() != null && !actor.email().isBlank()) {
            return actor.email();
        }
        return "Someone";
    }
}
