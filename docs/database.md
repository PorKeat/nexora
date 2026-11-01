# Database Design

PostgreSQL 17 is Nexora's only required stateful dependency. The schema is managed exclusively by Flyway migrations in `backend/src/main/resources/db/migration`. Hibernate runs with `ddl-auto: validate` — it never creates or alters production tables.

- All primary keys are application-generated UUIDs.
- Timestamps are `TIMESTAMPTZ` in UTC.
- All foreign keys, uniqueness constraints, check constraints, and indexes are declared in SQL so integrity does not depend on application code alone.
- Secret plaintext never appears in any column. Secrets are stored only as AES-256-GCM ciphertext + nonce + DEK reference; a table check constraint enforces plaintext/ciphertext exclusivity.

## 1. Entity relationship overview

```mermaid
erDiagram
    USERS ||--o{ SESSIONS : "has"
    USERS ||--o{ MFA_RECOVERY_CODES : "has"
    USERS ||--o{ PASSWORD_RESET_TOKENS : "requests"
    USERS ||--o{ ORGANIZATION_MEMBERS : "belongs"
    ORGANIZATIONS ||--o{ ORGANIZATION_MEMBERS : "includes"
    ORGANIZATIONS ||--o{ ORGANIZATION_INVITATIONS : "invites"
    ORGANIZATIONS ||--o{ DATA_ENCRYPTION_KEYS : "wraps"
    ORGANIZATIONS ||--o{ PROJECTS : "owns"
    ORGANIZATIONS ||--o{ WEBHOOKS : "configures"
    PROJECTS ||--o{ PROJECT_MEMBERS : "grants"
    PROJECTS ||--o{ ENVIRONMENTS : "contains"
    ENVIRONMENTS ||--o{ ENVIRONMENT_VARIABLES : "holds"
    ENVIRONMENTS ||--o{ ENVIRONMENT_ACCESS : "grants"
    ENVIRONMENTS ||--o{ ENVIRONMENT_VERSIONS : "snapshots"
    ENVIRONMENT_VERSIONS ||--o{ ENVIRONMENT_VERSION_VARIABLES : "freezes"
    ENVIRONMENTS ||--o{ VARIABLE_VERSIONS : "records"
    DATA_ENCRYPTION_KEYS ||--o{ ENVIRONMENT_VARIABLES : "encrypts"
    DATA_ENCRYPTION_KEYS ||--o{ ENVIRONMENT_VERSION_VARIABLES : "encrypts"
    DATA_ENCRYPTION_KEYS ||--o{ WEBHOOKS : "encrypts"
    USERS ||--o{ API_TOKENS : "owns"
    WEBHOOKS ||--o{ WEBHOOK_DELIVERIES : "attempts"
    USERS ||--o{ NOTIFICATIONS : "receives"
```

`audit_logs` is intentionally not linked by foreign keys: it is an append-only event log that must survive membership or resource deletion. It stores tenant/resource UUIDs, action, actor snapshot (`actor_email`, `actor_name`), sanitized metadata, IP, and user agent.

## 2. Tables

### Identity and access

| Table | Purpose | Key columns / constraints / indexes |
|---|---|---|
| `users` | Local accounts | `email` lowercased + unique index; `password_hash` BCrypt; MFA fields encrypted with KEK; check constraint enforces MFA ciphertext presence iff enabled. |
| `mfa_recovery_codes` | One-time recovery codes | `user_id` FK cascade; `code_hash` SHA-256; `used_at`; index on `user_id`. |
| `sessions` | Opaque browser sessions | `token_hash` unique (SHA-256); `csrf_token_hash`; `expires_at`; `revoked_at`; indexes `(user_id, created_at desc)` and `expires_at`. |
| `password_reset_tokens` | One-time reset links | `token_hash` unique; `expires_at`; `used_at`; index `user_id`. |
| `organizations` | Tenant | `slug` unique; `session_duration_hours` check 1–720. |
| `organization_members` | Org role | unique `(organization_id, user_id)`; role check `OWNER/ADMIN/DEVELOPER/VIEWER`; index `user_id`. |
| `organization_invitations` | Pending invites | `token_hash` unique; partial unique index `(organization_id, email) WHERE accepted_at IS NULL`; expiry/accepted timestamps. |
| `projects` | Project | unique `(organization_id, slug)`; status check `ACTIVE/ARCHIVED`; index `(organization_id, status, updated_at desc)`. |
| `project_members` | Explicit project role | unique `(project_id, user_id)`; role check `ADMIN/DEVELOPER/VIEWER`; index `user_id`. |
| `environments` | Environment | unique `(project_id, slug)`; `version bigint ≥ 0`; `access_mode` OPEN/RESTRICTED; `reveal_policy` DEVELOPERS/ADMINS/EXPLICIT; `last_synced_at`; index `(project_id, position)`. |
| `environment_access` | Explicit restricted-env grant | unique `(environment_id, user_id)`; `access_level` VIEWER/DEVELOPER; `can_reveal_secrets`; index `user_id`. |
| `api_tokens` | CLI/service bearer tokens | `token_hash` unique; `token_prefix` for display; `token_type` CLI/SERVICE; `scopes jsonb`; optional org/project/environment bindings (FK cascade); `expires_at`, `revoked_at`, `last_used_at`; index `(user_id, created_at desc)`. |

### Encryption and configuration

| Table | Purpose | Key columns / constraints / indexes |
|---|---|---|
| `data_encryption_keys` | Wrapped organization DEKs | `organization_id` FK cascade; `kek_key_id` (external key id, **not key material**); `wrapped_key` bytea; `wrap_nonce` bytea; status ACTIVE/RETIRED; unique partial index `(organization_id) WHERE status='ACTIVE'`; index `(organization_id, created_at desc)`. |
| `environment_variables` | Current variables | unique `(environment_id, key)`; check constraint: secret rows have ciphertext+nonce+key id and `plain_value IS NULL`; non-secret rows have `plain_value NOT NULL` and no ciphertext. Indexes `(environment_id, key)` and `key`. |
| `environment_versions` | Immutable version headers | unique `(environment_id, version_number)`; `message`; `summary jsonb`; `variable_count`; `created_by`; `actor_token_id`; index `(environment_id, version_number desc)`. |
| `environment_version_variables` | Full snapshot at a version | `environment_version_id` FK cascade; copies variable metadata + ciphertext/nonce/DEK reference (never decrypts secrets); unique `(environment_version_id, key)`; indexes on `variable_id` and `secret_key_id`. |
| `variable_versions` | Per-variable change log | `environment_id` FK cascade; `environment_version_id` FK cascade; `key`; `operation` CREATED/UPDATED/DELETED; `changed_fields jsonb`; non-secret old/new plaintext only (check constraint forbids plaintext when `*_is_secret`); `secret_rotated`; actor; index `(environment_id, key, created_at desc)` and `environment_version_id`. |

### Collaboration and integrations

| Table | Purpose | Key columns / constraints / indexes |
|---|---|---|
| `audit_logs` | Append-only audit trail | `organization_id`, `project_id`, `environment_id`; actor snapshot + token id; `action`; resource type/id; sanitized `metadata jsonb`; IP/UA; indexes `(organization_id, created_at desc)`, `(project_id, created_at desc)`, `(environment_id, created_at desc)`, `(organization_id, action, created_at desc)`. |
| `notifications` | In-app notifications | `user_id` FK cascade; org/project/environment refs; type/title/body/link; `read_at`; indexes `(user_id, created_at desc)` and partial unread index. |
| `webhooks` | Organization webhook endpoints | `events jsonb`; signing secret only as ciphertext+nonce+DEK ref; `enabled`; delivery status metadata. |
| `webhook_deliveries` | Delivery audit/outbox | `payload jsonb` (never values); status PENDING/SUCCESS/FAILED; response status; error summary; attempts; timestamps; index `(webhook_id, created_at desc)`. |

## 3. Why snapshots duplicate ciphertext

Version rollback must reproduce any past configuration. For non-secret configuration the snapshot copies `plain_value`; for secrets it copies `(secret_ciphertext, secret_nonce, secret_key_id)` without decrypting. Because the same ciphertext bytes with the same nonce/key represent the same unchanged plaintext under AES-GCM, copying is safe and avoids expanding plaintext exposure. On rollback, the backend decrypts snapshot secrets in memory and re-encrypts them with a fresh nonce under the active DEK. During DEK rotation every snapshot ciphertext is also re-encrypted.

## 4. Concurrency and consistency

- **Configuration writers** lock the environment row with `SELECT … FROM environments WHERE id = ? FOR UPDATE` before validating `baseVersion`, mutating variables, bumping `version`, and writing snapshot/audit/notification/outbox rows in the same transaction. Concurrent CLI pushes therefore serialize; the stale writer receives `409 VERSION_CONFLICT`.
- **First secret/DEK creation and rotation** lock the organization row (`FOR UPDATE`) to serialize DEK provisioning/rotation across requests.
- **Sync pulls** run with `REPEATABLE_READ` so the version, ETag, and variable rows come from one snapshot. `last_synced_at` and the pull audit row are written in an independent `REQUIRES_NEW` transaction after the read model is built, avoiding serialization conflicts with concurrent config writers.
- **Audit failures** such as failed logins use `REQUIRES_NEW` so they persist even though the request throws and rolls back its main transaction.

## 5. Query patterns and N+1 avoidance

- Project list: one paged project query + batched `GROUP BY project_id` aggregates for environments, variables/secrets, and member counts — constant query count regardless of page size.
- Dashboard: accessible projects (1–2 queries), all environments in one `IN ()` query, all grants in one query, one variable aggregate, one 14-day grouped audit aggregate, plus bounded recent-activity queries.
- Variable list: one paged query with server-side filters/sort, plus one batch user lookup for `updatedBy` names.
- Version list/detail: one paged version query + one batched user lookup; variable change records fetched by version id.

Representative query plans (measured; see `performance.md`):

| Query | Plan | Execution |
|---|---|---|
| Variables for one environment ordered by key, limit 200 (201 rows in environment) | Index Scan `environment_variables_env_idx` | ~0.3 ms |
| Audit events for org ordered by `created_at desc`, limit 30 | Index Scan `audit_logs_org_idx` | ~0.3 ms |

## 6. Migration policy

1. Every schema change is a new versioned migration (`V2__…sql`, etc.). Never edit an applied migration in a shared environment.
2. Migrations are forward-only and validated by Flyway on startup (`spring.flyway.validate-on-migrate=true` default).
3. Additive, online-safe patterns are preferred (new nullable columns, backfill batches, then constraints). For larger deployments run Flyway as a pre-deploy Job rather than letting multiple replicas race the migration lock.
4. Hibernate `validate` catches entity/schema drift during startup and tests.
5. Rollback of application code must remain compatible with the previous schema version; destructive column drops require a subsequent release after data migration.
