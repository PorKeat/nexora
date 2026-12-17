# Nexora Security Architecture

This document is the authoritative description of how Nexora protects credentials, who can see plaintext, and what a compromise of each component exposes.

## 1. Security goals and non-goals

**Goals**

- Secret values are never stored in plaintext in PostgreSQL.
- Master key material is never stored in the database, source control, container images, or frontend/CLI artifacts.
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
| KEK (master key) | 256-bit random, supplied externally | Operator-managed | Loaded from env or secret file. Keyring supports `id → key` with an active id. |
| DEK wrapping | AES-256-GCM | KEK | 12-byte random nonce, 128-bit tag, AAD `nexora:dek:{orgId}`. Wrapped DEK and nonce stored in `data_encryption_keys`. |
| Secret value encryption | AES-256-GCM | Org DEK | 12-byte random nonce, 128-bit tag, AAD `nexora:v1:{orgId}:{purpose}:{logicalKey}`. Purpose includes variable secret, snapshot secret, webhook signing secret. |
| TOTP secret at rest | AES-256-GCM | KEK directly | AAD `nexora:mfa:{userId}`. MFA exists outside any organization, so an org DEK cannot be used. |
| Passwords | BCrypt cost 12 | Per-password salt | Never encrypted or logged. |
| Session / reset / invite / API tokens | 256-bit `SecureRandom`, URL-safe Base64 | n/a | Only SHA-256 hashes stored in PostgreSQL. Lookup by hash. API tokens carry `nexora_` prefix. |
| TOTP | RFC 6238 HMAC-SHA1, 6 digits, 30 s, ±1 step | Per-user random secret | Standard library JCA only. One-time recovery codes stored as SHA-256 hashes. |
| Webhook signatures | HMAC-SHA256 | Per-webhook secret | Header `X-Nexora-Signature: sha256=<hex>` over the raw body. |
| Local `.env` hashing for sync planning | SHA-256 | none | Computed over values in transit/TLS only; hashes are never persisted server-side. |

No custom cryptographic primitives are implemented. All encryption uses JCA `AES/GCM/NoPadding` with 256-bit keys, `SecureRandom`, and standard HMAC/SHA-256.

### Key hierarchy

```
External KEK (env / secret file, active id + optional old ids)
   └── wraps (AES-256-GCM) ──► Organization DEK (active + retired rows in PostgreSQL)
                                   └── encrypts (AES-256-GCM + AAD) ──► secret values, secret snapshots, webhook secrets
```

- **KEK**: `NEXORA_MASTER_KEYS` is a comma-separated list `id:base64(32 bytes)`; `NEXORA_ACTIVE_MASTER_KEY_ID` selects the active key. A single-key deployment can use `NEXORA_MASTER_KEY` + `NEXORA_MASTER_KEY_ID`. `NEXORA_MASTER_KEYS_FILE` / `NEXORA_MASTER_KEY_FILE` load the same values from a file readable only by the service account. The application fails fast on missing/short/malformed keys and never logs them.
- **DEKs**: generated in-process with `SecureRandom` (32 bytes), wrapped immediately, and stored only wrapped. Unwrapped DEKs are cached in memory for 10 minutes with byte arrays zeroed on eviction/shutdown. Retired DEKs remain wrapped in the database while old ciphertext or snapshots still reference them.
- **AAD binding**: values are bound to organization, purpose, and logical key. Copying a ciphertext to another organization/key fails authentication even with a valid DEK.

### Key rotation and re-encryption

1. **DEK rotation (per organization)** — `POST /api/v1/organizations/{id}/security/rotate-dek` (org admin):
   - Create a new DEK wrapped under the active KEK, insert as `ACTIVE`.
   - Re-encrypt every live secret in the organization, every secret snapshot in `environment_version_variables`, and webhook signing secrets with fresh nonces.
   - Mark the old DEK `RETIRED`; keep the row until no ciphertext references it.
   - All work is transactional. A failure leaves the active DEK and ciphertext unchanged. The action is audited (`DEK_ROTATED`).
2. **KEK rotation (operator)** — hot keyring swap:
   - Provision a new key id, add it to `NEXORA_MASTER_KEYS` while retaining old ids, set `NEXORA_ACTIVE_MASTER_KEY_ID` to the new id, and restart.
   - New DEKs wrap under the new KEK. Existing DEKs remain unwrappable via old ids in the keyring.
   - Call `POST /api/v1/organizations/{id}/security/rewrap-deks` for each org to re-wrap all of its DEKs under the active KEK and re-encrypt MFA secrets of that organization's members still wrapped by older KEKs. Data ciphertext is not touched.
   - Verify every `data_encryption_keys.kek_key_id` equals the new id, then remove the old key id from the keyring and restart.
3. On KEK compromise, rotate the KEK, re-wrap DEKs, and rotate DEKs for every org (which re-encrypts all data); rotate downstream credentials stored in Nexora as well because they were exposed to the compromised runtime.

## 3. Trust model

### Which components can access plaintext

| Component | Plaintext access | When / why |
|---|---|---|
| Backend application process | **Yes** | Authorized reveal/export/sync pull, plan hashing, comparison, rollback, re-encryption, webhook secret use for signing. |
| PostgreSQL | **No** (ciphertext + metadata only) | Stores wrapped DEKs, GCM ciphertext/nonces, non-secret values, hashes, audit metadata. It never receives the KEK or unwrapped DEKs. |
| KEK provider (env var / mounted secret file / external secret manager) | **Yes (KEK)** | Provides KEK material to the backend at startup. Compromise plus DB compromise exposes secrets. |
| CLI process | **Yes, for environments the token can read** | After an authorized pull/run, decrypted values reside in `.env` or child process environment. |
| Browser | Only values explicitly revealed/exported by an authorized user | List APIs never include secret values. Reveal triggers an audited request. |
| CI/CD runner | **Yes, for the environment bound to its token** | `nexora run` injects values into the child process environment, not logs. |
| Redis / caches | Not used | No third-party cache receives secrets. The DEK cache is in-process only. |

### Data flow over TLS

1. Browser → Next.js dashboard → `/api/v1` same-origin proxy → backend over HTTPS in production. TLS terminates at the ingress/reverse proxy. Session cookie is `Secure`, `HttpOnly`, `SameSite=Strict`; CSRF is enforced with a double-submit token header.
2. CLI → backend: HTTPS with normal certificate and hostname validation. No `--insecure` flag exists. Token is sent as `Authorization: Bearer`. Optional custom CA can be supplied via the system trust store.
3. Backend → PostgreSQL: TLS (`sslmode=require`/`verify-full` in production). Use `verify-full` with a CA where available.
4. Backend → webhook target: HTTPS with certificate validation; plaintext HTTP is rejected unless the operator explicitly enables `nexora.webhooks.allow-http=true` for local development. Targets resolving to loopback/private/link-local addresses are rejected unless `allow-private-targets=true` (documented dev-only setting), mitigating SSRF.

### What each compromise exposes

| Compromise | Exposed | Not exposed |
|---|---|---|
| **Database dump only** (KEK protected) | Emails, password/session/token hashes, org/project structure, variable names, descriptions, tags, non-secret configuration values, ciphertext/nonces, wrapped DEKs, audit metadata (no values), webhook URLs and delivery metadata. Secret values remain AES-256-GCM ciphertext; recovering them requires breaking AES-256 or obtaining the KEK + unwrapping DEKs. Offline guessing of low-entropy session/token values is infeasible (256-bit random). |
| **KEK only** (DB protected) | Nothing directly: wrapped DEKs and ciphertext are in the DB. |
| **Backend host/runtime compromise** (process memory or code execution) | Everything the backend can access: KEK, unwrapped DEKs, plaintext during authorized operations, and DB credentials. This is equivalent to full secret compromise. Rotate KEK/DEKs and all stored credentials. |
| **KEK + DB backup** | All secret values (unwrap DEKs, decrypt ciphertext). This is why KEK backups and DB backups must be stored separately with distinct access controls. |
| **CLI host compromise** | The CLI token, `.env` files, synced secrets, and any values passed to `nexora run` for environments that token can access. Revoke token and rotate affected secrets. |
| **CI token leak** | Read access (and write if scope granted) to environments allowed by the token owner's current access and token bindings, until expiry/revocation. Keep tokens short-lived, environment-bound, and read-only for deploys. |
| **Malicious org member with reveal permission** | Values they are authorized to reveal; every reveal is audited and notifies admins. Use `RESTRICTED` + `ADMINS`/`EXPLICIT` policies for sensitive environments. |

### Backups and recovery

- PostgreSQL backups contain ciphertext, wrapped DEKs, metadata, and hashes — never the KEK or plaintext secrets.
- KEK material is backed up separately (HSM/secret manager/offline sealed copy) with different credentials and access paths than database backups. Losing all copies of the KEK makes encrypted secrets unrecoverable.
- A restore requires both a database backup and the matching keyring (all key ids referenced by `data_encryption_keys.kek_key_id`).
- See [operations.md](operations.md) for commands, verification, and drills.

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

- [ ] `NEXORA_MASTER_KEY(S)` is provisioned from a secret manager with 32 random bytes; not in compose files, Dockerfiles, images, CI logs, or Git.
- [ ] Backend is not exposed directly to the public internet (Compose binds backend/Postgres ports to `127.0.0.1` by default); TLS-terminating proxy/ingress fronts the dashboard and API; HSTS enabled.
- [ ] PostgreSQL uses TLS with certificate verification and a least-privilege database role.
- [ ] Production `NEXORA_COOKIE_SECURE=true`, `NEXORA_EXPOSE_RESET_TOKEN=false`, `NEXORA_WEBHOOKS_ALLOW_HTTP=false`, `NEXORA_WEBHOOKS_ALLOW_PRIVATE_TARGETS=false`; `NEXORA_TRUST_PROXY_HEADERS=true` only if the ingress overwrites forwarding headers.
- [ ] Database backups and KEK backups are stored separately, encrypted, access-controlled, and restore-tested.
- [ ] At least two organization owners; MFA enabled for administrators; production environments set to `RESTRICTED` with `ADMINS` or `EXPLICIT` reveal policy.
- [ ] CI tokens are environment-bound, `sync:read` only unless writes are genuinely required, and expire within 90 days.
