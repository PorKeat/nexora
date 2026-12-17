package com.nexora.realtime;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * SSE fan-out keyed by authenticated user id. New events are sent only after the
 * originating transaction commits (see {@link RealtimeNotifier}). Payloads carry
 * identifiers and action metadata only — no secret material.
 *
 * <p>Across multiple backend replicas, events are also published over PostgreSQL
 * {@code LISTEN/NOTIFY} (no Redis dependency); each instance relays notifications
 * from other instances to its local SSE clients.
 */
@Slf4j
@Component
public class RealtimeEventPublisher implements SmartLifecycle {

    private static final long EMITTER_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(30);
    private static final long HEARTBEAT_SECONDS = 20;
    private static final String PG_CHANNEL = "nexora_realtime";

    private final ObjectMapper objectMapper;
    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;
    private final UUID instanceId = UUID.randomUUID();
    private final Map<UUID, Set<Client>> clientsByUser = new ConcurrentHashMap<>();
    private final ScheduledExecutorService heartbeatExecutor;
    private volatile boolean listenerRunning;
    private volatile boolean running;
    private volatile Connection listenerConnection;
    private Thread listenerThread;

    public RealtimeEventPublisher(ObjectMapper objectMapper, DataSource dataSource, JdbcTemplate jdbcTemplate) {
        this.objectMapper = objectMapper;
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
        this.heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "nexora-realtime-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        heartbeatExecutor.scheduleAtFixedRate(this::sendHeartbeats, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
    }

    public SseEmitter subscribe(UUID userId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        Client client = new Client(userId, emitter);
        clientsByUser.computeIfAbsent(userId, ignored -> ConcurrentHashMap.newKeySet()).add(client);
        Runnable remove = () -> remove(client);
        emitter.onCompletion(remove);
        emitter.onTimeout(() -> {
            remove.run();
            emitter.complete();
        });
        emitter.onError(error -> remove.run());
        synchronized (client) {
            try {
                emitter.send(SseEmitter.event().comment("connected"));
            } catch (IOException | RuntimeException e) {
                remove.run();
                try {
                    emitter.completeWithError(e);
                } catch (RuntimeException ignored) {
                }
            }
        }
        return emitter;
    }

    public void broadcast(Collection<UUID> userIds, RealtimeEvent event) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        final String json;
        try {
            json = objectMapper.writeValueAsString(event);
        } catch (RuntimeException e) {
            log.warn("Unable to serialize realtime event {}", event.type());
            return;
        }
        Set<UUID> recipients = new LinkedHashSet<>(userIds);
        localBroadcast(json, recipients);
        publishToOtherReplicas(json, recipients);
    }

    private void localBroadcast(String json, Collection<UUID> userIds) {
        for (UUID userId : new HashSet<>(userIds)) {
            Set<Client> clients = clientsByUser.get(userId);
            if (clients == null) {
                continue;
            }
            for (Client client : clients) {
                sendEvent(client, json);
            }
        }
    }

    private void publishToOtherReplicas(String eventJson, Collection<UUID> recipients) {
        try {
            List<UUID> recipientsList = new ArrayList<>(recipients);
            // PostgreSQL NOTIFY payloads are limited to 8000 bytes; chunk large recipient sets.
            int batchSize = 100;
            for (int start = 0; start < recipientsList.size(); start += batchSize) {
                List<String> batch = recipientsList.subList(start, Math.min(start + batchSize, recipientsList.size()))
                        .stream().map(UUID::toString).toList();
                String envelope = objectMapper.writeValueAsString(
                        new PubSubEnvelope(instanceId.toString(), eventJson, batch));
                jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
                    try (PreparedStatement statement = connection.prepareStatement("select pg_notify(?, ?)")) {
                        statement.setString(1, PG_CHANNEL);
                        statement.setString(2, envelope);
                        statement.execute();
                    }
                    return null;
                });
            }
        } catch (RuntimeException e) {
            log.warn("Unable to publish realtime event to PostgreSQL notify channel");
        }
    }

    @Override
    public void start() {
        if (running) {
            return;
        }
        running = true;
        listenerRunning = true;
        listenerThread = new Thread(this::listenForReplicaEvents, "nexora-realtime-pg-listener");
        listenerThread.setDaemon(true);
        listenerThread.start();
    }

    @Override
    public void stop() {
        running = false;
        listenerRunning = false;
        Connection connection = listenerConnection;
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException ignored) {
            }
        }
        if (listenerThread != null) {
            listenerThread.interrupt();
        }
        heartbeatExecutor.shutdownNow();
        clientsByUser.values().forEach(clients -> clients.forEach(client -> {
            try {
                client.emitter.complete();
            } catch (RuntimeException ignored) {
            }
        }));
        clientsByUser.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        // Start after the data source/Flyway beans are ready; stop before they close.
        return Integer.MAX_VALUE;
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    private void listenForReplicaEvents() {
        while (listenerRunning) {
            try (Connection connection = dataSource.getConnection()) {
                listenerConnection = connection;
                PGConnection pgConnection = connection.unwrap(PGConnection.class);
                try (Statement statement = connection.createStatement()) {
                    statement.execute("LISTEN " + PG_CHANNEL);
                }
                long lastKeepalive = System.currentTimeMillis();
                while (listenerRunning) {
                    PGNotification[] notifications = pgConnection.getNotifications(1000);
                    if (notifications != null) {
                        for (PGNotification notification : notifications) {
                            handleReplicaNotification(notification.getParameter());
                        }
                    }
                    long now = System.currentTimeMillis();
                    if (now - lastKeepalive >= 30_000) {
                        try (Statement keepalive = connection.createStatement()) {
                            keepalive.execute("select 1");
                        }
                        lastKeepalive = now;
                    }
                }
            } catch (SQLException | RuntimeException e) {
                if (!listenerRunning) {
                    return;
                }
                log.warn("Realtime PostgreSQL listener disconnected; retrying");
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            } finally {
                listenerConnection = null;
            }
        }
    }

    private void handleReplicaNotification(String parameter) {
        if (parameter == null || parameter.isBlank()) {
            return;
        }
        try {
            PubSubEnvelope envelope = objectMapper.readValue(parameter, PubSubEnvelope.class);
            if (instanceId.toString().equals(envelope.origin())) {
                return;
            }
            List<UUID> recipients = new ArrayList<>(envelope.userIds() == null ? List.of() : envelope.userIds().stream()
                    .map(UUID::fromString).toList());
            localBroadcast(envelope.payload(), recipients);
        } catch (RuntimeException e) {
            log.debug("Ignoring malformed realtime replica notification");
        }
    }

    private void sendEvent(Client client, String json) {
        synchronized (client) {
            try {
                client.emitter.send(SseEmitter.event().data(json));
            } catch (IOException | RuntimeException e) {
                remove(client);
                try {
                    client.emitter.completeWithError(e);
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private void sendHeartbeats() {
        for (Map.Entry<UUID, Set<Client>> entry : clientsByUser.entrySet()) {
            for (Client client : entry.getValue()) {
                synchronized (client) {
                    try {
                        client.emitter.send(SseEmitter.event().comment("ping"));
                    } catch (IOException | RuntimeException e) {
                        remove(client);
                    }
                }
            }
        }
    }

    private void remove(Client client) {
        Set<Client> clients = clientsByUser.get(client.userId);
        if (clients != null) {
            clients.remove(client);
            if (clients.isEmpty()) {
                clientsByUser.remove(client.userId, clients);
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        if (running || listenerRunning) {
            stop();
        }
    }

    public record PubSubEnvelope(String origin, String payload, List<String> userIds) {
    }

    private static final class Client {
        private final UUID userId;
        private final SseEmitter emitter;

        private Client(UUID userId, SseEmitter emitter) {
            this.userId = userId;
            this.emitter = emitter;
        }
    }
}
