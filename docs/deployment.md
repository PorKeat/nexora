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

# Generate a 256-bit master key and a database password; put them in .env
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
NEXORA_MASTER_KEY=<base64 of exactly 32 random bytes>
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
| `NEXORA_MASTER_KEY` | none — **required** | Base64 of exactly 32 random bytes. Prefer `NEXORA_MASTER_KEYS_FILE` from a mounted secret. Never commit or bake into images. |
| `NEXORA_MASTER_KEY_ID` | `mk-1` | Id of the single master key. |
| `NEXORA_MASTER_KEYS` | — | Comma-separated `id:base64key` keyring for KEK rotation (`mk-1:…,mk-2:…`). |
| `NEXORA_MASTER_KEYS_FILE` | — | File containing the same comma-separated keyring. Takes precedence over `NEXORA_MASTER_KEYS` when both are set. |
| `NEXORA_MASTER_KEY_FILE` | — | File containing one base64 master key. |
| `NEXORA_ACTIVE_MASTER_KEY_ID` | single key id | Required (or single-key default) id in the keyring used to wrap new/re-wrapped DEKs. |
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
    BE -.->|read-only mount or env| KEK[Master key secret<br/>separate from DB backups]
    BE -.->|optional internal scrape| PROM[Prometheus]
```

Only the frontend is exposed through the ingress. Cookies are first-party for the dashboard origin; the proxy forwards `Set-Cookie`, `Authorization`, `X-CSRF-Token`, `If-None-Match`, and `ETag` unchanged. The backend requires `NEXORA_COOKIE_SECURE=true` and TLS termination in front of the ingress. Compose binds the backend and PostgreSQL ports to `127.0.0.1` only; never publish backend port 8080 directly to the internet. Route CLI traffic through the same dashboard origin (`/api/v1/*` is proxied). When the ingress sets real client addresses, set `NEXORA_TRUST_PROXY_HEADERS=true` and ensure the ingress overwrites (or appends to) `X-Forwarded-For` with the verified client address.

Recommended ingress controls:

- TLS 1.2+ with automated certificate management; redirect HTTP → HTTPS; HSTS `max-age=31536000; includeSubDomains`.
- Request body limit ~2 MB (import limit is 1 MiB; multipart max 1 MB), timeouts ≥30 s for imports/rotation.
- Overwrite `X-Forwarded-For` with the client address at the ingress and set `NEXORA_TRUST_PROXY_HEADERS=true` on the frontend; never expose the frontend directly with that flag enabled.
- Do not enable request/response body logging for `/api/v1/*` (bodies may contain secrets during create/rotate/push).
- Restrict `/actuator/*` at the network layer; health probes can stay internal.
- Keep `/api/v1/*` on the same origin as the dashboard; if you split origins, configure `NEXORA_APP_URL`, `NEXORA_CORS_ORIGINS`, and cookie domains deliberately.

---

## 4. Master-key provisioning

The KEK is the root of secret confidentiality. Requirements:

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

See [operations.md](operations.md) for the full KEK rotation, DEK rotation, backup, restore, and incident-response runbooks.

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
- [ ] Review the default Development, Staging, and Production environments created with each project; keep production environments `RESTRICTED` with `ADMINS` or `EXPLICIT` reveal and add explicit grants only where needed.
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
