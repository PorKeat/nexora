# Nexora REST API

Base path: `/api/v1`. JSON in and JSON out unless noted. Dates are ISO-8601 UTC timestamps. UUIDs identify every resource.

The dashboard talks to the backend through its own same-origin proxy at `/api/v1/*` (Next.js route handler `app/api/v1/[...path]/route.ts`). The CLI talks to the backend directly over HTTPS. No secret values, tokens, or key material appear in URLs or structured logs.

## Authentication

| Caller | Mechanism | Notes |
|---|---|---|
| Dashboard | `nexora_session` cookie (HttpOnly, SameSite=Strict, Secure in production) + `nexora_csrf` cookie | Mutating requests must send `X-CSRF-Token` equal to the CSRF cookie. Only hashes are stored server-side. |
| CLI / API token | `Authorization: Bearer nexora_…` | Tokens may only call `/api/v1/sync/**`, `/api/v1/cli/**`, and `POST /api/v1/auth/cli/logout`. |
| Public | None | `POST /auth/register`, `/auth/login`, `/auth/cli/login`, `/auth/forgot-password`, `/auth/reset-password`, `GET /invitations/{token}`, `GET /actuator/health/**`. |

API tokens are checked against the owner's current permissions on every request. Bindings (`organizationId`, `projectId`, `environmentId`) can only narrow access; removing a user from a project or organization immediately disables their tokens for those resources. Scopes: `sync:read`, `sync:write`, plus `cli` on CLI-login tokens.

### Error envelope

All errors share one shape and never include stack traces or raw database errors:

```json
{
  "error": {
    "code": "VERSION_CONFLICT",
    "message": "Environment changed on the server since your last sync",
    "details": { "serverVersion": 14, "baseVersion": 12, "etag": "env-…-v14" },
    "requestId": "9b0e…"
  }
}
```

Common codes: `UNAUTHENTICATED` (401), `INVALID_CREDENTIALS`, `MFA_REQUIRED`, `INVALID_MFA_CODE`, `FORBIDDEN`, `ORG_ROLE_REQUIRED`, `PROJECT_ADMIN_REQUIRED`, `ENVIRONMENT_WRITE_FORBIDDEN`, `SECRET_REVEAL_FORBIDDEN`, `NOT_FOUND` (cross-tenant resources also return 404), `VALIDATION_FAILED` (422 with `details.fields`), `INVALID_VARIABLE_KEY`, `INVALID_VALUE_FORMAT`, `VARIABLE_EXISTS`, `VARIABLE_LIMIT_REACHED`, `DUPLICATE_VARIABLE`, `ENV_PARSE_ERROR`, `INVALID_IMPORT`, `INVALID_INVITATION`, `INVITATION_EXPIRED` (410), `INVITATION_ACCEPTED` (410), `ALREADY_MEMBER`, `INVITATION_PENDING`, `LAST_OWNER`, `VERSION_CONFLICT` (409), `TOKEN_SCOPE_REQUIRED`, `TOKEN_BINDING_MISMATCH`, `TOKEN_NOT_ALLOWED`, `RATE_LIMITED` (429 + `Retry-After`), `CRYPTO_UNAVAILABLE` (500 generic).

Every response carries `X-Request-Id`. API responses use `Cache-Control: no-store`; login/register/logout/revoke responses also set cookie attributes server-side. Rate limit headers: `Retry-After` on 429.

---

## 1. Authentication (`/api/v1/auth`)

| Method | Path | Auth | Description |
|---|---|---|---|
| POST | `/register` | public | `{email, name, password, organizationName?, inviteToken?}` → 201 `MeView`, sets session cookies. Either `organizationName` or `inviteToken`. Password 12–128 chars with ≥3 of upper/lower/digit/symbol. |
| POST | `/login` | public | `{email, password, code?}` → 200 `MeView`, sets cookies. If MFA is enabled and `code` is omitted → 401 `MFA_REQUIRED`; send a 6-digit TOTP or a one-time recovery code. |
| POST | `/cli/login` | public | `{email, password, code?, tokenName?}` → 200 `{token, tokenPrefix, expiresAt, user, organizations}`. Creates a revocable, 30-day CLI token (`cli`, `sync:read`, `sync:write`). Token shown once. |
| POST | `/logout` | session + CSRF | Revokes current session, clears cookies → 204. |
| POST | `/cli/logout` | bearer | Revokes the presented token → 204. Allowed path for tokens. |
| GET | `/me` | session | `{user:{id,email,name,mfaEnabled,createdAt,lastLoginAt?}, organizations:[{id,name,slug,role}]}`. |
| GET | `/sessions` | session | `{items:[{id,ipAddress,userAgent,createdAt,lastUsedAt,expiresAt,current}]}` active sessions only. |
| DELETE | `/sessions/{id}` | session + CSRF | Revokes one owned session → 204. Revoking current session clears cookies. |
| POST | `/sessions/revoke-others` | session + CSRF | `{revoked}`. |
| PATCH | `/profile` | session + CSRF | `{name}` → `UserView`. |
| POST | `/password` | session + CSRF | `{currentPassword, newPassword}` → 204. Revokes other sessions, pending resets, and all API tokens owned by the user. |
| POST | `/forgot-password` | public | `{email}` → 202 `{message, devResetUrl?}`. `devResetUrl` only when `NEXORA_EXPOSE_RESET_TOKEN=true` (development). Always returns the same message. |
| POST | `/reset-password` | public | `{token, newPassword}` → 204. Single-use token (row-locked), 30 min. Revokes all sessions and all API tokens (CLI + service). |
| POST | `/mfa/setup` | session + CSRF | → `{secret, otpauthUri}`. Stores a pending secret wrapped by the active master-key provider (local KEK or Vault Transit); expires in 10 minutes. |
| POST | `/mfa/confirm` | session + CSRF | `{code}` → `{recoveryCodes:[10]}` shown once. |
| POST | `/mfa/disable` | session + CSRF | `{password, code}` → 204. `code` may be TOTP or unused recovery code. |
| GET | `/oauth2/providers` | public | `{localEnabled, google, github}` — which sign-in methods are configured. |
| GET | `/oauth2/{provider}` | public | `provider` = `google` or `github`; optional `?next=/app/...` or `/invite/...`. Sets a signed, HttpOnly `nexora_oauth_state` cookie (10 min, SameSite=Lax) → 302 to the provider's authorization endpoint. Google uses PKCE (S256). |
| GET | `/oauth2/callback/{provider}` | public | Provider redirect URI (`${NEXORA_APP_URL}/api/v1/auth/oauth2/callback/{provider}`). Validates state, exchanges code, requires a **verified** Google email or verified GitHub email, links/creates the user, sets session + CSRF cookies → 302 to `next` (default `/app`). Accounts with local MFA enabled are not signed in through OAuth — they redirect with `oauthError=mfa_required` and must use password + authenticator. Other errors redirect to `/login?oauthError=...` (`access_denied`, `invalid_state`, `provider_unavailable`, `email_unavailable`, `email_not_verified`, `oauth_exchange_failed`, `profile_unavailable`, `oauth_failed`, `oauth_account_error`). |

Local password endpoints (`/register`, `/login`, `/cli/login`, `/password`, `/forgot-password`, `/reset-password`, `/mfa/*`) return 403 `LOCAL_AUTH_DISABLED` when `NEXORA_AUTH_LOCAL_ENABLED=false`; OAuth, `/me`, `/sessions`, `/profile`, and logout remain available. OAuth-created accounts have an unguessable random local password hash, so password login never succeeds for them. Linking an existing local account happens only when the provider returns the same verified email.

`MeView = {user: UserView, organizations: OrgMembershipView[]}`. Session lifetime is the minimum `sessionDurationHours` across the user's organizations (default 168 h), fixed at login.

---

## 2. Organizations, members, invitations, security

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/organizations` | session | `{items:[{id,name,slug,role}]}`. |
| POST | `/organizations` | session + CSRF | `{name}` → 201 `OrganizationDetail`; caller becomes `OWNER`. |
| GET | `/organizations/{orgId}` | member | `OrganizationDetail` with accessible counts and `canManage`. |
| PATCH | `/organizations/{orgId}` | admin | `{name?, sessionDurationHours?}` (1–720) → `OrganizationDetail`. |
| GET | `/organizations/{orgId}/members` | member | `{items:[{userId,name,email,role,mfaEnabled,joinedAt}]}`. |
| PATCH | `/organizations/{orgId}/members/{userId}` | admin | `{role}`. Only an owner can grant/change `OWNER`; last owner cannot be demoted. |
| DELETE | `/organizations/{orgId}/members/{userId}` | admin | Removes project memberships, explicit env grants, bound service tokens. Last owner and owner-target rules enforced. |
| GET | `/organizations/{orgId}/invitations` | admin | Pending invitations (no tokens). |
| POST | `/organizations/{orgId}/invitations` | admin | `{email, role}` → 201 `{id,email,role,expiresAt,createdAt,inviteUrl}`. `inviteUrl` is shown once; only its SHA-256 hash is stored. 7-day expiry. Owner role only grantable by an owner. |
| DELETE | `/organizations/{orgId}/invitations/{id}` | admin | Cancels a pending invitation. |
| GET | `/invitations/{token}` | public | `{organizationName, organizationSlug, email, role, expiresAt}`; 410 if used/expired, 404 if invalid. |
| POST | `/invitations/{token}/accept` | session + CSRF | Logged-in user whose email matches accepts. Idempotent for existing members. → membership. |
| GET | `/organizations/{orgId}/dashboard` | member | Dashboard aggregate for projects/environments the caller can access: counts, 14-day activity series, recent activity, secret-access activity, sync status, name maps. |
| GET | `/organizations/{orgId}/access` | member | Projects the caller administers with every environment, policy, and explicit grant. |
| GET | `/organizations/{orgId}/security` | admin | `{keyProvider, activeMasterKeyId, availableMasterKeyIds, activeDek?, deks[], liveSecrets, snapshotSecrets, webhooks, sessionDurationHours, keyProviderMode, keyProviderSource, vaultEditable, vaultConnection?, keyProviderError?}`. `keyProvider` is `local`, `vault`, or `unconfigured`; `activeMasterKeyId` is null until configured. `vaultConnection` exposes address/key name/mount/namespace/tokenConfigured/caConfigured only — never key bytes, tokens, or secrets. |
| POST | `/organizations/{orgId}/security/rotate-dek` | admin | Transactionally re-encrypts live secrets, snapshot secrets, and webhook signing secrets under a new DEK (wrapped by the active KEK provider) → `{previousDekId,newDekId,activeMasterKeyId,liveSecretsReEncrypted,snapshotSecretsReEncrypted,webhookSecretsReEncrypted}`. |
| POST | `/organizations/{orgId}/security/rewrap-deks` | admin | Refreshes active key metadata (e.g. latest Vault Transit key version) and re-wraps DEKs and member MFA secrets that are not under the active KEK/version; returns `{activeMasterKeyId,deksChecked,deksRewrapped,deksAlreadyUnderActiveKey,mfaSecretsRewrapped}`. |
| PUT | `/organizations/{orgId}/security/key-provider/vault` | org owner | In `auto` mode only (single organization, or the owner who initially connected): `{address,keyName?,transitMount?,namespace?,token?,caCertPem?}`. Validates read + Transit encrypt/decrypt self-test, persists the connection to the backend data directory (0600, never returned), switches provider live, audits `KEY_PROVIDER_CONFIGURED`, and returns the updated `SecurityOverview`. Blank `token`/`caCertPem` keep saved values on update. |

Registration with an invite (`POST /auth/register` with `inviteToken`) verifies the invitation email matches, creates the user, and joins the organization with the invited role in one transaction.

---

## 3. Projects (`/api/v1`)

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/organizations/{orgId}/projects?status=ACTIVE\|ARCHIVED&page=&size=` | member | Accessible projects only. Bounded page size ≤48. Includes counts via batched aggregate queries. |
| POST | `/organizations/{orgId}/projects` | org ≥ DEVELOPER | `{name, slug?, description?}` → 201 `ProjectDetail`. New projects start with no environments. Creator becomes project ADMIN. |
| GET | `/projects/{projectId}` | project member or org admin | `ProjectDetail` with accessible environments and capabilities. |
| PATCH | `/projects/{projectId}` | project admin | `{name?, description?, status?}` (`ACTIVE`/`ARCHIVED`). Archiving makes environments read-only. |
| DELETE | `/projects/{projectId}` | org admin/owner | Permanently deletes the project and its environments, variables, versions. Tokens bound to it cascade-delete. |
| GET | `/projects/{projectId}/members` | project member | Explicit project members + add candidates (for project admins). Org owners/admins are implicit project admins. |
| POST | `/projects/{projectId}/members` | project admin | `{userId, role}` (`ADMIN`/`DEVELOPER`/`VIEWER`). Target must be an org non-admin member. |
| PATCH | `/projects/{projectId}/members/{userId}` | project admin | `{role}`. |
| DELETE | `/projects/{projectId}/members/{userId}` | project admin | Removes membership and explicit env grants. |
| GET | `/projects/{projectId}/activity?limit=` | project member | Latest audit events for the project (≤50). |
| POST | `/projects/{projectId}/environments` | project member | `{name, slug?, type?, description?, accessMode?, revealPolicy?}` → 201 `EnvironmentDetail`. Blocked on archived projects. Defaults when omitted: `PRODUCTION`/`STAGING`/`CUSTOM` → `RESTRICTED` + `EXPLICIT`; `DEVELOPMENT`/`TESTING` → `OPEN` + `DEVELOPERS`. A developer creating a `RESTRICTED` environment receives an explicit `DEVELOPER` grant (no reveal). |
| GET | `/projects/{projectId}/compare?base={envId}&target={envId}` | access to both envs | `CompareView`: summary counts, entries `SAME`/`CHANGED`/`ONLY_BASE`/`ONLY_TARGET`. Secret values are compared in backend memory and returned as `null` with mask flags. |

---

## 4. Environments and policies (`/api/v1/environments`)

`EnvironmentDetail` includes `version`, counts, capabilities (`canWrite`, `canReveal`, `canManage`, `archived`), role info, `explicitGrant?`.

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/environments/{envId}` | env access | `EnvironmentDetail` (404 when restricted and not granted). |
| PATCH | `/environments/{envId}` | project admin | `{name?, description?, type?, accessMode?, revealPolicy?}`. Switching `revealPolicy` away from `EXPLICIT` clears per-member reveal flags on all grants for that environment. |
| DELETE | `/environments/{envId}` | project admin | Deletes the environment and its variables/versions (a project may have zero environments). |
| GET | `/environments/{envId}/access` | project admin | `EnvironmentAccessView` with explicit project members, effective env role/reveal, and explicit grants. |
| PUT | `/environments/{envId}/access/{userId}` | project admin | `{accessLevel: VIEWER\|DEVELOPER, canRevealSecrets}`. Target must be an explicit non-admin project member; project VIEWERs cannot receive developer or reveal access; `canRevealSecrets=true` requires `revealPolicy=EXPLICIT` (422 `REVEAL_POLICY_NOT_EXPLICIT` otherwise); admins always have full access. |
| DELETE | `/environments/{envId}/access/{userId}` | project admin | Remove explicit grant. |
| POST | `/environments/{envId}/copy` | source read, target write (+ reveal in source if source has secrets, and in target if a copied key overwrites a target secret) | `{targetEnvironmentId, mode: merge\|replace, message?, baseVersion?}` → `{version, added, updated, deleted, unchanged, message}`. Same organization required. Source and target may be in different projects. Optional `baseVersion` is the target environment version and rejects stale copies with `409 VERSION_CONFLICT`. |

### Effective access model

- Org `OWNER`/`ADMIN` → project ADMIN on every project.
- Other users need a `project_members` row. `projectRole` = `ADMIN`, `DEVELOPER`, or `VIEWER`.
- `OPEN` env: project members can read; project DEVELOPER/ADMIN can write.
- `RESTRICTED` env: project admins and explicit grantees only. A grant never elevates a project VIEWER; explicit access levels only narrow a project role (`VIEWER`/`DEVELOPER`).
- Reveal: project/org admins always; otherwise `DEVELOPERS` (requires effective env DEVELOPER+), `ADMINS` (no), or `EXPLICIT` (grant with `canRevealSecrets=true`, project role ≥ DEVELOPER). Project VIEWERs can never reveal. Per-member reveal flags are only accepted under `EXPLICIT` and are cleared when switching to another policy.
- Archived project → all env writes blocked, reads remain available.

---

## 5. Variables, import/export, history (`/api/v1/environments/{envId}`)

Variable keys must match `^[A-Za-z_][A-Za-z0-9_]{0,127}$`. Values ≤64 KiB. Max 1,000 variables per environment. `valueType` ∈ `STRING|NUMBER|BOOLEAN|JSON|URL` with server-side format validation. Tags ≤10 (each ≤32 chars), description ≤500 chars. Secret values are never returned in list/create/update/rotate responses (field omitted; `masked: true`).

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/variables?search=&secret=&type=&sort=key\|updatedAt\|createdAt\|valueType&order=asc\|desc&page=&size=` | env read | Paged list (size ≤200). Non-secret `value` included; secret `value` omitted. |
| POST | `/variables` | env write | `{key, value, isSecret?, valueType?, description?, tags?, expiresAt?, message?, baseVersion?}` → 201 `VariableView`. New secret classification defaults to a conservative name heuristic when omitted. Duplicate key → 409 `VARIABLE_EXISTS`. Optional `baseVersion` must match current environment version or returns `409 VERSION_CONFLICT`. |
| PATCH | `/variables/{varId}` | env write; env reveal for sensitive changes to an existing secret | Partial `{key?, value?, valueType?, isSecret?, description?, tags?, expiresAt?, clearExpiry?, message?, baseVersion?}`. Optional `baseVersion` protects against stale edits (`409 VERSION_CONFLICT` + `details:{serverVersion, baseVersion}`). Secret value omitted = unchanged. For an existing secret, changing `key`, `value`, `valueType`, or `isSecret` requires reveal permission (`403 SECRET_REVEAL_FORBIDDEN`); metadata-only edits work without decrypting or rewriting the ciphertext. Renames re-encrypt because AAD binds the key name. Creates a new version only if something changed. Changing a secret's value sets `rotatedAt`. |
| DELETE | `/variables/{varId}?baseVersion=` | env write | Optional `baseVersion` query parameter rejects stale deletes with `409 VERSION_CONFLICT`. Creates a version without the variable. |
| POST | `/variables/{varId}/reveal` | env reveal | → 200 `{id,key,value,revealedAt}`. Audited (`SECRET_REVEALED`), notifies admins, emits `secret.revealed` webhook without the value. Non-secret → 400 `NOT_SECRET`. |
| POST | `/variables/{varId}/rotate` | env write + reveal | `{value, expiresAt?, clearExpiry?, message?, baseVersion?}`. Value must differ from current. Optional `baseVersion` protects against stale rotation. Creates a version flagged `secretRotated` and audit `SECRET_ROTATED`. |
| GET | `/variables/{varId}/history` | env read | Last 50 `variable_versions` entries for the variable, secret values masked, with version numbers. |
| POST | `/variables/import` | env write; env reveal when overwriting an existing secret key | `{format: env\|json\|yaml, content, mode: merge\|replace, secretMode: auto\|all\|none, message?, baseVersion?}` → `{version, added, updated, deleted, unchanged, total, message}`. Max 1 MiB. `.env` parser handles comments, `export`, single/double quotes, escapes (`\n \r \t \\ \" \$ \' \uXXXX`), multiline quoted values, BOM/CRLF. Duplicate keys → 422 `DUPLICATE_VARIABLE` with key list. Replace deletes keys absent from the import. Importing over an existing secret requires reveal permission (`SECRET_REVEAL_FORBIDDEN`); new keys may still be added with write access. Optional `baseVersion` rejects stale imports. |
| GET | `/variables/export?format=env\|json\|yaml&includeSecrets=false` | env read; reveal for `includeSecrets=true` | File download (`Content-Disposition: attachment`). When `includeSecrets=false`, secret keys are exported with empty values. With `true`, decryption is audited (`CONFIG_EXPORTED`, `exportedSecrets`), admins notified, and `secret.revealed` webhook emitted. |

### Version history (`/api/v1/environments/{envId}`)

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/versions?page=&size=` | env read | Paged newest-first `{version, message, summary:{added,updated,deleted,rotated}, variableCount, createdBy, createdAt}`. |
| GET | `/versions/compare?from={old}&to={new}` | env read | Compare two snapshots: `{from, to, summary:{total, same, changed, added, removed}, entries:[{key, status: SAME\|CHANGED\|ADDED\|REMOVED, changed, oldValue?, newValue?, oldMasked, newMasked, oldIsSecret, newIsSecret, oldValueType?, newValueType?}]}`. Secret values are compared server-side and never returned (`null` with mask flags). |
| GET | `/versions/{versionNumber}` | env read | `{version, message, summary, variableCount, createdBy, createdAt, changes:[{key, operation, changedFields, oldValue?, newValue?, oldMasked, newMasked, oldIsSecret, newIsSecret, secretRotated}]}`. Secret values are `null` with mask flags. |
| POST | `/versions/{versionNumber}/rollback` | env write; env reveal if the target snapshot contains secrets | `{message?, baseVersion?}` → `{version, rolledBackTo, added, updated, deleted, unchanged}`. Optional `baseVersion` (current environment version) rejects stale rollbacks with `409 VERSION_CONFLICT`. Restores the complete snapshot as a **new** version; secret values are decrypted server-side, re-encrypted under the active DEK, and never returned. Rolling back to a snapshot containing secrets without reveal access returns `SECRET_REVEAL_FORBIDDEN`. |

Every change increments `environments.version` under a `SELECT … FOR UPDATE` row lock and writes: `environment_versions` row, full `environment_version_variables` snapshot (ciphertext duplicated for secrets), per-key `variable_versions` records, audit event, in-app notifications, and webhook outbox rows — all in one transaction.

---

## 6. Environment Sync API (`/api/v1/sync/environments/{envId}`)

Session or API token. Token scope required: reads → `sync:read`; apply → `sync:write`. Token bindings checked. Sync push requires write **and** reveal capability (see security docs).

| Method | Path | Scope | Description |
|---|---|---|---|
| GET | `/status` | `sync:read` | Metadata only: `{environmentId, environmentName, environmentSlug, projectId, projectName, projectSlug, organizationId, organizationName, version, etag, variableCount, secretCount, updatedAt, lastSyncedAt?}`. `ETag` header = quoted `env-{envId}-v{version}`. |
| GET `` (pull) | `/api/v1/sync/environments/{envId}` | `sync:read` | Supports `If-None-Match`. Matching ETag → **304** with empty body (no values, no audit). Otherwise → 200 `{version, etag, updatedAt, variables:[{key,value,isSecret,valueType,description,expiresAt?}], …}`. If the environment contains secrets, caller needs reveal permission (else 403 `SECRET_REVEAL_FORBIDDEN`). Audited `SYNC_PULL`; updates `lastSyncedAt`. |
| POST | `/plan` | `sync:read` | `{baseVersion, local:[{key, hash}]}` where `hash` = lowercase hex SHA-256 of UTF-8 value. Requires write + reveal. Response `{serverVersion, baseVersion, conflict, upToDate, etag, added[], modified[], deleted[], unchanged, totalRemote}`. `conflict = baseVersion != serverVersion`. Never returns server values. |
| POST | `/apply` | `sync:write` | `{baseVersion, message?, upserts:[{key,value,isSecret?,valueType?}], deletes:[keys]}`. Locks env; if `baseVersion != env.version` → **409** `VERSION_CONFLICT` with `details:{serverVersion, baseVersion, etag}`. Existing keys keep metadata/classification; new keys default to heuristic secret classification. Validates keys/values/types/limits; plan+apply is the only expected usage. → 200 `{version, etag, changed, added, updated, deleted, unchanged, summary}`. Audited `SYNC_PUSH`, creates version + notifications. |

A pull executes in a `REPEATABLE_READ` snapshot so `version` and returned values are consistent. Side effects (`last_synced_at` + audit) run in an independent transaction and do not alter that snapshot.

---

## 7. CLI discovery (`/api/v1/cli`)

| Method | Path | Description |
|---|---|---|
| GET | `/projects` | Accessible `{projects:[{id,name,slug,organizationId,organizationName,role,environments:[{id,name,slug,type,accessMode,revealPolicy,version,variableCount,secretCount,canPull,canWrite,canReveal,canManage}]}]}`. Token bindings filter results. Used by `nexora list` / `nexora projects` / `nexora init` / `nexora env`. |
| GET | `/projects/{projectId}/compare?base={envId}&target={envId}` | Compare two different environments in one accessible project (`sync:read`): same `CompareView` shape as the dashboard compare endpoint. Token org/project/environment bindings are enforced; secrets are compared server-side and never returned (`null` + mask flags). Used by `nexora compare`. |
| GET | `/me` | `{userId,name,email,tokenId,tokenName,tokenType,scopes,tokenExpiresAt,projectId?,environmentId?}`. |

---

## 8. API tokens (`/api/v1/tokens`, session-only)

| Method | Path | Description |
|---|---|---|
| GET | `/tokens` | Caller's tokens (CLI + service) with binding names, scopes, state. No hashes or raw tokens. |
| POST | `/tokens` | `{name, organizationId, scopes:[sync:read|sync:write], projectId?, environmentId?, expiresInDays?}` (1–365, default 90) → 201 `{token, apiToken}`. `apiToken` is shown once. Environment binding requires a project binding; project/environment must belong to the org and be accessible to the caller. |
| DELETE | `/tokens/{tokenId}` | Revokes own token → 204. Immediate effect. |

---

## 9. Audit, notifications, webhooks

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/audit?orgId=&projectId=&environmentId=&action=&actorId=&from=&to=&page=&size=` | org admin/owner | Paged events (size ≤100), newest first. Non-admins use project activity instead. |
| GET | `/notifications?unreadOnly=&page=&size=` | session | Caller's notifications: `{items,total,page,size,totalPages,unreadCount}`. |
| GET | `/notifications/unread-count` | session | `{count}`. |
| POST | `/notifications/{id}/read` | session + CSRF | Marks one owned notification read. |
| POST | `/notifications/read-all` | session + CSRF | `{updated}`. |
| GET | `/webhooks?orgId=` | org admin | `{items:[WebhookView], availableEvents}` (never signing secrets). |
| POST | `/webhooks` | org admin | `{organizationId, name, url, events}` → 201 `{webhook, signingSecret}`. Secret shown once; URL validated (HTTPS; no private/loopback targets unless explicitly enabled for development). |
| PATCH | `/webhooks/{id}` | org admin | `{name?, url?, events?, enabled?}`. |
| DELETE | `/webhooks/{id}` | org admin | Deletes webhook and its delivery records. |
| POST | `/webhooks/{id}/test` | org admin | Enqueues `webhook.test` delivery → 202 `{deliveryId}`. |
| GET | `/webhooks/{id}/deliveries?page=&size=` | org admin | Delivery attempts: status, event, payload (never values), response status, error summary, attempts, timestamps. |

Webhook payload: `{id, event, createdAt, organizationId, data}` where `event` ∈ `environment.updated`, `secret.revealed`, `variables.imported`, `webhook.test`. Headers: `X-Nexora-Event`, `X-Nexora-Delivery`, `X-Nexora-Signature: sha256=<hex hmac-sha256(rawBody, signingSecret)>`. Redirects are not followed. Up to 3 attempts per delivery after commit.

---

## 10. Real-time events (`/api/v1/events`)

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/events` | session (cookie) | `text/event-stream`. Sends `:connected` on open, `:ping` every 20 seconds, and default `data:` JSON events. Connection expires after 30 minutes and EventSource reconnects automatically. API tokens are rejected by the existing CLI/sync-only token scope filter. |

Environment events:

```json
{"type":"environment.changed","organizationId":"…","projectId":"…","environmentId":"…","version":3,"action":"VARIABLE_UPDATED","actorId":"…","actorName":"Alice","occurredAt":"2026-12-17T15:00:00Z"}
```

Notification events: `{"type":"notification.created","occurredAt":"…"}`.

Actions currently emitted: `ENVIRONMENT_CREATED`, `ENVIRONMENT_UPDATED`, `ENVIRONMENT_DELETED`, `ENV_ACCESS_CHANGED`, `ENV_ACCESS_REMOVED`, `VARIABLE_CREATED`, `VARIABLE_UPDATED`, `VARIABLE_DELETED`, `SECRET_ROTATED`, `VARIABLES_IMPORTED`, `VARIABLES_COPIED`, `VERSION_ROLLED_BACK`, `SYNC_PUSH`.

Recipients are project members plus organization owners/admins (or the single notification owner). Event payloads never include secret values, keys, ciphertext, or tokens. Events are emitted after commit; across replicas they are relayed through PostgreSQL `LISTEN/NOTIFY` without Redis. Events are best-effort and not persisted; clients invalidate/refetch on receive and again after reconnect.

---

## 11. Health and observability

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | public | Probes. Details hidden. |
| GET | `/actuator/info` | public | Empty info. |
| GET | `/actuator/prometheus` | disabled or public | Only when `NEXORA_METRICS_PUBLIC=true`; otherwise denied. Keep on an internal network. |

## 12. Limits and defaults

| Limit | Default |
|---|---|
| Variables / environment | 1,000 |
| Value size | 65,536 bytes |
| Import content | 1 MiB |
| Environments / project | 20 |
| Projects / org | 100 |
| Webhook events | 3 subscribable |
| Token lifetime | 90 days default; 1–365 permitted |
| CLI login token | 30 days |
| Invitation | 7 days |
| Session | org-configured 1–720 h (default 168 h; minimum across user's orgs) |
| Rate limits | auth 15 / 5 min per IP; password reset 10 / 15 min per IP; sync mutations 120/min per user; other mutations 240/min; reads 1200/min (all configurable) |

All limits are configuration properties under `nexora.limits.*` and `nexora.rate-limit.*`.
