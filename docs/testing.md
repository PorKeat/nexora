# Testing & Verification

## 1. Automated suites

| Layer | Command | Scope | Result (last local run) |
|---|---|---|---|
| Backend unit | `cd backend && ./gradlew test` | Dotenv parser/formatter rules, validation, master keyring loading/rotation id semantics, remote-provider keyring allowance, OAuth state signing key separation, Vault Transit provider (wrap/unwrap, AAD binding, key-version detection, config failures), rate-limit filter, webhook URL SSRF validator | 20 tests, pass |
| Backend integration | same (Testcontainers `postgres:17-alpine`, MockMvc, real Flyway + JPA + Spring Security filters) | Full HTTP stack incl. auth, CSRF, RBAC, encryption, sync, MFA, audit, webhooks, DEK rotation, secret-write isolation, policy guards, CLI token compare, Vault Transit provider end-to-end + local→Vault migration + Transit key-version rotation | 17 end-to-end flows, pass (~30 s) |
| OAuth integration | same (`OAuthIntegrationTest`, local mock Google/GitHub HTTP provider) | Provider discovery, Google PKCE + state cookie, account creation/reuse/linking, GitHub verified-email fallback, state tamper/error redirects, social-only local-auth blocking | 6 tests, pass |
| Frontend static | `cd frontend && npm run lint && npm run typecheck && npm run build` | ESLint (next/core-web-vitals + TS), TypeScript 5.9 strict (`noUncheckedIndexedAccess`, no `any` in app code), production Next.js build of every route | pass, all routes built (8 public pages prerendered; `/` and all `/app/**` routes dynamic) |
| CLI | `cd cli && go vet ./... && go test ./... -count=1` | 116 tests across `api`, `config`, `env`, `diff`, `sync`, `cli` packages using in-memory HTTP fakes and `httptest` servers (including `list`/`check` aliases, masked `compare`, and local/remote `merge` conflict resolution) | 115 pass + 1 Windows-only skip |
| CLI cross-build | `cd cli && make cross` | Static `CGO_ENABLED=0` builds for linux/darwin/windows × amd64/arm64 | pass |
| CI workflow | `.github/workflows/ci.yml` | Runs all of the above + Compose config validation + `kubectl kustomize deploy/k8s` | defined |

Total backend tests: **43** (20 unit + 17 integration + 6 OAuth integration). No test relies on a live external service other than Docker for Testcontainers; OAuth tests use a local mock Google/GitHub HTTP provider and Vault provider tests use an in-process mock implementing the Vault Transit HTTP API. Unit tests mirror the feature packages (`variables/support`, `secrets/config`, `secrets/provider`, `integrations/support`, `auth/security`); `NexoraIntegrationTest`, `VaultProviderIntegrationTest`, and `OAuthIntegrationTest` exercise the full Spring MVC + Security + JPA stack. The backend builds with the Gradle wrapper (Spring Boot 4.2, Java 25) and follows feature-first MVC layering (`controller` → `service` interface → `service/impl` implementation).

### Backend integration flows (`NexoraIntegrationTest`)

1. **`authenticationSessionsAndCsrf`** — registration, session cookie attributes, hashed session storage, CSRF rejection without header, security headers, invalid login + audit persistence, password reset single-use + session revocation, new login, logout revocation, unauthenticated error envelope.
2. **`authorizationInvitationsSecretVisibilityAndAudit`** — invitations (public preview, invite registration), cross-org IDOR → 404, non-member project invisibility, project membership roles, secret plaintext never persisted (byte-level DB check), no secret values in audit/variable_versions/list responses, masked list response, developer reveal allowed, viewer reveal/write denied, admin secret-reveal notifications, audit permissions vs project activity, restricted environment invisible until explicit grant, env policy change + explicit reveal grants, access overview scoping, membership removal invalidating project/env access.
3. **`projectsStartEmptyAndEveryProjectMemberCanCreateEnvironments`** — new projects have zero environments; non-members cannot add environments; developers and viewers can create environments; restricted-environment creator gets access; environments can be added/removed including the last one.
4. **`variableLifecycleVersionsRollbackCompareAndCopy`** — key/value validation, duplicate key 409, numeric/boolean/JSON/URL validation, update + rotate, same-value rotation rejection, `.env` import with comments/escapes/multiline/export, duplicate key import 422, type-mismatch import 422, masked vs full export, version list/detail masking, variable history masking, rollback restoring old secret values as a new version, roll-forward, compare missing detection & secret masking, copy merge/replace, viewer restrictions.
4b. **`versionComparisonShowsOldAndNewValuesWithSecretsMasked`** — compare arbitrary snapshots old→new: changed config values, rotated secret values marked changed but never returned, unchanged secrets compared server-side, added/removed keys, same-version 422, missing version 404, cross-org 404.
5. **`synchronizationOptimisticConcurrencyTokensAndScopes`** — CLI login token, token-only endpoint restrictions, ETag pull + 304 empty body, hash-only plan, version conflict 409 with details after concurrent writer, minimal apply (upserts + deletes only), automatic secret classification for new keys, old ETag invalidation, second stale writer rejected, project/environment token binding (403 mismatch, 403 scope), immediate revoke, CLI logout revocation.
6. **`mfaTotpRecoveryAndCliLogin`** — TOTP setup secret/QR URI, invalid confirm rejected, real TOTP confirm, recovery codes generated once, login MFA_REQUIRED/INVALID_MFA_CODE paths, TOTP login, recovery-code single use, CLI login MFA enforcement, disable MFA with password + factor, session listing & revoke-others.
7. **`dekRotationRewrapsAndKeepsSecretsReadable`** — security overview counts and no key material, non-admin blocked, DEK rotation re-encrypts live secrets + snapshots, ciphertext changed, old DEK retired, all references moved to new DEK, reveal still works after rotation, rollback restores snapshot after rotation and re-encrypts with the new DEK, idempotent KEK re-wrap counts, key history two DEKs.
8. **`signedWebhookDeliveryNeverLeaksSecrets`** — signing secret returned once + stored encrypted, `environment.updated` delivery with HMAC-SHA256 signature match, payload excludes values, `secret.revealed` delivery without value, `webhook.test`, delivery history SUCCESS/response 200, cross-org webhook management blocked, disable + delete.
9. **`mfaKekRewrapQueryIsScopedToOrganization`** — legacy-KEK MFA rewrap candidates are limited to members of the organization being re-wrapped; another organization's user is never returned.
10. **`secretWritesWithoutRevealAreBlockedAndMetadataStillWorks`** — a write-only developer cannot downgrade, overwrite, rename, rotate, import over, roll back, or copy over secrets (403 `SECRET_REVEAL_FORBIDDEN`); metadata-only edits succeed without decrypting or rewriting ciphertext; explicit reveal grant restores intentional access.
11. **`environmentPoliciesDefaultSecurelyAndExplicitRevealIsGuarded`** — PRODUCTION/CUSTOM default to `RESTRICTED` + `EXPLICIT`, DEVELOPMENT defaults to `OPEN` + `DEVELOPERS`, explicit access override on STAGING reveals only via explicit grants; per-member reveal is rejected outside `EXPLICIT` and switching away from `EXPLICIT` clears existing reveal flags.
12. **`passwordResetAndChangeRevokeAllApiTokens`** — password reset and password change both revoke service/CLI API tokens immediately (bearer call flips 200 → 401); reset token single-use remains enforced.
13. **`cliTokensCanListSyncAndCompareButNotManage`** — a project-bound `sync:read` token lists accessible projects/environments, compares two environments with config values and masked secrets, and checks sync status; management endpoints stay `TOKEN_NOT_ALLOWED`; `sync:write`-only tokens cannot compare; environment-bound tokens cannot compare a different environment; same-environment compare is rejected.

### Vault Transit provider integration flows (`VaultProviderIntegrationTest`)

1. **`vaultTransitWrapsDeksAndMfaSecretsEndToEnd`** — starts with `NEXORA_KEY_PROVIDER=vault` and no local master key; creating a secret wraps the org DEK via Vault (`kek_key_id=vault:nexora-kek`, empty wrap nonce) while secret ciphertext remains AES-256-GCM; reveal works; security overview returns `keyProvider=vault` and ids only (no secret value or Vault token); DEK rotation wraps a new DEK via Vault and leaves zero non-Vault DEK rows; idempotent re-wrap reports both DEKs current; direct MFA encryption uses Vault Transit, rejects wrong AAD, and decrypts with the right AAD.
2. **`migratesLegacyLocalDeksAndMfaSecretsToVaultByRewrapping`** — seeds an ACTIVE DEK wrapped by legacy local `mk-1` and a legacy local-wrapped MFA secret while provider is `vault` with the legacy key configured; pre-migration secret writes/reveals work through `CompositeKeyProvider`; `POST .../security/rewrap-deks` re-wraps the DEK and MFA secret to `vault:nexora-kek` (counts `deksRewrapped=1`, `mfaSecretsRewrapped=1`), leaves secret ciphertext readable and unchanged, and DEK rotation continues on Vault.
3. **`vaultKeyVersionRotationRewrapsDeksAndMfaSecrets`** — after advancing the mock Vault Transit latest key version from 1 to 2, the re-wrap endpoint refreshes key metadata, re-wraps v1 DEK and MFA ciphertext to `vault:v2:`, counts them, and a second pass reports zero work; reveal and MFA decrypt still succeed.

### CLI test coverage (116 tests)

- `.env` parser: quotes (single/double), escape sequences, unicode, multiline, comments/inline comments, `export`, empty values, CRLF/BOM, duplicates, malformed line numbers without leaking content, size limits.
- Formatter round-trip, hashing conventions, example-file generation, atomic write and permissions (`0600` for `.env`, project config modes).
- Local baseline/dirty detection, ETag/304 behavior, pull refuses to overwrite dirty files, force pull, missing remote/new environment materialization after switching.
- Push planning (hash-only) and apply (only changed values), conflict handling (409), delete confirmation (TTY and non-TTY `--yes`), dry-run, init with existing `.env` left untouched, `.gitignore` protection, env switching, account/org/project selection, run target resolution and exit-code propagation.
- API client: error envelope parsing, TLS verification stays enabled, request shapes omit `isSecret`/metadata for existing keys, auth headers, timeouts.
- In-process CLI command tests for login/MFA, logout, whoami, projects, init, status, diff, pull, push, env, run.

## 2. Manual / browser end-to-end verification (Playwright + Chrome)

During development, a Playwright script drove the real dashboard at `1440×960` (plus the in-app Chromium browser at ~1000 px) against the live backend + PostgreSQL stack. Verified flows (all passed after correcting test-script locators/config):

- Register a brand-new organization through the UI; empty-dashboard onboarding; create a project (starts with no environments) and add environments from the project overview.
- Environment variables: add variable, `.env` import with automatic secret classification, edit non-secret value, rotate secret, reveal (auto-hide timer), view variable history, export file (secret blank verified by reading downloaded file), delete with alert-dialog confirmation; version count/current version updates after each change.
- Environment access dialog: open, save EXPLICIT → DEVELOPERS policy round trip, explicit member rows render effective role/reveal state.
- Compare page: selectors, summary cards, copy base → target flow, compare result refreshed; missing-variable banner clears after copy.
- History page: populated version list, selecting versions, deleted/added changes; rollback API path verified by integration tests.
- API tokens: create scoped token bound to project/environment, token displayed once, revoke confirmation; list status updates.
- Team: invite link creation banner, cancel pending invitation; **fresh browser context** opens invite link → “You've been invited” → “Create an account to join” → registration with invite → joins existing organization; developer with no projects sees the no-projects state (not admin data).
- Security: Rotate DEK confirmation → success banner; updated key counts; KMS overview renders; rewrap endpoint verified by integration test.
- Personal settings: profile, password form validation, MFA setup dialog with QR code, active sessions list.
- Light/dark theme toggle persisted; mobile-width layout (in-app browser) checked on the secrets overview, projects, project overview, environment variables, and login.
- No console errors in authenticated flows; unauthenticated public pages log one expected `401` from the `/auth/me` session probe.
- Whole-UI pass against the production containers (1440×950 light/dark plus 390×844 mobile): all 18 authenticated pages had zero visible native selects/date inputs, all forms used `noValidate`, no horizontal page overflow, and no console errors; custom Radix Select, team invite dialog, token dialog input sizing, secret masking + reveal, and trimmed copy were verified. Sending spoofed `X-Forwarded-For` / `X-Real-IP` headers through the Next.js proxy was ignored and the audit log recorded only the proxy address.
- App container consistency pass (production containers): all 13 primary dashboard pages shared identical container bounds at 1440px (`left 268 → right 1408`, width 1140) and at 1920px (`left 470 → right 1686`, width 1216); mobile pages had no horizontal overflow and Security, CLI, Personal settings, Organization, and Project settings were visually reviewed after removing per-page width caps.
- CLI merge live pass (production containers): created local-only keys and merged into an empty remote (v0 → v1), uploaded a conflicting local value from a second working copy (v2), then resolved a local/remote conflict in the first copy with `nexora merge --prefer-local` (v3); `.env`, baseline, and remote ended in sync and secret values never appeared in output.
- CLI page pass (production containers, light/dark + 390×844 mobile): `/app/cli` is in the Operations sidebar, renders copyable install/login/token/command blocks with the live dashboard origin, switches between macOS/Linux and Windows install instructions, links to API Tokens (and API Tokens links back to CLI setup), has zero horizontal overflow/native controls, and shows no console errors. `make build` from a fresh checkout without `cli/bin` creates the directory and builds `bin/nexora`.
- Vault Transit smoke test against a real `hashicorp/vault:1.18` dev server with a scoped policy token and an isolated temporary PostgreSQL database/backend (no real local data touched): `NEXORA_KEY_PROVIDER=vault` startup validation succeeded (`provider=vault activeMasterKeyId=vault:nexora-kek`); a secret was created and revealed through a Vault-wrapped DEK; security overview returned `keyProvider=vault` and ids only; `vault write -f transit/keys/nexora-kek/rotate` followed by `POST .../security/rewrap-deks` detected version 2, re-wrapped the DEK (`deksRewrapped=1`, ciphertext prefix `vault:v2:`), was idempotent on a second pass (`deksRewrapped=0`), and reveal still worked after rotation. The temporary database/container/backend were removed afterward.
- Environment policy UI pass (production containers): the redesigned new-environment dialog uses selectable Open/Restricted and Developers/Admins/Explicit cards with inline explanations, opens with secure `CUSTOM` → Restricted + Explicit selected, auto-switches recommended cards when Type changes (Development → Open + Developers, Production → Restricted + Explicit), shows an Apply action and warning on manual downgrade, and creates environments with the expected policy. The Access & secret policy dialog updates reveal controls dynamically when policy is saved (switches enabled only under Explicit, disabled under Developers/Admins). A write-only project developer sees secret material locked in the edit dialog, cannot rotate, and can still edit metadata.
- Live CLI pass (production containers): a newly created project started with no environments; after adding Development (`OPEN` + `DEVELOPERS`) and Production (`RESTRICTED` + `ADMINS`), a project-bound `sync:read` API token with `NEXORA_API_URL` set to the dashboard origin listed the project and both environments via `nexora list`, and `nexora compare --project <id> --from development --to production` displayed changed config values plus `••••••••` masks and `only target` rows without leaking secret values.

**Production containers:** the full Docker Compose stack (`postgres:17-alpine`, backend image on the `prod` profile with ECS JSON logs, dashboard standalone image served on port 3100) was built and started, all three health checks reached `healthy`, and a Playwright run against the production containers verified: root login redirect, login, direct `/app` reload, creating a project and environment variable, and revealing the secret after re-reading it from PostgreSQL. This run also caught and fixed a real production-only issue: using `/app` as the frontend Docker `WORKDIR` triggered a Next.js/webpack module-ID collision between `app/layout.tsx` and `app/app/layout.tsx` (SSR rendered the dashboard shell for every route). The runtime workdir is now `/web`; additionally, auth/theme hooks fall back safely during SSR and all `/app` routes are dynamic (`force-dynamic`) so authenticated shells are never statically prerendered.

Screenshots captured from these runs are in `docs/screenshots/`. Browser automation scripts were verification tooling and are not part of the CI test suite; see §4 for gaps.

## 3. Security test map

| Requirement | Where verified |
|---|---|
| Passwords not logged/plaintext | BCrypt hashes only; auth tests; log review |
| Session tokens hashed, cookies hardened | Integration flow 1; `Set-Cookie` assertions (`HttpOnly`, `SameSite=Strict`) |
| CSRF enforced on cookie mutations | Flow 1 (missing header → 403 `CSRF_INVALID`); all helper mutations send header |
| API tokens cannot access management APIs | Flow 4 (`TOKEN_NOT_ALLOWED`) |
| Token scopes + bindings + immediate revocation | Flow 4 |
| RBAC & IDOR | Flow 2 (cross-org 404, non-member 404, viewer restrictions, restricted environment hidden) |
| Secret values never in DB plaintext | Flow 2 byte-level check of `plain_value`/ciphertext; no plaintext in audit or variable_versions SQL checks |
| Secret values never in API list/history/compare/plan | Flows 2, 3, 4, 6, 7 string assertions |
| Reveal permission + audit + notification + webhook | Flows 2, 7 |
| Webhook signatures and no-values payload | Flow 7 HMAC recomputation and payload assertions |
| Dek re-encryption correctness | Flow 6 (live + snapshots + rollback + retired status + zero stale references) |
| KEK never returned/logged | Crypto/key-provider tests + DTO inspection; logs checked manually (ids only) |
| Vault Transit raw KEK stays in Vault, AAD binding, DEK/MFA wrap-unwrap, migration, key-version rotation | `VaultProviderIntegrationTest` flows 1–3; `VaultTransitKeyProviderTest` |
| OAuth state HMAC key separated from remote KEK | `StateSigningKeyTest` (explicit key required for `vault`, even with legacy local key present) |
| Rate limiting | `RateLimitFilterTest` (auth window, Retry-After, 429 envelope, per-IP isolation, spoofed `X-Forwarded-For` leftmost entries ignored and public peers cannot spoof) |
| Input validation | Flows 3/4 (key regex, formats, duplicates, limits); Bean Validation |
| Sync conflict prevention | Flow 4 (stale base → 409, both writers serialized via row lock) |
| Pull doesn't leak values on 304 or without permission | Flow 4, ETag tests; CLI tests |
| Write-only members cannot read or downgrade secrets | Flow 10 (downgrade/value/key/rotate/import/rollback/copy over secrets blocked; metadata edits leave ciphertext unchanged) |
| Secure policy defaults and explicit-reveal guard | Flow 11 + frontend policy dialog browser pass |
| Password reset/change revokes all API tokens | Flow 12 |
| OAuth cannot bypass local MFA | `OAuthIntegrationTest.googleOAuthLinksExistingLocalAccountByVerifiedEmail` (MFA-enabled account → `oauthError=mfa_required`) |
| Webhook SSRF ranges | `WebhookUrlValidatorTest` (CGNAT, documentation, reserved, IPv6 NAT64/6to4/ULA blocked by default) |

## 4. Known test gaps / next steps

- No committed automated browser E2E suite in CI (manual Playwright runs only). Add Playwright tests under `frontend/e2e/` with a seeded test account when the frontend grows.
- No committed load test beyond `scripts/benchmark.mjs` (single-host synthetic). Run k6/vegeta against staging for sustained concurrency and soak tests.
- KEK migration/rotation is verified end-to-end against an in-process mock Vault in CI (local → Vault Transit migration with DEK + MFA, Vault key-version rotation, idempotent re-wrap) and was manually smoke-tested against a single-node `hashicorp/vault:1.18` dev server (scoped policy token, create/reveal, rotate + rewrap, second pass). A local→local two-key rotation still relies on keyring unit tests plus the re-wrap path. Exercise a production-like Vault/OpenBao staging drill (TLS/custom CA, HA, unseal/auto-unseal, snapshot restore, `NEXORA_VAULT_TOKEN_FILE` with a short-lived token, key-name migration) before production use; runbooks are in `operations.md` §5.2.
- Frontend has no unit/component test runner configured; logic is thin and verified through typecheck/lint/build + browser flows.
- Email delivery/SMTP adapter is not implemented; `forgot-password` is verified through the dev-only link exposure and integration test.
- Dependency vulnerability scanning and container image scanning are recommended CI additions (Dependabot/Renovate + Trivy/Grype) and were not run in this environment.
