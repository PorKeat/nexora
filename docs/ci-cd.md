# CI/CD Integration

Nexora fits deployment pipelines through **scoped, expiring API tokens** and the `nexora run` command. No long-lived static environment secrets are pasted into pipeline YAML, and values are injected directly into the child process environment without being printed or written to the workspace by `run`.

## 1. Recommended pipeline pattern

1. Create an API token on **API Tokens**:
   - scopes: `sync:read` only for builds/deploys (add `sync:write` only if the pipeline must also update Nexora configuration);
   - binding: one project and, preferably, one environment (e.g., Production);
   - expiry: 30–90 days; rotate on schedule.
2. Store the token as a **masked/protected secret** in the CI provider (`NEXORA_TOKEN`).
3. Store the Nexora API origin as a non-secret variable (`NEXORA_API_URL`), e.g. `https://nexora.example.com` (the same origin as the dashboard; `/api/v1/*` is proxied to the backend) or an internal API origin.
4. Ensure `nexora` is available on the runner: install from your release artifact, internal package registry, or build the static binary (`cd cli && make build VERSION=x.y.z`, or use `cli/Dockerfile`). Pin the version and verify a checksum.
5. Run the build/deploy command through `nexora run`:

```bash
nexora run --env production -- ./scripts/deploy.sh
```

`nexora run`:
- resolves `--env` (name, slug, or id) inside the project from `.nexora.json` (run `nexora init --project <slug> --env production` first in the job workspace, or keep a committed `.nexora.json`);
- downloads the current environment snapshot over TLS with bearer auth (requires `sync:read` + reveal capability for secrets in the bound environment);
- merges values into the child process environment (remote values override duplicate keys) and executes the command directly without a shell;
- passes through stdin/stdout/stderr and the child's exit code;
- prints only `nexora: running '<cmd>' with <Environment> v<N> (<n> variables)` to stderr;
- does not write `.env` or modify `.nexora.json`.

**Never** enable shell tracing (`set -x`, `bash -x`) around `nexora run`, and never run `env`/`printenv`/`nexora pull` followed by artifact upload in a job where logs or artifacts are broadly readable. Treat any process that receives secrets as a trusted secret consumer.

## 2. Token scopes and bindings

| Token | Scopes | Binding | Use |
|---|---|---|---|
| Deploy/read token | `sync:read` | project + environment | Pull, status, diff, `run` — read-only least privilege for CI/CD. |
| Config management token | `sync:read`, `sync:write` | project or project+environment | CI jobs that also push configuration (`nexora push`). Requires owner write + reveal access. Avoid unless needed. |
| CLI login token | `cli`, `sync:read`, `sync:write` | user-level, 30 days | Developer `nexora login`; revocable from API Tokens / `nexora logout`. |

All API tokens are stored as SHA-256 hashes, checked for expiry and revocation on every request, and re-evaluated against the owner's live project/environment permissions. Removing the owner from a project or organization immediately disables the token's access.

Additional headers every request uses: `Authorization: Bearer nexora_…`; TLS certificate verification is always performed (no insecure flag exists). API tokens can only call `/api/v1/sync/**`, `/api/v1/cli/**`, and `POST /api/v1/auth/cli/logout`.

## 3. GitHub Actions

```yaml
name: Deploy production
on:
  workflow_dispatch:

jobs:
  deploy:
    runs-on: ubuntu-latest
    environment: production
    steps:
      - uses: actions/checkout@v4

      # Install the pinned static CLI binary from your release artifact,
      # package registry, or an internal action. Example placeholder:
      # - name: Install nexora
      #   run: |
      #     curl -fsSL "$NEXORA_CLI_DOWNLOAD_URL" -o /usr/local/bin/nexora
      #     chmod +x /usr/local/bin/nexora
      #     nexora version

      - name: Deploy with synced environment
        env:
          NEXORA_API_URL: ${{ vars.NEXORA_API_URL }}
          NEXORA_TOKEN: ${{ secrets.NEXORA_TOKEN }}
        run: |
          nexora init --project payments-api --env production --no-gitignore --no-pull
          nexora run --env production -- ./scripts/deploy.sh
```

- Store `NEXORA_TOKEN` as an environment or repository **secret**; put `NEXORA_API_URL` in **variables**.
- Use repository/environment protection rules to limit who can trigger the production job.
- `init --no-pull` simply writes `.nexora.json` metadata for the workspace; it does not fetch values. `run` fetches the snapshot directly into the child environment.

## 4. GitLab CI/CD

```yaml
deploy:production:
  stage: deploy
  image: registry.example.com/ci/app-builder:latest   # image that includes nexora
  environment:
    name: production
  rules:
    - if: '$CI_COMMIT_BRANCH == "main"'
      when: manual
  variables:
    NEXORA_API_URL: "https://nexora.example.com"
  script:
    - nexora init --project payments-api --env production --no-gitignore --no-pull
    - nexora run --env production -- ./scripts/deploy.sh
```

Configure `NEXORA_TOKEN` under **Settings → CI/CD → Variables** as masked, protected, and hidden. Prefer a protected environment/branch so only authorized pipelines can use it.

## 5. Jenkins

```groovy
pipeline {
  agent any
  stages {
    stage('Deploy production') {
      steps {
        withCredentials([string(credentialsId: 'nexora-production-token', variable: 'NEXORA_TOKEN')]) {
          withEnv(['NEXORA_API_URL=https://nexora.example.com']) {
            sh '''
              set -eu
              nexora init --project payments-api --env production --no-gitignore --no-pull
              nexora run --env production -- ./scripts/deploy.sh
            '''
          }
        }
      }
    }
  }
}
```

Use a Jenkins "Secret text" credential scoped to the deployment job/folder. Avoid `sh 'set -x'` or echoing environment variables. If the Jenkins agent runs untrusted PR jobs, isolate deployment credentials to a separate agent/folder.

## 6. Docker / Docker Compose

Inject values into Docker Compose interpolation through the child environment, so no `.env` file is stored in the workspace:

```yaml
# deploy/docker-compose.prod.yml
services:
  app:
    image: registry.example.com/app:${IMAGE_TAG}
    environment:
      - DATABASE_URL=${DATABASE_URL}
      - STRIPE_SECRET_KEY=${STRIPE_SECRET_KEY}
    restart: unless-stopped
```

```bash
export NEXORA_API_URL=https://nexora.example.com
export NEXORA_TOKEN=... # from CI secret store
nexora init --project payments-api --env production --no-gitignore --no-pull
nexora run --env production -- docker compose -f deploy/docker-compose.prod.yml up -d
```

`nexora run` adds all environment variables to the Compose CLI process; Compose interpolates `${...}` from its own environment without writing them to disk. For single containers, pass the specific variable names (`docker run -e DATABASE_URL ...`) only as needed; named variables help limit exposure. Values in a container's environment are visible to processes inside that container and to anyone with Docker API access — restrict Docker socket access.

## 7. Kubernetes

Kubernetes does not natively read Nexora. Choose one of:

### A. Inject into pods at deploy/build time (common)

Run your deployment tooling inside `nexora run`; values exist only in that process tree:

```bash
nexora run --env production -- ./scripts/render-and-apply.sh
```

Where `render-and-apply.sh` creates/updates Kubernetes Secrets using `kubectl create secret ... --dry-run=client -o yaml | kubectl apply -f -` from environment variables, or substitutes placeholders in manifests and applies them. Ensure the script does not print rendered Secret YAML to CI logs. Prefer Sealed Secrets / External Secrets / CSI for runtime injection from a Kubernetes Secret that your pipeline updates.

### B. Synchronize a Kubernetes Secret from Nexora in-cluster

Use a dedicated internal image containing `nexora` **and** a pinned `kubectl`, and a minimal ServiceAccount allowed only to get/create/patch the target Secret. Put a read-only, environment-bound token in a Kubernetes Secret (`nexora-ci`).

```yaml
apiVersion: batch/v1
kind: CronJob
metadata:
  name: nexora-secret-sync
  namespace: payments
spec:
  schedule: "*/15 * * * *"
  jobTemplate:
    spec:
      template:
        spec:
          restartPolicy: OnFailure
          serviceAccountName: nexora-secret-sync
          containers:
            - name: sync
              image: registry.example.com/nexora-cli-kubectl:0.1.0
              env:
                - name: NEXORA_API_URL
                  value: https://nexora.example.com
                - name: NEXORA_TOKEN
                  valueFrom:
                    secretKeyRef: { name: nexora-ci, key: token }
              command: ["/bin/sh", "-c"]
              args:
                - |
                  set -eu
                  cd /tmp
                  nexora init --project payments-api --env production --no-gitignore --no-pull
                  nexora pull
                  chmod 600 .env
                  kubectl -n payments create secret generic app-config \
                    --from-env-file=.env --dry-run=client -o yaml | kubectl apply -f -
                  rm -f .env
```

`nexora pull` writes `.env` atomically with mode `0600` in the container's ephemeral filesystem; `kubectl --from-env-file` reads it without printing values. Nothing is written to logs. The job's ServiceAccount should be namespace-scoped with RBAC limited to the one Secret. If the pod filesystem is compromised during the run, secrets in memory/`.env` are exposed — isolate the namespace and use a restricted `securityContext` (`runAsNonRoot`, read-only root with an `emptyDir` mounted at `/tmp`).

### C. Argo CD PreSync hook

Use the same technique as a PreSync Job so the Kubernetes Secret is refreshed before workloads roll out:

```yaml
apiVersion: batch/v1
kind: Job
metadata:
  name: nexora-config-sync
  annotations:
    argocd.argoproj.io/hook: PreSync
    argocd.argoproj.io/hook-delete-policy: BeforeHookCreation
spec:
  backoffLimit: 2
  template:
    spec:
      restartPolicy: Never
      serviceAccountName: nexora-secret-sync
      containers:
        - name: sync
          image: registry.example.com/nexora-cli-kubectl:0.1.0
          env:
            - name: NEXORA_API_URL
              value: https://nexora.example.com
            - name: NEXORA_TOKEN
              valueFrom:
                secretKeyRef: { name: nexora-ci, key: token }
          command: ["/bin/sh", "-c"]
          args:
            - |
              set -eu
              cd /tmp
              nexora init --project payments-api --env production --no-gitignore --no-pull
              nexora pull
              chmod 600 .env
              kubectl -n payments create secret generic app-config \
                --from-env-file=.env --dry-run=client -o yaml | kubectl apply -f -
              rm -f .env
```

Note: `nexora pull` in these examples creates a local `.env` inside an ephemeral pod; for CI hosts where `.env` must never exist, prefer `nexora run --env production -- <deploy tool>`.

## 8. Updating configuration from CI

If a pipeline must push configuration (less common; prefer developer machines/reviewed automation):

```bash
nexora init --project payments-api --env staging --no-gitignore --no-pull
nexora diff
nexora push --message "Generated by pipeline $CI_PIPELINE_ID" --yes
```

Use a token with `sync:write` bound to that environment. `nexora push` plans first (hash-only), uploads only changed values, refuses to overwrite concurrent remote changes (`VERSION_CONFLICT`), and requires confirmation or `--yes` for deletions. Never pass secret values as CLI flags/arguments (they appear in process lists); mutate `.env` with mode `0600` or use the API/REST from a trusted tool with TLS.

## 9. Webhooks for pipeline events

Nexora emits signed webhooks after commit for `environment.updated`, `secret.revealed`, and `variables.imported` (plus `webhook.test`). Receive them at an HTTPS endpoint, verify `X-Nexora-Signature` (`sha256=<HMAC-SHA256(rawBody, signingSecret)>`) with constant-time comparison, and deduplicate on `X-Nexora-Delivery`. Payloads never include secret values. See `docs/api.md` §9. Webhooks cannot be used to pull secret values; use `nexora run` or the sync API with a scoped token for that.

## 10. Pipeline hardening checklist

- [ ] Token is environment-bound, `sync:read` only unless writes are required, expiring ≤90 days.
- [ ] Token stored only in CI secret storage; never echoed; mask accidental output; disallow PR jobs from production secrets.
- [ ] CLI binary pinned and verified; no `curl | sh` from unpinned URLs in production.
- [ ] No `set -x` around secret injection; no `nexora pull` in jobs that publish workspace artifacts/logs.
- [ ] TLS verification enabled (default; there is no insecure flag).
- [ ] Rotate/revoke tokens immediately if a job log, artifact, or runner is exposed.
- [ ] Use OpenID Connect / workload identity from your CI provider to obtain Nexora tokens where supported by your future identity adapter; the built-in release uses scoped expiring tokens.

## 11. Exit codes and failure handling (CLI)

| Code | Meaning |
|---|---|
| 0 | Success (also `diff` with no differences, `status` regardless of state) |
| 1 | General error, API error, conflict, dirty pull refused, deletion not confirmed, or `diff` with differences |
| 2 | Usage error (when thrown by command validation) |

Always fail closed on non-zero exit codes; do not print or upload secrets in failure handlers/diagnostics.
