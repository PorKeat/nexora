# ADR 0006 — Real-time updates over SSE with PostgreSQL LISTEN/NOTIFY

- Status: Accepted
- Date: 2026-12-17

## Context

Multiple users can work in the same environment. Without live updates, another user's change only appears after manual refresh, window focus, or navigation, and concurrent UI edits could silently overwrite newer data. Nexora's deployment promise is PostgreSQL as the only required stateful dependency, so Redis or a separate message broker is not acceptable for default deployments.

## Decision

- Stream environment and notification refresh signals over server-sent events at `GET /api/v1/events` (session-authenticated; API tokens remain blocked from non-CLI/sync endpoints).
- Emit events only **after transaction commit** through `RealtimeNotifier`. Recipients are project members plus organization owners/admins; notification events target one user.
- Event payloads contain identifiers, version, action, and actor display name only. They never contain secret values, reveal plaintext, tokens, or key material.
- Fan out to SSE emitters in memory and publish cross-replica envelopes over PostgreSQL `LISTEN/NOTIFY` (`nexora_realtime`); listening replicas relay only to locally connected intended recipients. Large recipient sets are chunked within PostgreSQL's 8000-byte NOTIFY payload limit.
- Send a `: ping` heartbeat every 20 seconds and expire streams after 30 minutes; EventSource reconnects automatically. On reconnect, clients invalidate and refetch environment/notification queries to catch up on missed events.
- The React dashboard connects a `RealtimeListener` inside the authenticated shell, invalidates React Query caches on events, shows a toast for another user's environment change on the active environment page, and keeps toast IDs per environment to avoid spam.
- Variable mutation requests accept optional `baseVersion`. UI edit/rotate/delete/import/copy (target env)/rollback pass the version captured when the dialog opened. If the environment moved on, the backend returns `409 VERSION_CONFLICT` with `details:{serverVersion, baseVersion}` and does not write; the UI closes the stale dialog, invalidates affected queries, and lets the user retry against fresh state. CLI/sync `baseVersion` behavior is unchanged.
- Environment row locking refreshes the JPA entity after `SELECT … FOR UPDATE` because access checks load the environment earlier in the same transaction; without the refresh concurrent writers computed the same next version and hit `environment_versions_number_uq` as a generic `CONFLICT`.

## Consequences

- Open environment pages and unread notification badges update near-instantly without polling; multi-replica backends receive cross-instance events through PostgreSQL without Redis/Kafka.
- Events are best-effort: a disconnected client misses transient notifications unless it refetches, and the UI refetches on reconnect/focus. Presence indicators, cursors, and CRDT text merging are not included; environment variables use whole-value versioned snapshots with conflict detection instead.
- Long-lived SSE requires the reverse proxy/ingress to stream without buffering and allow >30s read timeouts; the backend sets `X-Accel-Buffering: no`, and Next.js streams the upstream body.
- Concurrent UI edits to the same environment now fail safely with a clear conflict instead of silently overwriting or hitting a generic database conflict.
