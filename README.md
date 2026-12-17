<p align="center">
  <img src="docs/brand/nexora-logo.png" alt="Nexora" width="560" />
</p>

<h1 align="center">Nexora</h1>

<p align="center"><strong>Create once. Manage centrally. Synchronize everywhere.</strong></p>

Nexora is a self-hosted environment configuration and secrets management platform for engineering teams. It replaces scattered `.env` files and chat-pasted credentials with one encrypted, versioned, permissioned source of truth — while developers keep their local `.env` workflow and CI pipelines pull values safely at deploy time.

Built as a focused three-language monorepo: **Java 25 / Spring Boot 4.2 / Gradle** backend, **Next.js + TypeScript** dashboard, and a **Go + Cobra** cross-platform CLI. PostgreSQL is the only required stateful dependency.

![Nexora secrets overview](docs/screenshots/dashboard-dark.png)

---

## What it does

- **Central environment variables** across Development, Staging, Production, Testing, or custom environments with descriptions, tags, value types, tags, and rotation reminders.
- **Real secret protection** — AES-256-GCM envelope encryption with per-organization data keys (DEKs) wrapped by a configurable master key (KEK). The KEK can stay in a local env var/mounted file or in **HashiCorp Vault / OpenBao Transit**, and administrators can connect Vault directly from **Security → Vault connection** in the dashboard or use the default standalone mode. Secret plaintext is never stored in PostgreSQL. Masked by default; reveal is a separate, audited permission.
- **Versioning and rollback** — every change creates an immutable snapshot + per-variable change records under a row lock. Roll back to any version as a new version; historical secret values stay masked in version views.
- **Fast, conflict-safe sync** — `nexora list`, `status`/`check`, `pull`, `push`, `diff`, `merge`, `compare`, `env`, `run`. ETag/304 pulls skip unchanged data; pushes send a hash-only plan first, then upload only changed values. `merge` reconciles local `.env` with remote environments and resolves conflicts without deleting keys. Concurrent edits are rejected with `409 VERSION_CONFLICT` instead of overwriting. CLI/API tokens can list, sync, and compare while management endpoints remain session-only.
- **Live collaboration** — server-sent events refresh open environments, version lists, and notification badges in real time (including across backend replicas via PostgreSQL LISTEN/NOTIFY). Stale UI edits send their opened environment version and get a clear conflict instead of silently overwriting newer changes.
- **Team collaboration** — organizations, invitations, project memberships, org roles (`OWNER`, `ADMIN`, `DEVELOPER`, `VIEWER`), project roles (`ADMIN`, `DEVELOPER`, `VIEWER`), and per-environment access and reveal policies.
- **Governance** — append-only audit log (auth, reveals, exports, sync pulls/pushes, changes, key rotations), in-app notifications, secret-reveal/export alerts, signed webhooks with SSRF guardrails.
- **CI/CD ready** — scoped, expiring, revocable API tokens, `nexora run --env production -- <command>` injection without writing `.env`, documented GitHub Actions / GitLab / Jenkins / Docker / Kubernetes / Argo CD recipes.
- **Auth & security** — Google and GitHub OAuth 2.0 sign-in (authorization code + state cookie + PKCE for Google, verified email required), with local accounts kept as a configurable fallback (`NEXORA_AUTH_LOCAL_ENABLED`). BCrypt(12), opaque hashed sessions with HttpOnly/SameSite=Strict cookies, CSRF protection, optional TOTP MFA with recovery codes for local accounts, password reset, session management, rate limiting, security headers, strict validation, permission checks on every endpoint.
- **Operations-minded** — health probes, optional Prometheus metrics, Flyway migrations, transactional DEK rotation, documented KEK re-wrap and backup/restore runbooks, Dockerfiles, Docker Compose, Kubernetes manifests, CI pipeline.

Non-negotiable scope: **the first working deployment requires only Nexora + PostgreSQL**. No Redis, Keycloak, Kafka, SMTP, or monitoring stack is required. HashiCorp Vault / OpenBao is optional and only needed when you choose Vault Transit as the KEK provider; external OIDC, cloud KMS, Redis, and email are optional future adapters.

---

## Architecture

```mermaid
flowchart LR
    Dev[Developer browser] -->|HTTPS| FE[Next.js dashboard<br/>UI + /api/v1 proxy]
    CLI[Go nexora CLI] -->|HTTPS + scoped token| API[Spring Boot modular monolith<br/>Java 25]
    CI[CI/CD runners] -->|nexora run| API
    FE -->|internal HTTP| API
    API -->|JDBC / TLS| PG[(PostgreSQL 17)]
    API -->|DEK wrap / unwrap| KEK[Master key (KEK)<br/>env/file or Vault Transit]
```

- **Backend** (`backend/`): Gradle-built Spring Boot 4.2 modular monolith with feature packages (`auth`, `organization`, `projects`, `environments`, `variables`, `secrets`, `synchronization`, `versioning`, `audit`, `notifications`, `integrations`, `tokens`, `dashboard`, `access`, `common`). Each feature follows MVC boundaries (`controller`, `dto`, `entity`, `repository`, `service` interfaces, and `service/impl` implementations). Spring Data JPA with projections/batched aggregates (no N+1 hot paths), pessimistic environment locks for versioned writes, repeatable-read snapshots for consistent pulls.
- **Dashboard** (`frontend/`): Next.js App Router, TypeScript strict mode, Tailwind CSS, shadcn-style Radix UI primitives, Lucide icons, Framer Motion, React Hook Form + Zod, TanStack Query, Recharts. Runtime same-origin API proxy at `app/api/v1/[...path]/route.ts`.
- **CLI** (`cli/`): Go + Cobra, single static binary for Linux/macOS/Windows (amd64/arm64). Local `.env` parsing, hashing, diffing, `.env.example` generation, atomic `0600` file writes. Zero secret values ever printed.
- **Database**: PostgreSQL 17 managed exclusively by Flyway migrations (`V1__init.sql`), UUID primary keys, full constraints/indexes.

Deep dives: [Architecture](docs/architecture.md) · [Security & trust model](docs/security.md) · [Database design](docs/database.md) · [API reference](docs/api.md) · [CLI guide](docs/cli.md) · [ADRs](docs/adr/).

---

## Screenshots

| Dashboard (dark) | Environment variables |
|---|---|
| ![Dashboard](docs/screenshots/dashboard-dark.png) | ![Environment variables](docs/screenshots/environment-variables.png) |

| Environment comparison | Version history |
|---|---|
| ![Compare](docs/screenshots/compare.png) | ![History](docs/screenshots/version-history.png) |

| Security & key management | Dashboard (light) |
|---|---|
| ![Security](docs/screenshots/security.png) | ![Dashboard light](docs/screenshots/dashboard-light.png) |

More in [`docs/screenshots/`](docs/screenshots/).

---

## Quick start (Docker Compose)

Prerequisites: Docker with Compose v2, `openssl`, `curl`. Optional for local non-Docker work: Java 25, Gradle 9.9+ (wrapper included), Node 22+, Go 1.24+.

```bash
git clone <your-repo> nexora && cd nexora
cp .env.example .env

# Generate strong values and place them into .env:
openssl rand -base64 32     # NEXORA_MASTER_KEY (exactly 32 bytes, base64)
openssl rand -base64 24     # POSTGRES_PASSWORD
chmod 600 .env

# .env.example defaults are production-safe. For local evaluation you may opt in:
#   NEXORA_COOKIE_SECURE=false
#   NEXORA_APP_URL=http://localhost:3000
#   FRONTEND_PORT=3000
#   NEXORA_EXPOSE_RESET_TOKEN=true
#   NEXORA_WEBHOOKS_ALLOW_HTTP=true
#   NEXORA_WEBHOOKS_ALLOW_PRIVATE_TARGETS=true
#   NEXORA_AUTH_LOCAL_ENABLED=true
#   NEXORA_GOOGLE_CLIENT_ID=... / NEXORA_GOOGLE_CLIENT_SECRET=...   (optional)
#   NEXORA_GITHUB_CLIENT_ID=... / NEXORA_GITHUB_CLIENT_SECRET=...   (optional)

docker compose up -d --build
docker compose ps
curl -fsS http://localhost:8080/actuator/health/readiness
```

Compose binds the backend and PostgreSQL ports to `127.0.0.1` so only the dashboard is reachable from other machines; use the dashboard origin for CLI/API traffic. Open **http://localhost:3000** (or your `FRONTEND_PORT`), click **Create an account**, and create your organization. The first user becomes its `OWNER`. There is no default admin account or password.

### Vault Transit KEK (optional)

To keep root key material out of Nexora, use HashiCorp Vault or OpenBao Transit. Nexora calls Transit `encrypt`/`decrypt` to wrap and unwrap each organization's DEKs and MFA secrets; AES-256-GCM data encryption is unchanged.

**Easiest path — connect from the dashboard (no Vault env vars):** leave `NEXORA_KEY_PROVIDER=auto` (default) and `NEXORA_MASTER_KEY` empty, start the stack, create your account, then open **Security → Vault connection**, enter the Vault address/key name/token (and optional CA PEM), and click **Connect Vault**. Nexora validates the token and Transit key with a wrap/unwrap self-test, encrypts secrets with Vault immediately, and saves the connection on the persistent backend data volume (`/data`, mode 0600). The token is never returned by the API. `local` and `vault` env values are also supported; explicit env providers are read-only in the UI.

```bash
# In Vault / OpenBao (example; use a least-privilege token policy, not root)
vault secrets enable transit          # if not already enabled
vault write -f transit/keys/nexora-kek
openssl rand -base64 32               # NEXORA_STATE_SIGNING_KEY (only needed with env-managed vault)
```

For local **Docker Compose** development, a persistent Vault service is included under the optional `vault` profile:

```bash
scripts/vault-local.sh setup   # starts Vault, initializes/unseals, creates Transit key + scoped policy/token, updates local .env
docker compose up -d           # COMPOSE_PROFILES=vault in local .env starts Vault + app
scripts/vault-local.sh unseal  # run after a Docker/Vault restart (sealed state)
```

The helper stores the unseal key/root token and scoped token only in git-ignored `.vault-dev/` (0600) and never prints secrets. It uses HTTP on loopback and a long-lived token for local convenience only; production deployments must use a TLS-enabled external/managed Vault or OpenBao cluster.

Existing local-wrapped DEKs remain readable while the legacy local `NEXORA_MASTER_KEY(S)` stays configured; after connecting Vault (from UI or env), run **Security → Re-wrap DEKs** for each organization, verify, then remove the local key. Full policy, TLS, migration, and rotation runbooks are in [docs/deployment.md](docs/deployment.md#42-vault-transit-kek-recommended-for-enterprise) and [docs/operations.md](docs/operations.md#522-vault--openbao-transit-kek-nexora_key_providervault).

### Google and GitHub sign-in (optional)

1. Create an OAuth client in Google Cloud (Web application) and/or a GitHub OAuth App.
2. Add the callback URL (must match `NEXORA_APP_URL` exactly):
   - Google: `http://localhost:3000/api/v1/auth/oauth2/callback/google` (production: `https://your-domain/api/v1/auth/oauth2/callback/google`)
   - GitHub: `http://localhost:3000/api/v1/auth/oauth2/callback/github`
3. Put the credentials in `.env`:
   ```dotenv
   NEXORA_GOOGLE_CLIENT_ID=...
   NEXORA_GOOGLE_CLIENT_SECRET=...
   NEXORA_GITHUB_CLIENT_ID=...
   NEXORA_GITHUB_CLIENT_SECRET=...
   ```
4. Restart the backend. **Continue with Google** / **Continue with GitHub** buttons appear automatically. New OAuth users are created on first sign-in (matching a verified Google email or a verified GitHub email); existing local accounts are linked automatically when the verified email matches.
5. To make the deployment **social-only**, set `NEXORA_AUTH_LOCAL_ENABLED=false`; this hides the email/password form and disables local register/login/password-reset/MFA endpoints. CLI users then authenticate with scoped `NEXORA_TOKEN` API tokens created in the dashboard.

### Build and use the CLI

```bash
cd cli
make build                      # bin/nexora (host platform)
# or: make cross                # dist/ static binaries: linux/darwin/windows × amd64/arm64

./bin/nexora login --api-url http://localhost:8080
./bin/nexora list
./bin/nexora compare --project dric --from staging --to production
./bin/nexora init --project payments-api --env development
./bin/nexora pull
./bin/nexora diff
./bin/nexora push --message "First CLI push"
./bin/nexora status
./bin/nexora env staging
./bin/nexora run --env staging -- npm run build
```

The dashboard also has a **CLI** page (sidebar → CLI) with copyable install, sign-in, API-token, and common command snippets using your current Nexora URL.

`nexora init` writes `.nexora.json` (non-secret metadata, safe to commit), protects `.env` via `.gitignore` inside a git work tree, pulls the environment only when no local `.env` exists, and never overwrites an existing `.env` unless explicitly forced. See [docs/cli.md](docs/cli.md) for the full command reference, sync protocol, conflict resolution, and exit codes.

### Local development without Docker Compose

```bash
# 1. PostgreSQL only
docker compose up -d postgres

# 2. Backend
cd backend
set -a; source ../.env; set +a
export NEXORA_DB_URL="jdbc:postgresql://localhost:${POSTGRES_PORT}/${POSTGRES_DB}"
./gradlew bootRun

# 3. Dashboard (another terminal)
cd frontend
npm ci
BACKEND_URL=http://localhost:8080 npm run dev -- -p 3000
```

Set `NEXORA_APP_URL` to the dashboard origin you actually open (needed for invitation and reset links).

---

## Using Nexora

### Roles and access

| Org role | Capabilities |
|---|---|
| `OWNER` | Everything, including owners, organization settings, security/key operations, project deletion. |
| `ADMIN` | Manage members, invitations, projects, access policies, tokens, webhooks, audit logs, key rotation. Implicit project `ADMIN` on all projects. |
| `DEVELOPER` | Create projects (becomes project `ADMIN`), add environments to projects they belong to, manage variables in accessible environments, reveal secrets where policy allows. Sees only projects they belong to. |
| `VIEWER` | Read-only access to open environments in projects they belong to. Can never reveal secrets or write. |

Each environment has:
- **Access mode**: `OPEN` (all project members read; developers/admins write) or `RESTRICTED` (project admins + explicit grants only).
- **Reveal policy**: `DEVELOPERS` (effective env developers + admins), `ADMINS` (admins only), or `EXPLICIT` (project admins + explicitly granted members with reveal permission).
- **Secure type-aware presets**: `PRODUCTION`, `STAGING`, and `CUSTOM` default to `RESTRICTED` + `EXPLICIT`; `DEVELOPMENT` and `TESTING` default to `OPEN` + `DEVELOPERS`. The New environment dialog applies the recommended preset as you change Type, lets you override it, and warns when a sensitive environment is less strict than recommended. Per-member reveal switches only apply under `EXPLICIT`, and switching away from `EXPLICIT` clears those flags.

New projects start with no environments. Any project member can add environments or remove them; each environment's access mode and reveal policy control who can read, write, and reveal secrets. A developer who creates a restricted environment receives an explicit developer grant without reveal access. Organization admins always have full access. Project viewers can never receive developer or reveal access through environment grants. Members with write but no reveal can edit secret metadata only; changing secret material, rotating, rolling back to snapshots with secrets, importing over secrets, or copying over secrets requires reveal permission.

### Secret visibility

- List, history, audit, comparison, notification, and webhook responses never contain secret values.
- **Reveal** is a separate call (`POST …/variables/{id}/reveal`), requires the reveal capability, auto-hides in the UI after 60 seconds, writes `SECRET_REVEALED` audit metadata, notifies admins, and emits a value-free `secret.revealed` webhook.
- **Exports** omit secret values unless explicitly requested with reveal permission; full exports are audited and notified.
- **Version history** shows secret changes as masked flags only. Rollback decrypts snapshots only inside the backend and re-encrypts under the active key.
- **Push** requires write + reveal capability because hash planning would otherwise be a comparison oracle over secret values.

### Synchronization protocol

1. `nexora push` parses/validates `.env` locally and hashes each value locally.
2. `POST /sync/environments/{id}/plan` sends `{baseVersion, [{key, sha256(value)}]}` — no values. The server returns `added`, `modified`, `deleted`, `unchanged`, and whether `baseVersion` is stale. This never returns server values.
3. On `conflict: true`, the CLI refuses and tells the developer to `status`/`diff`/`pull --force` and retry. Nothing is overwritten.
4. Deletions require interactive confirmation or `--yes`.
5. `POST /sync/environments/{id}/apply` sends only changed values + deleted keys. The server locks the environment row, re-checks `baseVersion`, applies everything atomically, increments the version, snapshots the full environment, writes audit/notifications/webhooks. Stale writers receive `409 VERSION_CONFLICT` with details.

`nexora pull` sends `If-None-Match`; unchanged environments return `304` with no body. Local un-synced changes cause pull to refuse unless `--force` is given.

### Encryption and keys

- **KEK (master key)**: 256-bit, provided through a runtime `KeyProvider`. `auto` (default) can load a Vault connection saved from the Security UI (persisted in the backend data directory, never in PostgreSQL), otherwise uses Vault env vars, then a local env/file keyring, or starts in setup mode so a fresh deployment can be connected in the UI. Explicit `local` uses `NEXORA_MASTER_KEY(S)` / `*_FILE`; explicit `vault` uses **HashiCorp Vault or OpenBao Transit** so raw KEK bytes never enter Nexora. Never in PostgreSQL, source control, logs, frontend/CLI secrets, or API responses. Supports local rotation, Vault Transit key rotation, and migration.
- **DEK**: 256-bit random per organization, stored only wrapped (`AES-256-GCM` locally, or Vault Transit decryptable ciphertext) in `data_encryption_keys`. Unwrapped DEKs are cached in memory for 10 minutes and zeroed on eviction.
- **Secret encryption**: AES-256-GCM, random 96-bit nonce, AAD `nexora:v1:{orgId}:{purpose}:{logicalKey}` so ciphertext cannot be transplanted across tenants/names/purposes. MFA TOTP secrets use the KEK provider directly via an AAD-bound wrap because they are not org-scoped.
- **DEK rotation** (`POST /organizations/{id}/security/rotate-dek` or Security page) creates a new active DEK and re-encrypts live secrets, historical snapshots, and webhook signing secrets in one transaction.
- **KEK rotation / migration** is documented in [docs/operations.md](docs/operations.md) §5.2: local keyring rotation (add key → activate → restart → re-wrap DEKs per org → verify → retire old key) or local → Vault Transit migration (keep the legacy local key readable while re-wrapping, then remove it after verification). Vault Transit key versions are rotated in Vault and re-wrapped with the same `rewrap-deks` endpoint.

**Honest trust model:** Nexora is **not zero-knowledge**. The backend decrypts values in memory for authorized operations. A database-only compromise exposes ciphertext, wrapped DEKs, metadata, and non-secret config — not secret values while the KEK remains protected. A backend-host or KEK compromise exposes secrets; with Vault Transit, the backend holds no raw KEK bytes but can still call Vault while its token is valid. Read [docs/security.md](docs/security.md) for the complete analysis.

### API tokens and CI/CD

- Dashboard → **API Tokens**: create `sync:read` and/or `sync:write` tokens, optionally bound to one project and environment, expiring in 1–365 days. The token is shown once and stored as a SHA-256 hash.
- API tokens can only call sync/CLI endpoints; management endpoints reject them.
- Removing a user from a project/org or revoking a token takes effect immediately.
- CI/CD examples (GitHub Actions, GitLab CI/CD, Jenkins, Docker Compose, Kubernetes CronJob, Argo CD PreSync) are in [docs/ci-cd.md](docs/ci-cd.md).

---

## Testing & verification

```bash
# Backend: 23 tests (unit + Testcontainers integration incl. mocked Google/GitHub OAuth provider)
cd backend && ./gradlew --no-daemon build

# Frontend: lint, strict typecheck, production build
cd frontend && npm ci && npm run lint && npm run typecheck && npm run build

# CLI: 109 tests + vet + static cross-compile
cd cli && go vet ./... && go test ./... -count=1 && make cross
```

All suites pass as of the last run. The integration tests exercise real HTTP security filters, Flyway migrations, JPA, encryption, RBAC/IDOR, CSRF, MFA, token scopes, offline sync conflict handling, webhook signatures, and key rotation against a real PostgreSQL 17 container. The CLI suite covers `.env` parsing, formatting, hashing, atomic writes, dirty detection, conflict handling, init/pull/push/diff/env/run, and MFA/CLI auth via fake HTTP servers. Browser flows were additionally verified end-to-end with Playwright/Chromium during development (registration, project/variable lifecycle, reveal, import/export, compare/copy, tokens, invites, webhooks, DEK rotation, theme/responsive). Details and gaps are in [docs/testing.md](docs/testing.md).

CI (`.github/workflows/ci.yml`) runs backend tests, frontend lint/typecheck/build, CLI vet/tests/cross-build, Compose config validation, and `kubectl kustomize`.

---

## Performance (measured)

Raw results: [`docs/performance-results.json`](docs/performance-results.json). Environment: Apple Silicon macOS, packaged Spring Boot backend on Java 25, PostgreSQL 17 container, single replica, localhost HTTP, dataset of 200 variables (30 secrets). See [docs/performance.md](docs/performance.md) for methodology and caveats.

| Operation | p50 | p95 | Budget (p95) |
|---|---:|---:|---:|
| List 200 variables (secrets masked/omitted) | 6.4 ms | **10.5 ms** | < 200 ms |
| Sync status | 5.2 ms | **6.0 ms** | < 100 ms |
| Full sync pull (200 vars, 30 decrypted) | 7.5 ms | **10.6 ms** | < 300 ms |
| Pull with matching ETag → 304 (no values) | 3.8 ms | **4.3 ms** | < 100 ms |
| Dashboard aggregate | 6.7 ms | **10.1 ms** | < 150 ms |
| Sync plan (200 hashes, 20 changes) | 6.1 ms | **6.8 ms** | < 350 ms |
| Sync apply (20 changed values, new snapshot) | 54.9 ms | **65.5 ms** | < 350 ms |
| 80 concurrent full pulls (8 workers × 10) | 10.9 ms | **17.0 ms** (640 req/s) | — |

Observed variance: an earlier concurrent-pull run showed p95 181 ms under DB row-lock contention on `last_synced_at`/pull audit writes; see performance.md for analysis and improvement paths. Memory after benchmark: backend JVM ~354–396 MB RSS, PostgreSQL ~97–103 MiB. CLI wall times on the 200-variable dataset: pull-304/status/diff 0.01–0.02 s, push with 1 added value 0.10 s, `run true` 0.02 s. Database: variable list query 0.28 ms (index scan), audit page 0.34 ms (index scan).

---

## Repository layout

```
.
├── backend/                  Spring Boot 4.2 / Java 25 / Gradle modular monolith (feature-first MVC, service interfaces + impl/) + Dockerfile + tests
├── frontend/                 Next.js 15 App Router + strict TypeScript dashboard + Dockerfile
├── cli/                      Go + Cobra CLI (cmd/, internal/{api,config,env,diff,sync,cli}) + Makefile + Dockerfile
├── deploy/k8s/               Namespace, ConfigMap, PostgreSQL StatefulSet, Deployments/Services, Ingress, kustomization
├── docs/                     Architecture, security, API, CLI, database, deployment, operations, CI/CD, performance, testing, ADRs, screenshots, brand assets
├── scripts/benchmark.mjs     Reproducible API latency/load benchmark
├── .github/workflows/ci.yml  CI: Gradle backend, frontend, CLI, manifest validation
├── docker-compose.yml        PostgreSQL + backend + frontend
├── .env.example              Development/evaluation configuration template (placeholders only)
└── Makefile                  up/down/test/build/cross/benchmark helpers
```

---

## Documentation index

| Document | Contents |
|---|---|
| [docs/architecture.md](docs/architecture.md) | System context, module boundaries, request lifecycle, sync model, budgets, intentional non-goals |
| [docs/security.md](docs/security.md) | Cryptographic design, trust model per compromise scenario, application security controls, rate limits, operator checklist |
| [docs/database.md](docs/database.md) | ER diagram, every table/constraint/index, snapshot rationale, concurrency, query plans, migration policy |
| [docs/api.md](docs/api.md) | Complete REST reference, auth/CSRF, error codes, request/response contracts, limits |
| [docs/cli.md](docs/cli.md) | CLI installation, commands/flags, sync protocol, config files, `.env` format, exit codes, CI usage, security |
| [docs/deployment.md](docs/deployment.md) | Docker Compose, local dev, configuration reference, master-key provisioning, production topology, Kubernetes, first-run checklist, upgrades |
| [docs/operations.md](docs/operations.md) | Health/logs/metrics, backup/restore/DR, DEK & KEK rotation runbooks, secret/token rotation, incident response, maintenance |
| [docs/ci-cd.md](docs/ci-cd.md) | GitHub Actions, GitLab CI/CD, Jenkins, Docker, Kubernetes, Argo CD recipes and hardening checklist |
| [docs/performance.md](docs/performance.md) | Measured API/CLI/DB/memory results, concurrency run, interpretation, how to reproduce |
| [docs/testing.md](docs/testing.md) | Automated suites, what each flow covers, security test map, browser verification, known gaps |
| [docs/adr/](docs/adr/) | ADR 0001 modular monolith, 0002 built-in auth/sessions, 0003 envelope encryption, 0004 versioned sync, 0005 in-process notifications/webhooks, 0006 real-time collaboration |

---

## Deliberate limitations & next steps

- **Local auth enabled by default; social sign-in optional.** Google and GitHub OAuth are built in and can be made the only sign-in method with `NEXORA_AUTH_LOCAL_ENABLED=false`; local password accounts remain the self-hosted break-glass fallback. OIDC/Keycloak federation is not included. Email delivery (SMTP) is not included: invitations are shared via one-time links, and password reset exposes a dev-only link when `NEXORA_EXPOSE_RESET_TOKEN=true`; production deployments need an email adapter or admin-assisted reset process.
- **No zero-knowledge claim.** See security docs; the server must decrypt to sync, compare, reveal, and rotate.
- **Rate limiting and DEK cache are per-process.** The modular monolith is stateless for sessions/data and scales horizontally, but strict global rate limits would need ingress limits or a distributed limiter adapter.
- **Webhook delivery is in-process after commit** with up to 3 attempts; delivery rows are durable, but a crash between commit and execution leaves a `PENDING` row for operator inspection. Retry scheduling/outbox workers are a future enhancement.
- **Secret rotation does not erase history.** Old values remain encrypted in snapshots for rollback; after a credential compromise, rotate upstream and avoid rolling back across the compromised value (details in operations.md).
- **Optional future adapters**: external KMS/Vault/HSM, OIDC/Keycloak SSO, Redis-backed rate limiting/cache, SMTP/email notifications, OAuth device-flow CLI login for social-only deployments, Helm chart, automated browser E2E suite.
- **No license file is included**; add one before redistribution.

---

## Security notes for operators

- Never commit `.env`, real master keys, tokens, or private keys. `.env.example` contains placeholders only. Local `.env` files are git-ignored.
- Set `SPRING_PROFILES_ACTIVE=prod`, `NEXORA_COOKIE_SECURE=true`, `NEXORA_EXPOSE_RESET_TOKEN=false`, `NEXORA_WEBHOOKS_ALLOW_HTTP=false`, `NEXORA_WEBHOOKS_ALLOW_PRIVATE_TARGETS=false` in production; terminate TLS in front of the dashboard only and keep the backend off the public internet.
- Back up PostgreSQL and the master key **separately** with different credentials; losing the key makes secrets unrecoverable.
- Follow the [deployment checklist](docs/deployment.md#7-first-run-checklist) and [operations runbooks](docs/operations.md).

**Nexora — create once, manage centrally, synchronize everywhere.**
