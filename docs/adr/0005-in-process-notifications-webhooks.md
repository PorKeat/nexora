# ADR 0005 — In-process notifications, webhook outbox, and post-commit delivery

- Status: Accepted
- Date: 2026-12-16

## Context

Teams need to know when configuration changes, secrets are revealed/exported, or a webhook endpoint is failing. Notifications and webhook deliveries must never contain secret values or be lost because of a rolled-back configuration transaction. The initial deployment must not require Kafka, RabbitMQ, Redis, or an external worker service.

## Decision

- **In-app notifications** are rows in `notifications`, created inside the same database transaction as the triggering change. Recipient sets are bounded and computed from existing membership tables:
  - configuration changes → explicit project members except the actor;
  - secret reveals/exports → project admins + organization owners/admins except the actor;
  - webhook delivery failures → organization owners/admins;
  - role/project-access changes → the affected user.
- **Webhooks** use a transactional outbox-style flow:
  1. `WebhookService.enqueueEvent` inserts one `webhook_deliveries` row per matching enabled webhook in the caller's transaction, with the JSON payload (never secret values).
  2. It publishes a Spring `WebhookEnqueuedEvent`.
  3. `WebhookDispatchListener` is a `@TransactionalEventListener(phase = AFTER_COMMIT)`; only after the surrounding transaction commits does it hand delivery ids to `@Async("webhookExecutor")` `WebhookDeliveryWorker`.
  4. The worker signs the raw payload with the webhook's decrypted signing secret (HMAC-SHA256), POSTs it with a bounded HTTP client (redirects disabled, timeout, SSRF validation), retries up to 3 times with short backoff, and records the outcome in a new transaction. Failures notify org admins.
- Signing secrets are generated once (`whsec_…`), shown once, stored encrypted with the organization DEK, and re-encrypted during DEK rotation.
- URL validation requires HTTPS unless `nexora.webhooks.allow-http=true` (development only) and rejects loopback/private/link-local/multicast targets unless `allow-private-targets=true` (development only). Targets are re-validated before each delivery attempt.
- Notifications and webhook payloads carry only names, keys, counts, roles, versions, timestamps, and actor ids/names — never values, ciphertext, tokens, or keys.

## Consequences

- Configuration commits stay fast and atomic; a webhook endpoint being slow/down cannot roll back or block the user's change.
- Delivery is at-least-once in intent (a row is durable before commit); in the initial single-process design a crash between commit and async execution leaves the row `PENDING` and visible in delivery history for operators. A dedicated outbox poller/worker can be added later without changing the schema or API.
- Delivery workers and async retries are in-process and per-replica; there is no distributed queue dependency.
- Failed deliveries are observable in the UI/API and notify organization admins, closing the feedback loop without requiring an external monitoring stack.
