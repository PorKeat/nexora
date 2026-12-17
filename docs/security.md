# Nexora Security Architecture

This document is the authoritative description of how Nexora protects credentials, who can see plaintext, and what a compromise of each component exposes.

## 1. Security goals and non-goals

**Goals**

- Secret values are never stored in plaintext in PostgreSQL.
- Master key material is never stored in the database, source control, container images, or frontend/CLI artifacts. With the Vault Transit provider, raw KEK bytes stay inside Vault/OpenBao and are never returned to the backend.
- Authorization is enforced server-side for every organization, project, environment, variable, reveal, sync, audit, and administrative action.
- Secret reveal, export, sync pull, rotation, and administrative changes are attributable in the audit log.
- Local `.env` files are written atomically with restrictive permissions and protected from accidental commits.
- TLS is mandatory for network communication in production; certificate validation is never disabled.

**Non-goals / honest boundaries**

- Nexora is **not zero-knowledge**. The backend must hold decrypted values in memory to serve authorized pulls, reveals, exports, comparisons, and rollbacks. Anyone who controls the running backend process or host can access plaintext during request handling or by instrumenting the process.
- Nexora does not protect against a compromised developer workstation, a malicious CI job that legitimately receives secrets, or a user who is authorized to reveal a secret and copies it.
- Built-in authentication is the default; external OIDC/Keycloak is an optional future adapter.

## 2. Cryptographic design

| Purpose | Algorithm | Key | Notes |
|---|---|---|---|
| KEK (master key) | Local: 256-bit random keyring. Vault: Transit key (`aes256-gcm96` by default) | Operator-managed (local), saved UI connection, or Vault/OpenBao | Selected by `NEXORA_KEY_PROVIDER=auto` (default; UI-saved connection → Vault env → local env → setup mode), `local`, or `vault`. Local loads env/mounted secret file. Vault keeps raw KEK material inside Vault. Key ids are namespaced (`mk-1`, `vault:nexora-kek`). |
| DEK wrapping | Local: AES-256-GCM. Vault: Transit encrypt/decrypt | KEK provider | Local: 12-byte random nonce, 128-bit tag, AAD `nexora:dek:{orgId}`. Vault: AAD is length-prefixed into the wrapped plaintext and verified constant-time after decrypt. Wrapped DEK, key id, and nonce (12 bytes local, empty for Vault) are stored in `data_encryption_keys`. |
| Secret value encryption | AES-256-GCM (always local, unchanged) | Org DEK | 12-byte random nonce, 128-bit tag, AAD `nexora:v1:{orgId}:{purpose}:{logicalKey}`. Purpose includes variable secret, snapshot secret, webhook signing secret. |
| TOTP secret at rest | Local: AES-256-GCM. Vault: Transit encrypt/decrypt | KEK provider directly | AAD `nexora:mfa:{userId}`; not org-scoped so an org DEK cannot be used. Raw MFA secret is never stored. |
| Passwords | BCrypt cost 12 | Per-password salt | Never encrypted or logged. |
| Session / reset / invite / API tokens | 256-bit `SecureRandom`, URL-safe Base64 | n/a | Only SHA-256 hashes stored in PostgreSQL. Lookup by hash. API tokens carry `nexora_` prefix. |
| TOTP | RFC 6238 HMAC-SHA1, 6 digits, 30 s, ±1 step | Per-user random secret | Standard library JCA only. One-time recovery codes stored as SHA-256 hashes. |
| Webhook signatures | HMAC-SHA256 | Per-webhook secret | Header `X-Nexora-Signature: sha256=<hex>` over the raw body. |
| Local `.env` hashing for sync planning | SHA-256 | none | Computed over values in transit/TLS only; hashes are never persisted server-side. |

No custom cryptographic primitives are implemented. All encryption uses JCA `AES/GCM/NoPadding` with 256-bit keys, `SecureRandom`, and standard HMAC/SHA-256.

### Key hierarchy

```
KEK provider (choose one)
  ├─ local: env / mounted secret file keyring (active id + old ids)
  └─ vault: HashiCorp Vault / OpenBao Transit key (raw KEK never exported)
        │  wrap / unwrap (AES-256-GCM local, or Transit encrypt/decrypt)
        ▼
Organization DEK (active + retired rows stored wrapped in PostgreSQL)
        │  encrypts (AES-256-GCM + AAD)
        ▼
Secret values, secret snapshots, webhook signing secrets
MFA TOTP secrets ── wrapped directly by the KEK provider (AAD nexora:mfa:{userId})
OAuth state cookie ⇄ separate HMAC-SHA256 key (NEXORA_STATE_SIGNING_KEY)
```

- **Provider selection**: `NEXORA_KEY_PROVIDER=auto` (default), `local`, or `vault`. Unknown values fail startup. `local` and `vault` are strict deployment-managed modes. `auto` prefers a Vault connection saved from the Security UI (`NEXORA_DATA_DIR/key-provider.json`, 0600), then Vault env vars, then a local env keyring; if none is present and no encrypted data exists, the backend starts unconfigured so the first administrator can connect Vault from **Security → Vault connection**. With `vault` (or an auto-connected Vault), a local keyring is optional and is loaded only to unwrap pre-existing local-wrapped rows during migration; `CompositeKeyProvider` sends `wrap` calls to the active provider and routes `unwrap` by key-id ownership (`vault:*` to Vault Transit, local ids to the legacy local keyring).
- **UI-managed Vault connection**: only an organization owner (single-organization deployments, or the user who initially connected Vault) can save it while in `auto` mode; connections entered through environment variables are read-only in the UI. Saving runs a real Transit wrap/unwrap self-test before persisting, swaps the active provider without restarting, and records `KEY_PROVIDER_CONFIGURED` without token material. The Vault token and optional CA PEM are stored only in the backend data directory (0600 files) on a persistent volume, never in PostgreSQL or API responses; blank token/CA fields on update keep existing values. If Vault is unavailable when the saved config is loaded at startup, the backend logs a warning and starts in a degraded state so the owner can update the connection in the UI; secret encryption fails until reconnected.
- **Local KEK**: `NEXORA_MASTER_KEYS` is a comma-separated list `id:base64(32 bytes)`; `NEXORA_ACTIVE_MASTER_KEY_ID` selects the active key. A single-key deployment can use `NEXORA_MASTER_KEY` + `NEXORA_MASTER_KEY_ID`. `NEXORA_MASTER_KEYS_FILE` / `NEXORA_MASTER_KEY_FILE` load the same values from a file readable only by the service account. The application fails fast on missing/short/malformed keys and never logs them.
- **Vault Transit KEK**: `NEXORA_VAULT_ADDR` (HTTPS in production; a custom `NEXORA_VAULT_CA_CERT_FILE` can pin the Vault CA), `NEXORA_VAULT_KEY_NAME` (default `nexora-kek`), `NEXORA_VAULT_TRANSIT_MOUNT` (default `transit`), optional `NEXORA_VAULT_NAMESPACE`, and `NEXORA_VAULT_TOKEN` or `NEXORA_VAULT_TOKEN_FILE` (read per request so a Vault Agent/Kubernetes token file can rotate). Startup fails fast unless the Transit key is readable; key name and mount are validated. Requests disable redirects and use a bounded timeout. Transit `encrypt`/`decrypt` does not accept AEAD AAD on the wire, so Nexora binds the AAD by prepending a length-prefixed copy of it to the wrapped plaintext and verifies it in constant time after decrypt; a ciphertext moved to another organization/key fails context verification. Key ids are `vault:<key-name>`; rotating between key names on the same mount keeps old keys decryptable as `vault:<old-name>` until re-wrapped. Changing the transit mount is not an in-place migration.
- **OAuth state signing key**: `StateSigningKey` uses `NEXORA_STATE_SIGNING_KEY` (32 random bytes, base64) when set. For the local provider it falls back to the active local master key for backwards compatibility. For `vault` (any remote provider) the explicit key is required even if a legacy local keyring is still present, so the non-exportable Vault KEK is never needed for HMAC and a legacy local key is not reused for a different purpose.
- **DEKs**: generated in-process with `SecureRandom` (32 bytes), wrapped immediately, and stored only wrapped. Unwrapped DEKs are cached in memory for 10 minutes with byte arrays zeroed on eviction/shutdown. Retired DEKs remain wrapped in the database while old ciphertext or snapshots still reference them.
- **AAD binding**: values are bound to organization, purpose, and logical key. Copying a ciphertext to another organization/key fails authentication even with a valid DEK.

### Vault Transit operations and policy

Nexora needs only these Transit capabilities for its token (never use a root token):

```hcl
path "transit/keys/nexora-kek" {
  capabilities = ["read"]
}
path "transit/encrypt/nexora-kek" {
  capabilities = ["update"]
}
path "transit/decrypt/nexora-kek" {
  capabilities = ["update"]
}
```

Grant equivalent paths for any legacy key name referenced by old DEKs (`vault:<old-name>`) until all organizations have been re-wrapped. The `nexora-kek` key must exist before startup (`vault write -f transit/keys/nexora-kek` for an `aes256-gcm96` key). Vault's seal/unseal, HA, audit devices, token renewal and snapshots remain the operator's responsibility. If the backend runs in Kubernetes/Vault, prefer short-lived tokens delivered through `NEXORA_VAULT_TOKEN_FILE` (Vault Agent / service-account auth) over static env tokens.

### Key rotation and re-encryption

1. **DEK rotation (per organization)** — `POST /api/v1/organizations/{id}/security/rotate-dek` (org admin):
   - Create a new DEK wrapped under the active KEK provider, insert as `ACTIVE`.
   - Re-encrypt every live secret in the organization, every secret snapshot in `environment_version_variables`, and webhook signing secrets with fresh nonces.
   - Mark the old DEK `RETIRED`; keep the row until no ciphertext references it.
   - All work is transactional. A failure leaves the active DEK and ciphertext unchanged. The action is audited (`DEK_ROTATED`).
2. **Local KEK rotation (`NEXORA_KEY_PROVIDER=local`)**:
   - Provision a new key id, add it to `NEXORA_MASTER_KEYS` while retaining old ids, set `NEXORA_ACTIVE_MASTER_KEY_ID` to the new id, and restart.
   - New DEKs wrap under the new KEK. Existing DEKs remain unwrappable via old ids in the keyring.
   - Call `POST /api/v1/organizations/{id}/security/rewrap-deks` for each org to re-wrap all of its DEKs under the active KEK and re-encrypt MFA secrets of that organization's members still wrapped by older KEKs. Data ciphertext is not touched.
   - Verify every `data_encryption_keys.kek_key_id` equals the new id, then remove the old key id from the keyring and restart.
3. **Vault Transit rotation / migration (`NEXORA_KEY_PROVIDER=vault`)**:
   - **Migrating from local**: create the Transit key and policy, set `NEXORA_STATE_SIGNING_KEY`, switch `NEXORA_KEY_PROVIDER=vault` while keeping the legacy local `NEXORA_MASTER_KEY(S)` configured, and restart. Old local-wrapped DEKs and MFA secrets still decrypt through the composite provider; new writes wrap with Vault. Call `rewrap-deks` per org to move every DEK and member MFA secret to `vault:<key-name>`, verify zero non-Vault ids remain, then remove the local key and restart. See [operations.md](operations.md) §5.2.2 for the exact runbook.
   - **Rotating the Transit key version**: `vault write -f transit/keys/nexora-kek/rotate` makes new wraps use the latest key version; call `rewrap-deks` per org to re-wrap DEKs and MFA secrets under the active provider (fresh Transit ciphertext), then verify. Old ciphertext still decrypts with older Vault key versions while Vault's `min_decryption_version` allows it; do not raise `min_decryption_version` until every row has been re-wrapped.
   - **Migrating to a new key name on the same mount**: create the new Transit key, update `NEXORA_VAULT_KEY_NAME`, keep the old key readable in Vault, restart, run `rewrap-deks` per org (old `vault:<old-name>` rows unwrap through the same provider), verify, then remove/disallow the old key. Changing the transit mount or Vault cluster is not in-place; export/migrate keys per Vault's backup procedures.
4. **On KEK compromise**: rotate the KEK (local keyring or Vault Transit key), re-wrap DEKs, and rotate DEKs for every org (which re-encrypts all data); rotate downstream credentials stored in Nexora as well because they were exposed to the compromised runtime. If Vault itself or its token was compromised, revoke the token, check Vault audit logs, and treat all wrapped keys as exposed until re-wrapped and DEKs rotated.

## 3. Trust model

### Which components can access plaintext

| Component | Plaintext access | When / why |
|---|---|---|
| Backend application process | **Yes** | Authorized reveal/export/sync pull, plan hashing, comparison, rollback, re-encryption, webhook secret use for signing. |
| PostgreSQL | **No** (ciphertext + metadata only) | Stores wrapped DEKs, GCM ciphertext/nonces, non-secret values, hashes, audit metadata. It never receives the KEK or unwrapped DEKs. |
| Local KEK provider (env var / mounted secret file) | **Yes (KEK)** | Provides local KEK material to the backend at startup. Compromise plus DB compromise exposes secrets. |
| Vault / OpenBao Transit provider | **Raw KEK never exported; wrap/unwrap via API** | Can wrap/unwrap DEKs and MFA secrets while a valid token and policy allow it. Token/backend compromise plus DB access exposes secrets; Vault without DB access exposes no secret ciphertext. |
| Backend data directory (Compose `nexora_backend_data`, `/data`) | **Holds UI-managed Vault token and generated OAuth state key; no DEKs/ciphertext** | If using UI-managed Vault, protect this volume like a secret (0600 files). Losing it requires re-entering the Vault token/config in the UI; losing the generated state key only invalidates in-flight OAuth state cookies. |
| CLI process | **Yes, for environments the token can read** | After an authorized pull/run, decrypted values reside in `.env` or child process environment. |
| Browser | Only values explicitly revealed/exported by an authorized user | List APIs never include secret values. Reveal triggers an audited request. |
| CI/CD runner | **Yes, for the environment bound to its token** | `nexora run` injects values into the child process environment, not logs. |
| Redis / caches | Not used | No third-party cache receives secrets. The DEK cache is in-process only. |

### Data flow over TLS

1. Browser → Next.js dashboard → `/api/v1` same-origin proxy → backend over HTTPS in production. TLS terminates at the ingress/reverse proxy. Session cookie is `Secure`, `HttpOnly`, `SameSite=Strict`; CSRF is enforced with a double-submit token header.
2. CLI → backend: HTTPS with normal certificate and hostname validation. No `--insecure` flag exists. Token is sent as `Authorization: Bearer`. Optional custom CA can be supplied via the system trust store.
3. Backend → PostgreSQL: TLS (`sslmode=require`/`verify-full` in production). Use `verify-full` with a CA where available.
4. Backend → webhook target: HTTPS with certificate validation; plaintext HTTP is rejected unless the operator explicitly enables `nexora.webhooks.allow-http=true` for local development. Targets resolving to loopback/private/link-local addresses are rejected unless `allow-private-targets=true` (documented dev-only setting), mitigating SSRF.
5. Backend → Vault/OpenBao Transit (when `NEXORA_KEY_PROVIDER=vault`): HTTPS with JVM certificate validation, optionally pinned to `NEXORA_VAULT_CA_CERT_FILE`; redirects disabled; least-privilege token from `NEXORA_VAULT_TOKEN` or `NEXORA_VAULT_TOKEN_FILE`. No KEK bytes travel from Vault to the backend.

### What each compromise exposes

| Compromise | Exposed | Not exposed |
|---|---|---|
| **Database dump only** (KEK protected) | Emails, password/session/token hashes, org/project structure, variable names, descriptions, tags, non-secret configuration values, ciphertext/nonces, wrapped DEKs, audit metadata (no values), webhook URLs and delivery metadata. Secret values remain AES-256-GCM ciphertext; recovering them requires breaking AES-256 or obtaining the KEK + unwrapping DEKs. Offline guessing of low-entropy session/token values is infeasible (256-bit random). |
| **KEK only** (DB protected) | Nothing directly: wrapped DEKs and ciphertext are in the DB. |
| **Vault/OpenBao Transit key or token compromised** (DB protected) | Nothing directly without DB ciphertext; with DB access an attacker can call Transit decrypt and recover DEKs → all secrets. Rotate the Transit key and re-wrap, rotate DEKs, rotate Vault token, check Vault audit devices. |
| **Backend host/runtime compromise** (process memory or code execution) | Everything the backend can access: local KEK (if local provider), unwrapped DEKs, plaintext during authorized operations, and DB credentials. With Vault Transit the raw KEK is not in memory, but the runtime can call Vault with its token while valid. This is equivalent to full secret compromise. Rotate KEK/DEKs, revoke/rotate the Vault token if used, and all stored credentials. |
| **KEK + DB backup** | All secret values (unwrap DEKs, decrypt ciphertext). This is why KEK backups/Vault backups and DB backups must be stored separately with distinct access controls. |
| **CLI host compromise** | The CLI token, `.env` files, synced secrets, and any values passed to `nexora run` for environments that token can access. Revoke token and rotate affected secrets. |
| **CI token leak** | Read access (and write if scope granted) to environments allowed by the token owner's current access and token bindings, until expiry/revocation. Keep tokens short-lived, environment-bound, and read-only for deploys. |
| **Malicious org member with reveal permission** | Values they are authorized to reveal; every reveal is audited and notifies admins. Use `RESTRICTED` + `ADMINS`/`EXPLICIT` policies for sensitive environments. |

### Backups and recovery

- PostgreSQL backups contain ciphertext, wrapped DEKs, metadata, and hashes — never the KEK or plaintext secrets.
- Local KEK material is backed up separately (HSM/secret manager/offline sealed copy) with different credentials and access paths than database backups. Losing all copies of the KEK makes encrypted secrets unrecoverable.
- With Vault Transit, back up Vault/OpenBao separately (snapshots + unseal/recovery shares, or auto-unseal KMS/HSM keys) and restore-test it. Losing all copies of the Transit key (including older key versions still referenced by wrapped DEKs) makes encrypted secrets unrecoverable; raising `min_decryption_version` before re-wrapping breaks decryption of old rows.
- A restore requires both a database backup and the matching KEK source: local keyring (all key ids referenced by `data_encryption_keys.kek_key_id` / MFA key ids) or Vault Transit key names/versions and a working Vault recovery. See [operations.md](operations.md) for commands, verification, and drills.

## 4. Application security controls

- **Authentication**: Google + GitHub OAuth 2.0 authorization code flow (HMAC-signed state cookie, 10-minute TTL, PKCE S256 for Google, verified email required, no implicit flow); local fallback uses BCrypt(12) for OAuth-created accounts with unguessable random hashes so password login never succeeds for them; generic invalid-credential errors; account-enumeration-safe forgot-password; optional TOTP MFA for local accounts; short-lived, row-locked single-use reset tokens; session expiration configured per organization (`session_duration_hours`, default 168 h), absolute expiry enforced server-side. Local password endpoints can be disabled with `NEXORA_AUTH_LOCAL_ENABLED=false`. Accounts with MFA enabled cannot sign in through OAuth (`oauthError=mfa_required`); they must complete the password + authenticator flow.
- **Sessions & tokens**: opaque session tokens hashed at rest; per-session revocation; all other sessions revoked on password change; cookies `HttpOnly`/`SameSite=Strict`/`Secure` in production. Password change revokes all API tokens owned by the user; password reset revokes all sessions and all API tokens (CLI + service). API tokens are CLI-only: they can call `/api/v1/cli/*` (list, compare, discovery, logout) and `/api/v1/sync/*` (status, pull, plan, apply) according to `sync:read`/`sync:write` scopes and org/project/environment bindings; every management endpoint is session-only (`TOKEN_NOT_ALLOWED`).
- **CSRF**: double-submit cookie/header verification on all cookie-authenticated unsafe methods. Bearer tokens are not sent automatically by browsers, so they are exempt.
- **XSS**: React escapes output by default; no `dangerouslySetInnerHTML` on user data; API returns JSON; strict Content-Security-Policy style headers are configured at ingress/Next.js including `X-Content-Type-Options`, `Referrer-Policy`, `X-Frame-Options`, `Permissions-Policy`; `HttpOnly` cookies keep sessions out of JavaScript.
- **SQL injection**: parameterized JPA/JDBC queries only; sort/filter inputs are whitelisted enums.
- **IDOR / broken object authorization**: every service resolves organization, project, and environment relationships server-side and checks effective capabilities. Cross-tenant or inaccessible resources return 404. Token bindings and scopes are checked in addition to current owner permissions.
- **Mass assignment**: explicit request records with validation; entities are never bound directly from JSON.
- **Input validation**: Jakarta Bean Validation + domain validation (emails, slugs, variable keys `^[A-Za-z_][A-Za-z0-9_]*$`, value limits, JSON/URL/number/boolean formats, env file size/format, tag limits). Frontend mirrors validation with Zod for UX only. Webhook targets reject non-public IPv4/IPv6 ranges by default (loopback, RFC1918, link-local, CGNAT `100.64/10`, documentation, benchmarking, reserved, ULA, multicast, NAT64, 6to4, Teredo) unless `NEXORA_WEBHOOKS_ALLOW_PRIVATE_TARGETS=true` for local development.
- **Rate limiting**: in-memory token buckets keyed by client IP (auth endpoints) and authenticated principal (general/sync). Defaults documented in configuration. Bounded map evicts idle buckets. Single-instance scope is documented; a distributed limiter is an optional adapter. The Next.js API proxy strips client-supplied `X-Forwarded-For` / `X-Real-IP` unless `NEXORA_TRUST_PROXY_HEADERS=true` (only behind an ingress that overwrites them); the backend trusts only the nearest internal proxy entry, so direct clients cannot spoof their address.
- **Security headers**: backend sets `Cache-Control: no-store` on API responses, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`, and HSTS when TLS-enabled/cookie-secure. Next.js sets frame/content security headers on pages.
- **CORS**: disabled for the default same-origin proxy architecture; an explicit allowlist exists for direct development access.
- **Error handling**: consistent JSON envelope with error code, safe message, request id. Stack traces only in server logs. Database errors, key errors, and parser details are never returned raw. Values are never included in exception messages.
- **Logging**: passwords, tokens, KEK/DEK material, secret plaintext, ciphertext, and request bodies are never logged. Logging filter only logs method/path/status/latency/request id. Secret DTO `toString()` implementations are not used for logging. Actuator env/heapdump endpoints are not exposed.
- **Secret visibility**: masked by default; reveal is a separate permissioned endpoint requiring `canReveal`; reveal, export-with-secrets, and sync pull are audited. Notifications and webhooks never include secret values. **Write-only isolation:** a member with write but no reveal can edit secret metadata (description, tags, rotation reminder) without decrypting or rewriting ciphertext, but cannot change a secret's key, value, value type, classification, rotate it, import over an existing secret key, copy over an existing secret key, or roll back to a snapshot containing secrets (`SECRET_REVEAL_FORBIDDEN`).
- **Real-time events (SSE)**: `GET /api/v1/events` streams only identifiers, environment version, action name, actor id/name, and timestamps — never values, keys, ciphertext, or tokens. Streams are session-authenticated (API tokens remain restricted to CLI/sync paths), recipients are project members plus organization owners/admins (or the single notification owner), and events are emitted after transaction commit. Cross-replica envelopes over PostgreSQL `NOTIFY` include only recipient user ids plus the non-secret event payload; other replicas relay only to locally connected intended recipients. No third-party broker or Redis receives data.
- **Stale-edit conflicts**: UI mutations capture `baseVersion` when the dialog opens; if the environment changed meanwhile, the server rejects with `409 VERSION_CONFLICT` (`serverVersion`/`baseVersion`) and the UI refreshes instead of overwriting. Concurrent writers are serialized by the environment row lock after refreshing the entity state.
- **Environment policies**: secure defaults are type-aware (`PRODUCTION`/`STAGING`/`CUSTOM` → `RESTRICTED` + `EXPLICIT`; `DEVELOPMENT`/`TESTING` → `OPEN` + `DEVELOPERS`). Per-member reveal grants are only accepted while `revealPolicy=EXPLICIT`; switching away from `EXPLICIT` clears those flags in the same transaction. The dashboard mirrors the presets dynamically and disables per-member reveal controls outside `EXPLICIT`.
- **History**: snapshots store ciphertext for secrets. Version diffs return only masked/`null` values for secret fields plus changed-field flags. Unauthorized users cannot read historical or current plaintext.
- **Deletion/revocation**: removing a project member or org member removes explicit env grants; tokens are revocable; project/archive operations are audited.
- **CSRF on auth endpoints**: login/register/forgot are unauthenticated and only create credentials for the caller; login CSRF is mitigated by `SameSite=Strict`, Origin checking when present, and no sensitive pre-auth state binding. State-changing authenticated endpoints always require the CSRF header.

## 5. Rate limits (defaults)

| Scope | Limit |
|---|---|
| `POST /api/v1/auth/login`, `/auth/cli/login`, `/auth/register` | 15 requests / 5 min per client IP |
| `POST /api/v1/auth/forgot-password`, `/auth/reset-password` | 10 requests / 15 min per IP |
| Sync `plan`/`apply` | 120 requests / minute per principal |
| Other authenticated API mutations | 240 requests / minute per principal |
| General API reads | 1200 requests / minute per principal (defensive ceiling) |

All limits are configurable (`nexora.rate-limit.*`). Exceeding a limit returns `429` with `Retry-After`.

## 6. Secure development rules

- No real secrets, production credentials, or private keys in the repository. `.env.example` contains placeholders only. Local development keys are generated into untracked files (`.env.local`).
- CI runs backend unit + integration tests (including crypto, auth, authorization, sync conflicts, reveal policy), Go tests, frontend typecheck/build, and dependency scanning hooks.
- Dependency versions are pinned in lockfiles; Dependabot/Renovate and container image scanning are recommended CI add-ons.

## 7. Security checklist for operators

- [ ] Master-key custody is configured: either `NEXORA_KEY_PROVIDER=local` with `NEXORA_MASTER_KEY(S)` / mounted key file from a secret manager, `NEXORA_KEY_PROVIDER=vault` with a Vault/OpenBao Transit key, least-privilege token/token file, verified TLS (custom CA if needed), and `NEXORA_STATE_SIGNING_KEY`, or `auto` with a UI-managed Vault connection persisted in a protected `NEXORA_DATA_DIR` volume. Never put key material in compose files, Dockerfiles, images, CI logs, or Git.
- [ ] Backend is not exposed directly to the public internet (Compose binds backend/Postgres ports to `127.0.0.1` by default); TLS-terminating proxy/ingress fronts the dashboard and API; HSTS enabled. Backend → Vault uses TLS and certificate verification.
- [ ] PostgreSQL uses TLS with certificate verification and a least-privilege database role.
- [ ] Production `NEXORA_COOKIE_SECURE=true`, `NEXORA_EXPOSE_RESET_TOKEN=false`, `NEXORA_WEBHOOKS_ALLOW_HTTP=false`, `NEXORA_WEBHOOKS_ALLOW_PRIVATE_TARGETS=false`; `NEXORA_TRUST_PROXY_HEADERS=true` only if the ingress overwrites forwarding headers.
- [ ] Database backups and KEK/Vault backups are stored separately, encrypted, access-controlled, and restore-tested; Vault unseal/recovery shares or auto-unseal KMS/HSM keys are backed up independently.
- [ ] At least two organization owners; MFA enabled for administrators; production environments set to `RESTRICTED` with `ADMINS` or `EXPLICIT` reveal policy.
- [ ] CI tokens are environment-bound, `sync:read` only unless writes are genuinely required, and expire within 90 days.
