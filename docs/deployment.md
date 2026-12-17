# Deployment Guide

Nexora's first working deployment runs with **two application containers and PostgreSQL**:

| Service | Image | Port | Notes |
|---|---|---|---|
| `frontend` | `nexora/frontend` (built from `frontend/`) | 3000 | Serves the dashboard and proxies `/api/v1/*` to the backend on the internal network. |
| `backend` | `nexora/backend` (built from `backend/`) | 8080 | Spring Boot modular monolith. Not published publicly in production. |
| `postgres` | `postgres:17-alpine` (or managed PostgreSQL 17) | 5432 | The only stateful dependency. |
| CLI | `cli/` static binary or `cli/Dockerfile` image | — | Optional client; talks to the same `/api/v1` origin. |

No Redis, Vault, Keycloak, Kafka, SMTP server, or monitoring stack is required.

---

## 1. Docker Compose quick start (development / evaluation)

Prerequisites: Docker Engine/Desktop with Compose v2, `openssl`, `curl`.

```bash
git clone <your-fork> nexora && cd nexora
cp .env.example .env

# Generate a 256-bit master key (local KEK) and a database password; put them in .env
# (Or leave NEXORA_MASTER_KEY empty with NEXORA_KEY_PROVIDER=auto and connect Vault in Security.)
openssl rand -base64 32        # -> NEXORA_MASTER_KEY
openssl rand -base64 24        # -> POSTGRES_PASSWORD
chmod 600 .env
```

`.env` is git-ignored. Set at least:

```dotenv
POSTGRES_DB=nexora
POSTGRES_USER=nexora
POSTGRES_PASSWORD=<random>
POSTGRES_PORT=5436
BACKEND_PORT=8080
FRONTEND_PORT=3000
NEXORA_KEY_PROVIDER=auto
NEXORA_MASTER_KEY=<base64 of exactly 32 random bytes; leave empty to configure Vault in the Security UI>
NEXORA_MASTER_KEY_ID=mk-1
NEXORA_ACTIVE_MASTER_KEY_ID=mk-1
NEXORA_APP_URL=http://localhost:3000
NEXORA_COOKIE_SECURE=false            # false only for local HTTP
NEXORA_EXPOSE_RESET_TOKEN=true        # local convenience; ALWAYS false in production
NEXORA_WEBHOOKS_ALLOW_HTTP=true       # local convenience; false in production
NEXORA_WEBHOOKS_ALLOW_PRIVATE_TARGETS=true  # local convenience; false in production
NEXORA_METRICS_PUBLIC=false
```

Start the stack:

```bash
docker compose up -d --build
docker compose ps
curl -fsS http://localhost:8080/actuator/health/readiness
```

Open `http://localhost:3000` (or your `FRONTEND_PORT`). Click **Create an account**: the first user creates an organization and becomes its `OWNER`. There is no pre-seeded administrator and no default password.

The API origin for the CLI can be the backend (`http://localhost:8080`) or the dashboard origin (`http://localhost:3000`) because the dashboard proxies `/api/v1/*`:

```bash
cd cli && make build
./bin/nexora login --api-url http://localhost:8080
./bin/nexora init --project payments-api --env development
./bin/nexora pull
./bin/nexora push --message "First push from CLI"
./bin/nexora run --env staging -- npm run build
```

### Running services locally without containers (optional)

```bash
# 1. PostgreSQL only
docker compose up -d postgres

# 2. Backend (Java 25, Gradle wrapper)
cd backend
set -a; source ../.env; set +a
export NEXORA_DB_URL="jdbc:postgresql://localhost:${POSTGRES_PORT}/${POSTGRES_DB}"
./gradlew bootRun

# 3. Dashboard (Node 22+)
cd ../frontend
npm ci
BACKEND_URL=http://localhost:8080 npm run dev -- -p 3000   # use any free port and set NEXORA_APP_URL to match
```

For local non-Docker dev set `NEXORA_APP_URL=http://localhost:<your-frontend-port>` so invitation and password-reset links point at the right origin. Application defaults (`backend/src/main/resources/application.yml`) are development-oriented; the `prod` Spring profile (`application-prod.yml`) and explicit environment variables override sensitive defaults.

---

## 2. Configuration reference

### Backend environment variables

| Variable | Default (dev) | Production guidance |
|---|---|---|
| `NEXORA_DB_URL` | `jdbc:postgresql://localhost:5436/nexora` | JDBC URL of PostgreSQL 17. Use TLS parameters (`sslmode=verify-full` plus a CA) for remote databases. |
| `NEXORA_DB_USER` / `NEXORA_DB_PASSWORD` | `nexora` / `nexora` | Least-privilege role that owns/migrates only the `nexora` database. |
| `NEXORA_DB_POOL_SIZE` | `10` | HikariCP max pool size. Keep `replicas × pool ≤ PostgreSQL max_connections − headroom`. |
| `NEXORA_DB_SSLMODE` | `prefer` (prod profile) | `verify-full` for remote/TLS-enforced Postgres; `disable` only on a trusted local socket/network. |
| `NEXORA_KEY_PROVIDER` | `auto` | `auto` = use a Vault connection saved from the Security UI, else Vault env vars, else local env key, else UI setup mode; `local` = strict env/file keyring; `vault` = strict Vault/OpenBao Transit env config. Explicit env providers are read-only in the UI. Unknown values fail startup. |
| `NEXORA_DATA_DIR` | `./data` (`/data` in Compose) | Persistent backend data directory for UI-managed Vault settings (`key-provider.json`), generated OAuth state key, and optional Vault CA bundle. Files are 0600. Mount a persistent volume in containers; do not expose it publicly. |
| `NEXORA_MASTER_KEY` | none — required when `local` | Base64 of exactly 32 random bytes. Required for `NEXORA_KEY_PROVIDER=local`; optional local key for `auto` or legacy migration to Vault so pre-existing local-wrapped DEKs/MFA secrets remain readable. Prefer `NEXORA_MASTER_KEYS_FILE` from a mounted secret. Never commit or bake into images. |
| `NEXORA_MASTER_KEY_ID` | `mk-1` | Id of the single local master key. |
| `NEXORA_MASTER_KEYS` | — | Comma-separated `id:base64key` local keyring for KEK rotation (`mk-1:…,mk-2:…`). |
| `NEXORA_MASTER_KEYS_FILE` | — | File containing the same comma-separated local keyring. Takes precedence over `NEXORA_MASTER_KEYS` when both are set. |
| `NEXORA_MASTER_KEY_FILE` | — | File containing one base64 local master key. |
| `NEXORA_ACTIVE_MASTER_KEY_ID` | single key id | Local provider only: active id in the keyring used to wrap new/re-wrapped DEKs. |
| `NEXORA_STATE_SIGNING_KEY` | — | HMAC-SHA256 key for OAuth state cookies (base64 of exactly 32 random bytes). **Required when `NEXORA_KEY_PROVIDER=vault`**; optional for `local` (falls back to the active master key) and `auto` (auto-generated and persisted in `NEXORA_DATA_DIR` when no local master key is configured). Generate with `openssl rand -base64 32`. |
| `NEXORA_VAULT_ADDR` | — | Required when `NEXORA_KEY_PROVIDER=vault`. Vault/OpenBao base URL; use HTTPS and certificate validation in production. |
| `NEXORA_VAULT_TOKEN` / `NEXORA_VAULT_TOKEN_FILE` | — | Vault token or file containing it. Prefer `NEXORA_VAULT_TOKEN_FILE` (read per request) for short-lived Vault Agent / service-account tokens. Use a least-privilege policy, never root. |
| `NEXORA_VAULT_TRANSIT_MOUNT` | `transit` | Transit secrets engine mount path. |
| `NEXORA_VAULT_KEY_NAME` | `nexora-kek` | Transit key name; exposed as key id `vault:<name>`. Must exist before startup. |
| `NEXORA_VAULT_NAMESPACE` | — | Optional Vault Enterprise namespace header (`X-Vault-Namespace`). |
| `NEXORA_VAULT_CA_CERT_FILE` | — | Optional PEM CA bundle used to verify the Vault server certificate (one or more certificates). |
| `NEXORA_VAULT_TIMEOUT_SECONDS` | `10` | Vault HTTP request timeout, 1–120 seconds. Redirects are never followed. |
| `NEXORA_APP_URL` | `http://localhost:3000` | Public dashboard origin (used in invite/reset links, OAuth callback URLs and CORS). Must match browser origin. |
| `NEXORA_CORS_ORIGINS` | `http://localhost:3000` | Comma-separated extra allowed origins. The default same-origin proxy architecture does not need CORS. |
| `NEXORA_AUTH_LOCAL_ENABLED` | `true` | Keep `true` for local password fallback, or `false` for social-only login (hides local form; disables local register/login/reset/MFA APIs). |
| `NEXORA_GOOGLE_CLIENT_ID` / `NEXORA_GOOGLE_CLIENT_SECRET` | — | Google OAuth web client. Authorized redirect URI: `${NEXORA_APP_URL}/api/v1/auth/oauth2/callback/google`. Enables **Continue with Google** when both are set. |
| `NEXORA_GITHUB_CLIENT_ID` / `NEXORA_GITHUB_CLIENT_SECRET` | — | GitHub OAuth App. Authorization callback URL: `${NEXORA_APP_URL}/api/v1/auth/oauth2/callback/github`. Requests `read:user user:email` and requires a verified email. |
| `NEXORA_COOKIE_SECURE` | `false` | **`true` in production** (HTTPS only cookies + HSTS header). |
| `NEXORA_EXPOSE_RESET_TOKEN` | `false` | Keep `false` in production; set `true` only for local evaluation. Reset links then rely on an email adapter (not included) or admin-assisted reset process. |
| `NEXORA_WEBHOOKS_ALLOW_HTTP` | `false` | Keep `false` in production: HTTPS webhook endpoints only. Set `true` only for local evaluation. |
| `NEXORA_WEBHOOKS_ALLOW_PRIVATE_TARGETS` | `false` | Blocks loopback/private/link-local webhook targets (SSRF mitigation). Set `true` only for local evaluation. |
| `NEXORA_METRICS_PUBLIC` | `false` | Only expose `/actuator/prometheus` on an internal metrics network if set `true`. |
| `NEXORA_PORT` | `8080` | Backend HTTP port. |
| `NEXORA_DB_POOL_SIZE`, `NEXORA_AUTH_*`, `NEXORA_CRYPTO_*`, `NEXORA_LIMITS_*`, `NEXORA_RATE_LIMIT_*` | see `application.yml` | Limits/rate limits/DEK cache TTL are configurable; defaults documented in `security.md` and `api.md`. |
| `SPRING_PROFILES_ACTIVE` | — | `prod` enables hardened defaults and hides reset token exposure. |
| `SERVER_FORWARD_HEADERS_STRATEGY` | `none` | Set `native` behind a trusted reverse proxy/ingress so scheme/host/redirects are correct. Backend must not be directly reachable when this is enabled. |

### Frontend environment variables

| Variable | Default | Notes |
|---|---|---|
| `BACKEND_URL` | `http://localhost:8080` | Read at runtime by the `/api/v1/[...path]` proxy route. In Compose/Kubernetes: `http://nexora-backend:8080`. |
| `TRUST_PROXY_HEADERS` | `false` | Set `true` only when a trusted ingress overwrites `X-Forwarded-For` / `X-Real-IP`; otherwise the proxy strips client-supplied forwarding headers to prevent IP spoofing. Wired from `NEXORA_TRUST_PROXY_HEADERS` in Compose. |
| `PORT` / `HOSTNAME` | `3000` / `0.0.0.0` (Docker image) | Next.js standalone server. |
| `NODE_ENV` | `production` (image) | Do not run `next dev` in production. |

The frontend deliberately receives **no secrets and no master-key material**. Its CSP, HSTS/referrer/frame headers are defined in `frontend/next.config.ts`; HSTS should also be set at the TLS ingress.

---

## 3. Production topology

```mermaid
flowchart LR
    U[Developers / browsers] -->|HTTPS 443| ING[Ingress or reverse proxy<br/>TLS + HSTS]
    C[CLI / CI runners] -->|HTTPS 443| ING
    ING -->|/| FE[Next.js dashboard :3000<br/>serves UI and proxies /api/v1]
    FE -->|HTTP, cluster network| BE[Spring Boot backend :8080<br/>ClusterIP only]
    BE -->|TLS, sslmode=verify-full| PG[(PostgreSQL 17 / managed)]
    BE -.->|read-only mount/env, local provider| KEK[Local master key secret<br/>separate from DB backups]
    BE -.->|TLS + scoped token, vault provider| VAULT[(Vault / OpenBao Transit<br/>optional, raw KEK stays here)]
    BE -.->|optional internal scrape| PROM[Prometheus]
```

Only the frontend is exposed through the ingress. Cookies are first-party for the dashboard origin; the proxy forwards `Set-Cookie`, `Authorization`, `X-CSRF-Token`, `If-None-Match`, and `ETag` unchanged. The backend requires `NEXORA_COOKIE_SECURE=true` and TLS termination in front of the ingress. Compose binds the backend and PostgreSQL ports to `127.0.0.1` only; never publish backend port 8080 directly to the internet. Route CLI traffic through the same dashboard origin (`/api/v1/*` is proxied). When the ingress sets real client addresses, set `NEXORA_TRUST_PROXY_HEADERS=true` and ensure the ingress overwrites (or appends to) `X-Forwarded-For` with the verified client address.

Recommended ingress controls:

- TLS 1.2+ with automated certificate management; redirect HTTP → HTTPS; HSTS `max-age=31536000; includeSubDomains`.
- Request body limit ~2 MB (import limit is 1 MiB; multipart max 1 MB), timeouts ≥30 s for imports/rotation.
- Overwrite `X-Forwarded-For` with the client address at the ingress and set `NEXORA_TRUST_PROXY_HEADERS=true` on the frontend; never expose the frontend directly with that flag enabled.
- Do not enable request/response body logging for `/api/v1/*` (bodies may contain secrets during create/rotate/push).
- Restrict `/actuator/*` at the network layer; health probes can stay internal.
- **Real-time SSE (`GET /api/v1/events`)** needs unbuffered streaming: the backend sets `X-Accel-Buffering: no`; configure Nginx `proxy_buffering off`/`proxy_read_timeout 3600s` (heartbeat every 20 s), or equivalent ingress idle timeout ≥ 75 s. Do not cache `/api/v1/events`. Cross-replica events use PostgreSQL `LISTEN/NOTIFY` on a dedicated connection (one pooled connection held per backend replica, so keep `NEXORA_DB_POOL_SIZE` ≥ 3; default 10); if a connection pooler sits between backend and PostgreSQL, use direct/session pooling for that connection (transaction pooling can break `LISTEN`).
- Keep `/api/v1/*` on the same origin as the dashboard; if you split origins, configure `NEXORA_APP_URL`, `NEXORA_CORS_ORIGINS`, and cookie domains deliberately.

---

## 4. Master-key (KEK) provisioning

The KEK is the root of secret confidentiality. Nexora supports two providers via `NEXORA_KEY_PROVIDER`:

- **`local` (default)** — loads a 256-bit keyring from env or mounted secret files. Suitable for self-hosted single-server deployments where the operator protects the env/file secret separately from PostgreSQL backups.
- **`vault`** — uses HashiCorp Vault or OpenBao Transit `encrypt`/`decrypt` to wrap organization DEKs and MFA secrets; **raw KEK bytes never leave Vault**. Recommended for enterprise/compliance deployments and the easier path to HSM-backed Transit keys (e.g. Vault Enterprise auto-unseal or `pkcs11` seal wrapping).

AES-256-GCM data encryption, per-organization DEKs, AAD binding, and DEK rotation are identical under both providers; only KEK custody and wrap/unwrap change.

### 4.1 Local provider (`NEXORA_KEY_PROVIDER=local`)

Requirements:

- 256-bit uniformly random value: `openssl rand -base64 32` (32 bytes encoded as base64).
- Load from a secret manager / Kubernetes Secret / mounted file readable only by the service account. Reference implementations: `NEXORA_MASTER_KEYS_FILE=/run/secrets/nexora-master-keys`.
- Never put it in `.env` committed to Git, Dockerfiles, Compose files, CI logs, Helm values, or database rows. `.env` is acceptable only for local, git-ignored development.
- Store a backup **separately** from PostgreSQL backups, with different credentials and access paths. Losing all KEK copies makes every encrypted secret unrecoverable.
- The app fails fast at startup if the keyring is missing, malformed, not 32 bytes, or the active id is absent. Only key ids are ever logged.

Multi-key keyring example (for KEK rotation):

```bash
# comma-separated id:base64key, no spaces required
NEXORA_MASTER_KEYS="mk-1:$(openssl rand -base64 32),mk-2:$(openssl rand -base64 32)"
NEXORA_ACTIVE_MASTER_KEY_ID=mk-2
```

### 4.2 Vault Transit KEK (recommended for enterprise)

**Connect from the Security UI (`NEXORA_KEY_PROVIDER=auto`, default):** start the stack without Vault env vars or a local master key. Register the first account, open **Security → Vault connection**, and enter the Vault address, Transit key name (default `nexora-kek`), mount (default `transit`), optional namespace, scoped token, and optional CA PEM. Nexora validates connectivity and permissions with a Transit encrypt/decrypt self-test, switches the runtime provider immediately, and saves the connection in the persistent backend data directory (`/data` in Compose, 0600 files, never in PostgreSQL or API responses). Only the organization owner who connected Vault (single-organization deployments) can update it; any later backend restart loads the saved connection automatically. If Vault is temporarily unavailable at startup, the app starts with an error shown on Security so the owner can update/reconnect; secret encryption stays unavailable until fixed. For multi-replica Kubernetes deployments, mount a shared ReadWriteMany secret volume at `NEXORA_DATA_DIR`, or use environment-managed configuration instead.

**Environment-managed configuration (production / multi-replica):**

Requirements:

- A running HashiCorp Vault or OpenBao cluster with the Transit engine enabled and a key created before Nexora starts:
  ```bash
  vault secrets enable transit          # skip if already enabled
  vault write -f transit/keys/nexora-kek type=aes256-gcm96
  ```
- A least-privilege token (not root) with `read` on `transit/keys/nexora-kek` and `update` on `transit/encrypt/nexora-kek` and `transit/decrypt/nexora-kek` (see [security.md §2](security.md#vault-transit-operations-and-policy)). Prefer short-lived tokens delivered via Vault Agent / Kubernetes auth to a file referenced by `NEXORA_VAULT_TOKEN_FILE` (read per request) instead of static `NEXORA_VAULT_TOKEN` in env.
- TLS to Vault with certificate verification; pin a private CA with `NEXORA_VAULT_CA_CERT_FILE` when needed. Redirects are never followed and requests have a bounded timeout.
- A dedicated `NEXORA_STATE_SIGNING_KEY` (32 random bytes base64) because the non-exportable Vault KEK cannot sign OAuth state cookies.
- Back up Vault/OpenBao (snapshots + unseal/recovery shares or auto-unseal KMS/HSM keys) and restore-test it separately from PostgreSQL backups. Losing the Transit key or all its necessary versions makes wrapped DEKs and MFA secrets unrecoverable.

Example backend environment:

```dotenv
NEXORA_KEY_PROVIDER=vault
NEXORA_VAULT_ADDR=https://vault.internal:8200
NEXORA_VAULT_TOKEN_FILE=/run/secrets/vault-token
NEXORA_VAULT_KEY_NAME=nexora-kek
# NEXORA_VAULT_TRANSIT_MOUNT=transit
# NEXORA_VAULT_NAMESPACE=team-nexora
# NEXORA_VAULT_CA_CERT_FILE=/etc/nexora/vault-ca.pem
# NEXORA_VAULT_TIMEOUT_SECONDS=10
NEXORA_STATE_SIGNING_KEY=<openssl rand -base64 32>
# Optional only while migrating from local: keep pre-existing local-wrapped rows readable
# NEXORA_MASTER_KEYS_FILE=/run/secrets/nexora-legacy-master-keys
# NEXORA_ACTIVE_MASTER_KEY_ID=mk-1
```

Startup validates Vault connectivity, token permission, and the Transit key (`GET /v1/<mount>/keys/<key-name>`); failure stops the backend. Runtime logs and `GET /organizations/{orgId}/security` expose only provider name and key ids (`vault:nexora-kek`), never secrets, token, or key bytes.

**Local Docker Compose Vault (development only):** `scripts/vault-local.sh setup` starts the optional `vault` Compose service (`profiles: ["vault"]`, persistent `nexora_vault_data` volume, HTTP loopback port `${VAULT_PORT:-8200}`), initializes and unseals Vault, creates the `transit/nexora-kek` key plus the `nexora-transit` policy and a scoped token, and writes the Vault/state-key variables into the git-ignored local `.env` (mode 0600). Unseal shares, root token, and scoped token live in git-ignored `.vault-dev/` and are never printed. The service stays sealed after a container/host restart: run `scripts/vault-local.sh unseal` (or `up`) before the backend starts. This dev profile is not for production (no TLS, single unseal share, long-lived token); use a TLS-enabled external/managed Vault or OpenBao cluster with proper backup/unseal procedures there.

**Migrating existing local-key data:** keep the legacy local keyring configured (`NEXORA_KEY_PROVIDER=auto` or `vault` with `NEXORA_MASTER_KEY(S)` / `*_FILE`) so old local-wrapped DEKs/MFA secrets remain readable, then connect Vault from the Security UI or env. The composite provider unwraps old local rows and wraps new writes with Vault. Run **Security → Re-wrap DEKs** (`POST .../security/rewrap-deks`) for every organization, verify all `kek_key_id` / `mfa_kek_id` values are `vault:nexora-kek`, then remove local key material and rolling-restart. Full runbook: [operations.md §5.2.2](operations.md#522-vault--openbao-transit-kek-nexora_key_providervault).

**Rotation:** rotate the Transit key version in Vault (`vault write -f transit/keys/nexora-kek/rotate`) and run `rewrap-deks` per organization; Nexora refreshes the latest key version at the start of each re-wrap and re-wraps older-version DEKs and MFA secrets. See [operations.md §5.2.2](operations.md#522-vault--openbao-transit-kek-nexora_key_providervault). Changing the Transit mount or Vault cluster is not an in-place migration.

See [operations.md](operations.md) for the full local/Vault KEK rotation, DEK rotation, backup, restore, and incident-response runbooks.

---

## 5. Kubernetes deployment

Manifests live in `deploy/k8s/` and are intentionally dependency-free (no Helm/operator required):

| File | Purpose |
|---|---|
| `namespace.yaml` | `nexora` namespace |
| `configmap.yaml` | Non-secret production settings and `BACKEND_URL` |
| `postgres.yaml` | Single-replica PostgreSQL 17 StatefulSet + headless Service + PVC (for small/self-contained installs) |
| `backend.yaml` | 2-replica Deployment (non-root, read-only root FS, probes, limits) + ClusterIP Service |
| `frontend.yaml` | 2-replica Deployment (non-root, read-only root FS, probes, limits) + ClusterIP Service |
| `ingress.example.yaml` | Example NGINX ingress exposing only the frontend with TLS + HSTS |
| `secrets.example.yaml` | Documented example only — never apply with real values committed |
| `kustomization.yaml` | Aggregates the resources and pins image tags |

```bash
# 1. Build and push images to your registry
docker build -t registry.example.com/nexora/backend:1.0.0 ./backend
docker build -t registry.example.com/nexora/frontend:1.0.0 ./frontend
docker push registry.example.com/nexora/backend:1.0.0
docker push registry.example.com/nexora/frontend:1.0.0

# 2. Update image names/tags in deploy/k8s/kustomization.yaml

# 3. Provision secrets out-of-band (example; prefer External Secrets/Sealed Secrets)
kubectl apply -f deploy/k8s/namespace.yaml
kubectl -n nexora create secret generic nexora-secrets \
  --from-literal=POSTGRES_PASSWORD="$(openssl rand -base64 24 | tr -d '/+=' | cut -c1-28)" \
  --from-literal=NEXORA_MASTER_KEY="$(openssl rand -base64 32)"

# 4. Deploy
kubectl apply -k deploy/k8s
kubectl -n nexora rollout status deploy/nexora-backend
kubectl -n nexora rollout status deploy/nexora-frontend

# 5. Apply your ingress (edit host/TLS first)
kubectl apply -f deploy/k8s/ingress.example.yaml
```

Notes:

- For managed PostgreSQL, remove `postgres.yaml`, point `NEXORA_DB_URL`/`NEXORA_DB_USER` at the managed instance, and source `NEXORA_DB_PASSWORD` from a secret. Enable TLS (`sslmode=verify-full`).
- The StatefulSet PVC request (20Gi) and storage class must match your cluster.
- Two backend replicas are safe: all state is in PostgreSQL. In-memory caches (unwrapped DEKs, rate-limit buckets) are per replica. Rate limits become per-pod ceilings; for strict global limits, scale down or place rate limiting at the ingress / add a distributed limiter adapter.
- For KEK rotation in Kubernetes, mount `NEXORA_MASTER_KEYS_FILE` from a Secret volume that you update independently of the database backup pipeline.
- The backend container runs as UID 10001 with a read-only root filesystem and `/tmp` emptyDir; the frontend similarly mounts `/tmp` and `/web/.next/cache`.

---

## 5.1 Unity test cluster deployment (`api-gateway1/2/3`)

A minimal test overlay lives at `deploy/k8s/overlays/unity-test/` for the existing 3-node Kubernetes cluster (`nexora` namespace, `nexora.unity-workspace.com`):

- **PostgreSQL:** CloudNativePG `Cluster` `nexora-postgres`, 1 instance, PostgreSQL 17 image, 5 GiB `openebs-hostpath`, database/owner `nexora`, TLS `verify-full` using the CNPG CA (`nexora-postgres-ca`).
- **App:** 1 backend + 1 frontend replica, ClusterIP services only; backend uses `NEXORA_KEY_PROVIDER=local` with `NEXORA_MASTER_KEY`/`NEXORA_STATE_SIGNING_KEY` stored in the `nexora-secrets` Secret. Vault is deferred until after testing.
- **Ingress:** Traefik `IngressRoute` for `nexora.unity-workspace.com` → `nexora-frontend:80` using the same entryPoints as the other `*.unity-workspace.com` apps.
- **Secrets:** created out-of-band (`nexora-db-credentials` with `username`/`password`, `nexora-secrets` with the two KEK values); see `overlay/secrets.example.yaml`. Never commit populated secrets; back them up separately from database backups.
- **Images:** `nexora/backend:1.0.0-test-<sha>` and `nexora/frontend:1.0.0-test-<sha>`; in the test cluster they were imported into containerd on all three nodes with `ctr -n k8s.io images import` (Docker Hub pulls are intermittent there). For repeatable builds, build `linux/amd64` images and push to a registry or re-import pinned digests.

```bash
kubectl apply -f deploy/k8s/overlays/unity-test/namespace.yaml
# create nexora-db-credentials and nexora-secrets out-of-band
kubectl apply -k deploy/k8s/overlays/unity-test
kubectl -n nexora rollout status cluster/nexora-postgres
kubectl -n nexora rollout status deploy/nexora-backend deploy/nexora-frontend
```

**External upstream note:** Traefik serves the app over HTTP on any node's port 80 (and NodePort 30080) with `Host: nexora.unity-workspace.com`; Kubernetes service is `nexora-frontend.nexora.svc.cluster.local:80`. If Cloudflare/edge terminates TLS in front of the cluster, add `nexora.unity-workspace.com` to the same tunnel/origin rule used by the other `*.unity-workspace.com` apps pointing at that HTTP upstream. Without that rule the public hostname returns Cloudflare 525 even though the origin is healthy. For local verification you can temporarily map `10.1.18.4 nexora.unity-workspace.com` in `/etc/hosts` and accept Traefik's default certificate (test only), or configure a proper TLS Secret/TLSStore and `spec.tls` on the IngressRoute.

---

## 6. Dockerfiles and image build details

- `backend/Dockerfile`: multi-stage Gradle build on `eclipse-temurin:25-jdk` using the checked-in Gradle wrapper (`./gradlew bootJar`), runtime `eclipse-temurin:25-jre` with non-root `nexora` user, `JAVA_TOOL_OPTIONS` memory percentage and exit-on-OOM. `curl` is installed for container health checks.
- `frontend/Dockerfile`: `node:22-alpine` deps/build, Next.js `output: "standalone"` runtime in `/web`, non-root `nextjs` user, `BACKEND_URL` read at runtime.
- `cli/Dockerfile`: `golang:1.25-alpine` static build (`CGO_ENABLED=0`) into `alpine:3.22` with CA certificates and non-root user. Entry point is `nexora`. For the Kubernetes secret-sync examples, derive an image that includes `kubectl` (and pin its version).
- `.dockerignore` files exclude `node_modules`, `.next`, `.gradle`, `build`, `target`, `.git`, and `.env*`.

Run CLI `make cross` to produce static binaries for Linux, macOS, and Windows (amd64/arm64) in `cli/dist/`.

---

## 7. First-run checklist

- [ ] `.env` not committed; `POSTGRES_PASSWORD` and `NEXORA_MASTER_KEY` are unique random values.
- [ ] `NEXORA_COOKIE_SECURE=true`, `NEXORA_EXPOSE_RESET_TOKEN=false`, `NEXORA_WEBHOOKS_ALLOW_HTTP=false`, `NEXORA_WEBHOOKS_ALLOW_PRIVATE_TARGETS=false`, `SPRING_PROFILES_ACTIVE=prod`.
- [ ] TLS terminates in front of the frontend only; backend port 8080 is not internet-facing.
- [ ] PostgreSQL connection uses TLS for non-local deployments.
- [ ] Register the first user; invite a second owner for redundancy; enable MFA for admins.
- [ ] Create a project and add its environments; keep production environments `RESTRICTED` with `ADMINS` or `EXPLICIT` reveal and add explicit grants only where needed.
- [ ] Create short-lived, environment-bound `sync:read` API tokens for CI/CD.
- [ ] Configure backups: PostgreSQL dumps and KEK material separately; test restore (see operations.md).
- [ ] Confirm `/actuator/health/readiness` and container health checks are green; scrape `/actuator/prometheus` only on an internal network if desired.
- [ ] Review `security.md` checklist.

---

## 8. Upgrades and rollbacks

1. Back up PostgreSQL before upgrades (see operations.md) and confirm the KEK backup is available separately.
2. Deploy the new images; Flyway runs forward migrations on backend startup. Keep migrations backward-compatible for at least one release (expand/contract).
3. For multi-replica Kubernetes deployments, run migrations once (a Job invoking the backend jar with Flyway, or a single-replica rollout) to avoid racing Flyway's schema-history lock; the default manifests use one rolling Deployment and Flyway's PostgreSQL advisory lock.
4. Health probes gate rollout; the backend validates its JPA mapping at startup and fails fast on schema drift.
5. Application rollback: redeploy the previous image only if the new migration is backward-compatible. Otherwise roll forward with a corrective migration; restore from backup is the last resort.
6. Key operations and disaster recovery are in [operations.md](operations.md).
