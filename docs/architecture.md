# Nexora Architecture

> **Create once. Manage centrally. Synchronize everywhere.**

Nexora is a centralized environment configuration and secrets management platform for engineering teams. It is a modular monolith backed by PostgreSQL, a Next.js dashboard, and a cross-platform Go CLI.

## 1. System context

```mermaid
flowchart LR
    Dev[Developer] -->|Browser / HTTPS| Web[Next.js Dashboard]
    Dev -->|nexora CLI / HTTPS| API[Spring Boot Modular Monolith]
    CI[CI/CD runner] -->|nexora CLI or REST / HTTPS| API
    Web -->|/api/v1 proxy / HTTPS| API
    API -->|JDBC / TLS| DB[(PostgreSQL 17)]
    API -->|DEK wrap / unwrap| KMS[KEK provider<br/>local env/file, Vault Transit, or UI-saved Vault]
    CLI -->|local parsing, hashing, diff, atomic writes| Files[.env / .nexora.json]
```

### Runtime dependency boundary

| Component | Required? | Responsibility |
|---|---|---|
| Nexora backend (Spring Boot, Java 25) | Yes | Auth, RBAC, API, envelope encryption, versioning, sync, audit, notifications, webhooks |
| Nexora dashboard (Next.js 15, TypeScript) | Yes in the default self-hosted stack | UI; also serves a same-origin `/api/v1` proxy |
| Nexora CLI (Go) | Optional | Local developer/CI synchronization, `nexora run` |
| PostgreSQL 17 | Yes | The only required stateful service |
| KEK source | Yes | Local env/mounted keyring (`NEXORA_KEY_PROVIDER=local`) or Vault/OpenBao Transit (`vault`); never stored in PostgreSQL or source control |
| HashiCorp Vault / OpenBao | No | Optional KEK provider when `NEXORA_KEY_PROVIDER=vault` (Transit encrypt/decrypt) |
| Redis, Keycloak, Kafka, SMTP, Prometheus | No | Optional adapters/operations; none are required to run Nexora |

### Core decisions

1. **Modular monolith, not microservices.** One deployable backend with strict package boundaries and a single PostgreSQL database. This keeps transactions (version bump + snapshot + audit + notification + webhook outbox row) atomic.
2. **Opaque server-side sessions.** Browser sessions and API tokens are random 256-bit values; only SHA-256 hashes are stored. Revocation is immediate.
3. **Envelope encryption with pluggable KEK custody.** Each organization has data-encryption keys (DEKs). Depending on `NEXORA_KEY_PROVIDER`, a local keyring (`NEXORA_MASTER_KEY(S)` / `*_FILE`), a HashiCorp Vault / OpenBao Transit key (configured by env or saved from the Security UI), wraps DEKs and MFA secrets; with Vault, raw KEK material never enters the backend. Ciphertext is AES-256-GCM with a fresh 96-bit nonce and tenant/field-bound AAD.
4. **Optimistic, version-based sync.** Every environment has a monotonically increasing `version` and an `ETag`. CLI pushes send only changed values, after a hash-only planning round trip, and are rejected on a stale base version.
5. **Local-first CLI.** `.env` parsing, hashing, diffing, safe file writes, `.env.example` generation, and conflict presentation run locally.
6. **Server is the security boundary.** The UI only reflects capabilities returned by the backend; every endpoint re-checks authorization.

## 2. Repository layout

```
.
├── backend/                  Spring Boot 4.2 modular monolith (Java 25, Gradle)
│   ├── build.gradle          Gradle build (Spring Boot 4.2, Java 25 toolchain)
│   ├── settings.gradle
│   ├── gradlew, gradle/      Gradle 9.9 wrapper (build without a local Gradle install)
│   └── src/main/java/com/nexora/
│       ├── auth/             registration, login, sessions, MFA, CLI login, password reset
│       ├── organization/     organizations, members, invitations, org security
│       ├── projects/         projects, project members, access overview
│       ├── environments/     environments, access policies, compare, copy
│       ├── variables/        variable CRUD, reveal, rotate, import/export
│       ├── secrets/          KEK providers (local/Vault Transit), DEK lifecycle, envelope crypto, rotation
│       ├── synchronization/  sync status/pull/plan/apply, CLI discovery
│       ├── versioning/       environment versions, snapshots, rollback
│       ├── audit/            audit log query + writer
│       ├── notifications/    in-app notifications
│       ├── integrations/     webhooks (signed delivery) + dead-letter visibility
│       └── common/           web/security plumbing, errors, config, observability
├── frontend/                 Next.js App Router + TypeScript + Tailwind + shadcn-style UI
├── cli/                      Go + Cobra CLI
├── deploy/k8s/               Kubernetes manifests
├── docs/                     architecture, security, API, CLI, operations, ADRs
├── scripts/                  local helpers
└── docker-compose.yml
```

### Backend module boundaries (feature-first MVC)

Each feature package owns its MVC layers and follows the same layout. Controllers depend only on service interfaces; concrete implementations live in `service/impl/` and are annotated with `@Service`.

```
com.nexora.<feature>/
├── controller/       Spring MVC @RestController endpoints and HTTP status/header handling
├── dto/              request/response records and Bean Validation constraints
├── entity/           JPA entities mapped to PostgreSQL tables
├── model/            domain enums and value objects
├── repository/       Spring Data JPA repositories and aggregate projections
├── service/          service interfaces — the public contract of the feature
│   └── impl/         @Service implementations (*ServiceImpl) owning transactions and business logic
├── config/           feature-scoped Spring configuration (async, scheduling, keyring)
├── support/          stateless parsing/validation/classification helpers
├── event/            application events published after commit
└── exception/        feature-specific exceptions
```

Cross-module calls go through service interfaces (for example `EnvelopeCryptoService`, `KeyManagementService`, `AuditService`, `AccessService`, `VersioningService`). Controllers never touch repositories or `*ServiceImpl` classes directly; `common` contains web/security plumbing and shared value types only.

```mermaid
flowchart TB
    subgraph Web[HTTP layer]
      C[Controllers] --> SEC[Security filter chain / rate limit / CSRF]
    end
    SEC --> A[AccessService]
    C --> S[Domain services]
    S --> A
    S --> E[EnvelopeCryptoService / KeyManagementService]
    S --> V[VersioningService]
    S --> AU[AuditService]
    S --> N[NotificationService]
    S --> W[WebhookService]
    S --> R[Spring Data JPA repositories]
    W --> R
    E --> R
    R --> P[(PostgreSQL)]
```

### Request lifecycle

1. `RequestIdFilter` assigns a request id and puts it in MDC/response headers.
2. `RateLimitFilter` applies bounded in-memory token buckets (stricter for auth and sync mutation endpoints).
3. `TokenAuthenticationFilter` resolves either:
   - `nexora_session` HttpOnly cookie → SHA-256 lookup in `sessions`, or
   - `Authorization: Bearer nexora_…` → SHA-256 lookup in `api_tokens`.
4. `CsrfFilter` requires `X-CSRF-Token == nexora_csrf` cookie for cookie-authenticated state-changing requests. Bearer requests are exempt (not ambiently authenticated).
5. `TokenScopeFilter` only permits bearer principals on `/api/v1/sync/**`, `/api/v1/cli/**`, and `/api/v1/auth/cli/logout`.
6. Controller validates input and delegates to a service interface implemented in `service/impl/`. Services resolve effective access via `AccessService` and throw typed domain exceptions mapped to consistent JSON errors by `GlobalExceptionHandler`.
7. Read endpoints use projections or bounded queries; mutation endpoints wrap related writes in one transaction.

## 3. Authentication, sessions, and authorization

### Authentication

- Passwords: BCrypt (cost 12), 12–128 characters, validated on register/change/reset.
- Browser sessions: opaque 256-bit token in `nexora_session` (`HttpOnly`, `SameSite=Strict`, `Secure` in production), plus readable `nexora_csrf` double-submit cookie. PostgreSQL stores only the session and CSRF token hashes.
- Session listing and per-session revocation; changing a password revokes all other sessions.
- Optional TOTP MFA (RFC 6238, 6 digits, 30 s skew ±1) with one-time recovery codes. Setup requires confirmation with a valid code. MFA secrets are wrapped directly by the active KEK provider with an AAD binding, not an org DEK.
- CLI login exchanges email/password (+ MFA) for a revocable CLI API token stored in the CLI config with `0600` permissions.
- Password reset uses one-time hashed tokens with a 30-minute expiry. In development, the reset URL is returned to the requester so the flow is fully usable without SMTP; production leaves `expose-reset-token` off. An SMTP/mail adapter is an optional future integration.
- OIDC/Keycloak is deliberately **not** required. An `IdentityProvider` seam is documented in ADR 0002 for a future adapter.

### Roles and effective permissions

Organization roles: `OWNER`, `ADMIN`, `DEVELOPER`, `VIEWER`.

Project roles: `ADMIN`, `DEVELOPER`, `VIEWER`.

Environment policies:

- `accessMode`: `OPEN` (all project members can read; project developers/admins can write) or `RESTRICTED` (only project admins and explicit `environment_access` grantees can read/write).
- `revealPolicy`: `DEVELOPERS` (project developers and admins can reveal secrets), `ADMINS` (project admins only), or `EXPLICIT` (project admins plus explicit grantees with `can_reveal_secrets=true`).
- **Create defaults**: when omitted, `PRODUCTION`/`STAGING`/`CUSTOM` default to `RESTRICTED` + `EXPLICIT`, while `DEVELOPMENT`/`TESTING` default to `OPEN` + `DEVELOPERS`. An explicit `accessMode` override chooses `EXPLICIT` for `RESTRICTED` or for non-collaborative types; the dashboard mirrors these presets and applies them dynamically as the environment type changes.
- **Explicit reveal guard**: `canRevealSecrets=true` is only accepted while `revealPolicy=EXPLICIT`. Changing the policy away from `EXPLICIT` clears all per-member reveal flags for that environment in the same transaction (audited as `clearedRevealGrants`).

Effective project role:

1. Org `OWNER`/`ADMIN` → project `ADMIN` for every project in the org.
2. Otherwise the user's `project_members.role` if present.
3. Otherwise no project access. Non-admin org members only see projects they are project members of.

Effective environment access is resolved by `AccessService.resolveEnvironment`:

| Condition | Read | Write | Reveal secret | Manage env/policies |
|---|---|---|---|---|
| Project ADMIN | yes | yes | yes | yes |
| OPEN env, project DEVELOPER | yes | yes | policy DEVELOPERS/EXPLICIT grant | no |
| OPEN env, project VIEWER | yes | no | never | no |
| RESTRICTED env, explicit env grant VIEWER | yes | no | never | no |
| RESTRICTED env, explicit env grant DEVELOPER | yes | yes | policy DEVELOPERS or (EXPLICIT + `canRevealSecrets`) | no |
| RESTRICTED env, no grant (non-admin) | no (404) | no | no | no |

Secret material is write-protected separately from metadata: a member with write but no reveal capability can edit a secret's description/tags/rotation reminder, but cannot change its key, value type, value, classification, rotate it, roll back to a snapshot containing secrets, import over an existing secret key, or copy over an existing secret key. Those operations return `SECRET_REVEAL_FORBIDDEN` and never decrypt or rewrite the ciphertext for metadata-only edits.

API tokens additionally carry scopes (`sync:read`, `sync:write`, `cli`) and optional project/environment bindings. Token authorization always re-evaluates the owner's current organization/project/environment access, so removing a user or revoking project membership also removes token power. Password reset and password change revoke every API token owned by the user.

## 4. Encryption and key management

See [security.md](security.md) for the full trust model.

- **KEK provider**: selected by `NEXORA_KEY_PROVIDER=auto|local|vault`. `auto` (default) can load a Vault connection saved from the Security UI (persisted in the backend data directory, never in PostgreSQL), otherwise uses Vault env vars, then a local env/file keyring, or starts unconfigured for first-run UI setup. `local` loads a 256-bit keyring from `NEXORA_MASTER_KEYS` / `NEXORA_MASTER_KEY` (or `*_FILE`), never persisted by Nexora, supporting multiple key ids and active id for rotation. `vault` uses HashiCorp Vault / OpenBao Transit (`NEXORA_VAULT_*`) or UI-saved settings, keeping raw KEK bytes inside Vault; key ids are `vault:<key-name>`, with an optional legacy local keyring kept only to unwrap rows during migration. All modes use the `KeyProviderManager`/`KeyProvider` seam (`wrap`/`unwrap`/`isCurrentWrap`/metadata refresh); invalid explicit modes fail startup.
- **DEK**: random 256-bit key per organization, stored only wrapped in `data_encryption_keys` (AES-256-GCM under local KEK, or Transit ciphertext under Vault). Active + retired keys are retained until re-encryption completes.
- **Value encryption**: AES-256-GCM, 12-byte random nonce, 128-bit tag. AAD binds `nexora:v1:{orgId}:{purpose}:{logicalKey}` so ciphertext cannot be transplanted across tenants or keys. This layer is identical for both KEK providers.
- **OAuth state cookies**: signed with a separate HMAC-SHA256 key (`NEXORA_STATE_SIGNING_KEY`); required with `vault`, with local active-KEK fallback only for `local`.
- Secret columns are never plaintext. Non-secret variables live in `plain_value`; secret variables live only in `secret_ciphertext` with `plain_value NULL`, enforced by a PostgreSQL check constraint.
- Reveal is a separate, permissioned, audited operation. List/detail APIs return `value: null` for secrets and a mask.
- Version snapshots duplicate ciphertext (never plaintext). Rollback decrypts inside the backend and re-encrypts with the active DEK.
- DEK rotation (`POST /organizations/{id}/security/rotate-dek`) creates a new active DEK and re-encrypts all live secret values, all historical secret snapshots, and webhook signing secrets in one transaction. KEK re-wrap (`POST .../security/rewrap-deks`) moves wrapped DEKs and MFA secrets to the active KEK (and latest Vault Transit key version where versioned) without touching ciphertext; re-wrapping all organizations is also the local → Vault migration path.

## 5. Versioning and synchronization

### Environment version model

- `environments.version` starts at 0 for an empty environment and increments on every applied configuration change.
- Every change writes an `environment_versions` row, a full `environment_version_variables` snapshot, and per-key `variable_versions` change records, all in the same transaction as the variable mutations.
- A single mutation uses `SELECT … FOR UPDATE` on the environment row to serialize concurrent writers and make `baseVersion` checks race-free. The entity is refreshed after acquiring the lock because access checks load it earlier in the transaction; concurrent writers then compute distinct next versions.
- UI-initiated mutations accept optional `baseVersion`; when stale, they return `409 VERSION_CONFLICT` with `serverVersion`/`baseVersion` details. CLI sync always sends `baseVersion`.

### Real-time updates (SSE + PostgreSQL LISTEN/NOTIFY)

- `GET /api/v1/events` returns `text/event-stream` (session-authenticated). `RealtimeEventPublisher` keeps per-user emitters, sends `: ping` every 20 s, expires idle streams after 30 minutes, and removes closed connections.
- Variable/environment/access mutations call `RealtimeNotifier`, which resolves recipients (project members + organization owners/admins; or a single notification user) and emits **after commit** via transaction synchronization.
- Event payloads are `{type, organizationId, projectId, environmentId, version?, action?, actorId?, actorName?, occurredAt}` for `environment.changed`, or `{type:"notification.created", occurredAt}`. No secret values, keys, or tokens are ever included.
- Cross-replica delivery uses PostgreSQL `NOTIFY nexora_realtime` with an envelope `{origin, payload, userIds}`; each replica `LISTEN`s and relays only to its locally connected intended recipients, skipping its own origin. Large recipient sets are chunked under PostgreSQL's 8000-byte payload limit.
- The dashboard `RealtimeListener` invalidates environment/variable/version/notification React Query caches on events, shows a de-duplicated toast when another user updates the active environment, and refetches on reconnect/focus. Events are ephemeral; missed events are recovered by invalidation/refetch rather than a durable event log.
- `ETag: "env-{environmentId}-v{version}"`.

### Sync protocol

```mermaid
sequenceDiagram
    participant CLI
    participant API
    participant DB
    CLI->>API: GET /sync/environments/{id}/status (Bearer)
    API-->>CLI: version, etag, counts (no values)
    CLI->>CLI: parse .env, canonicalize, SHA-256 each value
    CLI->>API: POST /sync/environments/{id}/plan {baseVersion, local:[{key,hash}]}
    API->>API: decrypt current values, compare hashes
    API-->>CLI: added[], modified[], deleted[], conflict?
    CLI->>CLI: prompt before deletions
    CLI->>API: POST /sync/environments/{id}/apply {baseVersion, upserts values, deletes[]}
    API->>DB: lock env, check version, validate, snapshot, bump version
    API-->>CLI: new version, applied summary
```

- `pull` uses `If-None-Match` with the last synced version. `304 Not Modified` transfers no values. A dirty local file is never overwritten unless the user explicitly passes `--force`.
- `plan` uploads only hashes (not values) and never returns server values. `apply` uploads only changed/added values. Deletions require CLI confirmation (`--yes` for non-interactive).
- A stale `baseVersion` returns `409 VERSION_CONFLICT` with `serverVersion`; the CLI never auto-overwrites. The developer resolves by comparing/pulling and re-applying.
- Sync write operations require both write access and reveal capability because planning is a hash-comparison oracle over secret values. CI read-only tokens (`sync:read`) are the recommended deployment credential.
- Successful pulls/apply update `environments.last_synced_at` for dashboard synchronization status.
- Local file writes use a same-directory temporary file, mode `0600`, `fsync`, and atomic rename. `.env.example` contains keys with empty values. `init` protects `.env` via `.gitignore` unless disabled.

## 6. Data relationships

```mermaid
erDiagram
    USERS ||--o{ SESSIONS : has
    USERS ||--o{ ORGANIZATION_MEMBERS : joins
    ORGANIZATIONS ||--o{ ORGANIZATION_MEMBERS : includes
    ORGANIZATIONS ||--o{ ORGANIZATION_INVITATIONS : invites
    ORGANIZATIONS ||--o{ PROJECTS : owns
    ORGANIZATIONS ||--o{ DATA_ENCRYPTION_KEYS : "wrapped DEKs"
    ORGANIZATIONS ||--o{ WEBHOOKS : configures
    ORGANIZATIONS ||--o{ AUDIT_LOGS : records
    PROJECTS ||--o{ PROJECT_MEMBERS : grants
    PROJECTS ||--o{ ENVIRONMENTS : has
    ENVIRONMENTS ||--o{ ENVIRONMENT_VARIABLES : contains
    ENVIRONMENTS ||--o{ ENVIRONMENT_ACCESS : grants
    ENVIRONMENTS ||--o{ ENVIRONMENT_VERSIONS : snapshots
    ENVIRONMENT_VERSIONS ||--o{ ENVIRONMENT_VERSION_VARIABLES : freezes
    ENVIRONMENTS ||--o{ VARIABLE_VERSIONS : records
    USERS ||--o{ API_TOKENS : owns
    USERS ||--o{ NOTIFICATIONS : receives
    WEBHOOKS ||--o{ WEBHOOK_DELIVERIES : attempts
```

All primary keys are UUIDs generated by the application. Migrations are managed by Flyway (`backend/src/main/resources/db/migration`); Hibernate never generates production schema. Full table and index documentation is in [database.md](database.md).

## 7. Observability and operations

- Structured logging (ECS in production profile) with MDC `requestId`; secrets, tokens, passwords, and values are never logged. Sensitive request bodies are not logged.
- Micrometer + optional `/actuator/prometheus`; health endpoints for liveness/readiness.
- Audit log records actor, action, resource, IP, user agent, and sanitized metadata. Secret reveals, exports, sync pulls, rotations, auth events, and membership changes are recorded.
- In-memory caches are limited to safe metadata and unwrapped DEKs (10-minute TTL, zeroed on eviction). No Redis dependency.
- Webhook delivery is asynchronous after commit with an outbox-like `webhook_deliveries` table, HMAC-SHA256 signatures, SSRF host checks, and bounded timeouts.
- Backup, restore, disaster recovery, key rotation, and re-encryption runbooks are in [operations.md](operations.md).

## 8. Performance budgets

Measured results live in [performance.md](performance.md). Engineering budgets for representative datasets (≤ 50 projects/org, ≤ 500 variables/env):

| Operation | Budget |
|---|---|
| Authenticated metadata read (p95, local Docker) | < 150 ms |
| Variable list, 200 rows (p95) | < 200 ms |
| Sync status (p95) | < 100 ms |
| Full pull, 200 variables (p95) | < 300 ms |
| Plan/apply, 20 changes (p95) | < 350 ms |
| CLI incremental pull when unchanged | no value payload (304) |
| CLI plan/apply payload | only hashes for plan; only changed values for apply |

Mechanisms: bounded pagination, batched `IN` aggregates instead of N+1 queries, pessimistic locking only for writers, projection queries for lists/dashboards, indexed foreign keys and sort columns, ETag/304 pull avoidance, and connection pooling via HikariCP.

## 9. What is intentionally not in the first release

- External OIDC/Keycloak SSO, cloud KMS adapters (AWS/GCP/Azure), Redis, Kafka, service mesh, microservices.
- Automatic webhook retry scheduling beyond bounded in-process retries (deliveries remain recorded for inspection and manual test).
- Multi-region active-active deployment or zero-knowledge client-side encryption (the server must decrypt to sync and reveal; see security trust model).
- OAuth "connect GitHub" flows. CI/CD integration is delivered through scoped tokens, `nexora run`, documented pipeline recipes, and signed webhooks.

## 10. Related documents

- [security.md](security.md) — trust model, controls, threat analysis
- [database.md](database.md) — schema and indexes
- [api.md](api.md) — REST endpoints and contracts
- [cli.md](cli.md) — CLI usage and sync semantics
- [deployment.md](deployment.md) — Docker Compose, Kubernetes, production config
- [operations.md](operations.md) — backups, DR, key rotation, incident response
- [performance.md](performance.md) — measured budgets, benchmarks, load test results
- [ci-cd.md](ci-cd.md) — pipeline recipes
- [testing.md](testing.md) — test suites, coverage map, gaps
- [adr/](adr/) — architecture decision records
