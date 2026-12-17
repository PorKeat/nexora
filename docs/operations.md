# Operations, Backup, Recovery & Key Rotation

This runbook covers running Nexora safely: backups, disaster recovery, master-key and data-key rotation, secret rotation, incident response, observability, and routine maintenance.

> **Golden rule:** PostgreSQL backups and master-key material must be stored separately, encrypted, access-controlled with different credentials, and restore-tested. A database backup alone is useless without the KEK; a KEK alone contains no data. Together they decrypt everything.

## 1. Failure and compromise model (recap)

| Loss / compromise | Impact | Recovery |
|---|---|---|
| Backend pod/container | API temporarily unavailable; in-memory DEK cache and rate-limit buckets lost (safe; keys reload cached/wrapped from DB) | Restart/reschedule. Stateless; all durable state is in PostgreSQL. |
| PostgreSQL primary | API unavailable | Restore/replica failover. No secret plaintext was in the database; KEK unaffected. |
| Database backup leaked | Attacker gets metadata, non-secret config, wrapped DEKs, ciphertext, password/token hashes | Rotate DB credentials; if KEK also suspected, treat secrets as compromised (rotate KEK + DEKs + downstream credentials). |
| KEK leaked **and** DB leaked | All secret values recoverable | Rotate KEK, rotate every org DEK (re-encrypts data), rotate every credential stored in Nexora, revoke sessions/tokens. |
| KEK lost | All secrets unreadable; app cannot provision/unwrap DEKs or decrypt MFA secrets | Restore KEK from separate backup. Without it, data is unrecoverable. |
| Backend host/runtime compromised | Full secret compromise | Isolate host; rotate KEK + DEKs; rotate all stored credentials; revoke sessions/tokens/API tokens; review audit logs. |
| CLI/developer device compromised | Token and pulled `.env`/cached secrets exposed | Revoke that user's CLI/service tokens, revoke sessions, rotate affected environment secrets, restrict environment access. |

Nexora is **not zero-knowledge**: the backend decrypts values transiently in memory for authorized operations. See [security.md](security.md) for the full trust model.

---

## 2. Health, logs, and metrics

| Signal | Where | Notes |
|---|---|---|
| Liveness | `GET /actuator/health/liveness` | Process is alive; container/Kubernetes liveness probe. |
| Readiness | `GET /actuator/health/readiness` | Includes PostgreSQL connectivity; remove from load balancing when DOWN. |
| Full health | `GET /actuator/health` | Details hidden (`show-details: never`). |
| Metrics | `GET /actuator/prometheus` | Micrometer + Prometheus registry included. **Disabled unless `NEXORA_METRICS_PUBLIC=true`**; expose only on an internal scrape network. Standard metrics include `http_server_requests_seconds_*`, `hikaricp_connections_*`, `jvm_memory_used_bytes*`, `jvm_gc_pause_seconds_*`, `process_cpu_usage`, `system_cpu_usage`, `tomcat_threads_*`. |
| Application logs | stdout/stderr | Single-line dev logs with request id; `prod` profile enables ECS JSON structured logs (`logging.structured.format.console=ecs`). Never log passwords, tokens, secret values, or key material. Request id is in MDC and returned as `X-Request-Id`. |
| Audit log | `audit_logs` table / `/app/audit` | Authoritative record of reveals, exports, sync pulls/pushes, config changes, access changes, key rotations, auth events. Contains no secret values. |
| Delivery records | `webhook_deliveries` / webhook API | Signed webhook attempts, including failures. |

Useful PromQL starting points (adapt to your environment):

```promql
# Request p95 latency per route
histogram_quantile(0.95, sum by (le, uri) (rate(http_server_requests_seconds_bucket{application="nexora"}[5m])))

# 5xx rate
sum(rate(http_server_requests_seconds_count{status=~"5.."}[5m])) / sum(rate(http_server_requests_seconds_count[5m]))

# DB pool saturation
hikaricp_connections_active{pool="HikariPool-1"} / hikaricp_connections_max{pool="HikariPool-1"}

# JVM heap pressure
sum(jvm_memory_used_bytes{area="heap"}) / sum(jvm_memory_max_bytes{area="heap"})
```

Suggested alerts: readiness DOWN for 1 min; 5xx ratio > 2% for 5 min; p95 latency > 500 ms for 10 min; Hikari pending connections > 0 or active/max > 0.85 for 5 min; heap > 85% after GC for 10 min; `webhook_deliveries` FAILED spike; repeated `LOGIN_FAILED`, `TOKEN_SCOPE_REQUIRED`, `SECRET_REVEAL_FORBIDDEN`, or `RATE_LIMITED` audit/log patterns.

Rate limits are per backend replica (in-memory). With N replicas the effective ceiling is roughly N × configured limit; for strict global limits enforce at the ingress or scale accordingly.

---

## 3. Backup procedure

### 3.1 PostgreSQL

PostgreSQL holds everything except KEK material (local keyring or the Vault Transit engine). Take encrypted, access-controlled backups with point-in-time recovery where possible.

```bash
# Logical custom-format dump (run from a trusted host with pg_dump 17)
export PGPASSWORD='<db password>'
pg_dump -h db.internal -p 5432 -U nexora -d nexora -Fc \
  -f "nexora-$(date -u +%Y%m%dT%H%M%SZ).dump"

# Encrypt before leaving the host (example with age; any approved KMS-backed tool is fine)
age -r age1... -o nexora-$(date -u +%Y%m%dT%H%M%SZ).dump.age nexora-*.dump
```

- Schedule: every 6 hours minimum plus before upgrades/key operations; retention based on policy (e.g., 35 days daily, 12 months monthly).
- Enable WAL archiving / managed PITR for low RPO. Test restores at least quarterly.
- Dumps contain wrapped DEKs, ciphertext, hashes, non-secret config, audit logs — never plaintext secret values and never the KEK.
- Store backups in a separate trust domain/account from KEK/Vault backups. Restrict restore permissions.
- Never enable `log_statement = all` for the Nexora database in production (SQL parameters could include ciphertext requests during secret writes; keep DB statement logging off).

### 3.2 Master key (KEK) and Vault Transit

**Local provider (`NEXORA_KEY_PROVIDER=local`, default)**

- Store the keyring in a secrets manager or HSM-backed secret store with versioning, MFA-delete protection, access logging, and least-privilege access limited to the Nexora service identity and a break-glass operator group.
- Keep at least two offline/escrowed encrypted copies in separate physical/administrative locations.
- Back up **every key id present in the keyring**, including retired ids still referenced by `data_encryption_keys.kek_key_id`, `users.mfa_kek_id`, and `users.mfa_pending_kek_id`.
- The KEK backup must never share credentials/location with PostgreSQL backups.

**Vault / OpenBao provider (`NEXORA_KEY_PROVIDER=vault` or UI-managed `auto`)**

- Nexora stores no raw KEK. Back up **Vault/OpenBao itself** separately from PostgreSQL: snapshots/integrated storage backups **plus** unseal key shares or recovery keys (or the auto-unseal KMS/HSM key material). A Vault backup without unseal/recovery capability cannot be restored.
- When connected from the Security UI (`NEXORA_KEY_PROVIDER=auto`), the Vault token (and optional CA PEM) lives in the backend data directory (`/data` in Compose: `key-provider.json`, `state-signing.key`, optional `vault-ca.pem`, mode 0600) on a persistent volume. Protect that volume as a credential store; losing it does not lose data encryption keys (those remain in Vault), but you must re-enter the Vault connection details in the UI. Include it in the credentials backup policy separately from PostgreSQL dumps.
- Back up every Transit key name still referenced by `data_encryption_keys.kek_key_id`, `users.mfa_kek_id`, `users.mfa_pending_kek_id` (stored as `vault:<key-name>`), including older key versions while `min_decryption_version` permits them. Do not raise `min_decryption_version` until every organization has been re-wrapped onto the latest version.
- Do not include Vault tokens, Vault root tokens, or `NEXORA_STATE_SIGNING_KEY` in database backups. Use scoped, renewable/expiring tokens delivered through `NEXORA_VAULT_TOKEN_FILE` where possible, and enable Vault audit devices.
- Restore-test Vault separately: restore a snapshot into an isolated Vault/OpenBao, verify the Transit key names/versions decrypt known test ciphertext, then destroy the test copy.
- Keep Vault backups in the same separate trust domain as the KEK; they must never share credentials/location with PostgreSQL backups.

Verify which key ids a restore will require:

```sql
SELECT DISTINCT kek_key_id FROM data_encryption_keys
UNION SELECT DISTINCT mfa_kek_id FROM users WHERE mfa_kek_id IS NOT NULL
UNION SELECT DISTINCT mfa_pending_kek_id FROM users WHERE mfa_pending_kek_id IS NOT NULL
ORDER BY 1;
```

### 3.3 What not to back up together

Do **not** store `.env`, shell history, Compose files containing real KEKs, Vault tokens/recovery shares, `NEXORA_STATE_SIGNING_KEY`, or CLI config/token files in the same backup set as PostgreSQL dumps. CLI config files and pulled `.env` files are developer/CI data and should be protected by device/CI security controls. The backend data volume used for UI-managed Vault settings is credential material and should also be kept out of database backup sets.

---

## 4. Restore and disaster recovery

### 4.1 Full restore (same keyring)

1. Provision a clean PostgreSQL 17 instance (matching major version).
2. Restore the newest dump:
   ```bash
   pg_restore --clean --if-exists --no-owner -h new-db.internal -U nexora -d nexora nexora-YYYYMMDDTHHMMSSZ.dump
   ```
   For PITR, restore the base backup and replay WAL to the target time.
3. Confirm the restore includes the schema history (`flyway_schema_history`) and data.
4. Start Nexora with the matching KEK source:
   - **Local:** start with the keyring containing every local key id listed in the verification query (`NEXORA_MASTER_KEYS` / `NEXORA_MASTER_KEYS_FILE`, active id). Keep old ids; do not set the active id to an id missing from the keyring.
   - **Vault Transit only:** restore Vault/OpenBao (or point to the recovered/HA Vault) with every `vault:<key-name>` returned by the query and the required key versions readable, then start with `NEXORA_KEY_PROVIDER=vault`, the matching token/token file, TLS CA settings, and `NEXORA_STATE_SIGNING_KEY`.
   - **Mixed ids (mid-migration):** start with `NEXORA_KEY_PROVIDER=vault` **and** keep the legacy local keyring configured. The composite provider unwraps local-wrapped rows while new wraps use Vault. Never switch to `NEXORA_KEY_PROVIDER=local` while any row references a `vault:*` key id; run `rewrap-deks` first.
5. Startup runs Flyway validation and Hibernate schema validation; it also fails fast if the active key source is malformed/unavailable. Check readiness and the startup log (`provider=... activeMasterKeyId=...`, ids only).
6. Smoke test:
   - Sign in (existing password works; sessions continue if not expired).
   - Reveal one known secret via an authorized admin account (`POST .../reveal`) and verify the value inside the UI.
   - Run `nexora status` from a developer machine; a full pull should succeed.
   - Check `/actuator/health/readiness`.
7. If the old **CLI tokens** were issued before a long outage, check expiry; otherwise they still work (tokens are in the DB).
8. Rotate the DB password and revoke any credentials that might have been exposed during the incident.

### 4.2 Restore drill

Quarterly: restore into an isolated environment, start a backend with the test copy of the key source (local keyring copy, or an isolated Vault/OpenBao restore with the required Transit keys and versions) and active provider, verify a reveal, verify login/audit, measure restore time, then destroy the restored data and test credentials. Rehearse local → Vault migration and Vault Transit key-version rotation on a staging copy before relying on them in production.

### 4.3 Recovery targets (recommended)

| Metric | Target example | Achieved by |
|---|---|---|
| RPO | ≤ 15 min | WAL archiving / managed PITR; 6-hour dumps alone give RPO up to 6 h |
| RTO | ≤ 2 h | Documented restore + pre-provisioned PostgreSQL target + keyring availability |

---

## 5. Encryption key rotation

### 5.1 Data encryption key (DEK) rotation — per organization

When: at least annually, after suspected compromise, or whenever policy requires. Requires an organization `OWNER`/`ADMIN` session in the dashboard or API.

**Via dashboard:** Organization → **Security** → **Rotate DEK** → confirm.  
**Via API:**

```bash
# session cookie + X-CSRF-Token required
curl -X POST "$NEXORA_URL/api/v1/organizations/$ORG_ID/security/rotate-dek" \
  -H "Cookie: nexora_session=...; nexora_csrf=..." -H "X-CSRF-Token: ..."
```

What happens (one transaction, organization row locked):

1. A new random 256-bit DEK is generated and wrapped with the active KEK provider (AES-256-GCM for local; Vault Transit encrypt/decrypt for `vault`). It is inserted as `ACTIVE`; the old DEK becomes `RETIRED` (kept for decrypting any un-migrated ciphertext).
2. Every live secret (`environment_variables`), every secret snapshot (`environment_version_variables`), and every webhook signing secret (`webhooks`) in the organization is decrypted in memory, re-encrypted with a fresh nonce under the new DEK, and updated.
3. The action is audited (`DEK_ROTATED`) with counts only.
4. On any failure the transaction rolls back: old DEK stays active and no ciphertext changes. The DEK cache for the org is cleared after completion.

The response reports `liveSecretsReEncrypted`, `snapshotSecretsReEncrypted`, `webhookSecretsReEncrypted`. Verify:

```sql
-- Exactly one ACTIVE DEK per org
SELECT organization_id, count(*) FILTER (WHERE status='ACTIVE') AS active,
       count(*) FILTER (WHERE status='RETIRED') AS retired
FROM data_encryption_keys GROUP BY organization_id;

-- Zero secrets/snapshots/webhooks still referencing a retired DEK
SELECT count(*) AS stale_live FROM environment_variables v
JOIN environments e ON e.id = v.environment_id
JOIN projects p ON p.id = e.project_id
JOIN data_encryption_keys k ON k.id = v.secret_key_id
WHERE v.is_secret AND k.status <> 'ACTIVE';

SELECT count(*) AS stale_snapshots
FROM environment_version_variables v
JOIN environment_versions ev ON ev.id = v.environment_version_id
JOIN environments e ON e.id = ev.environment_id
JOIN projects p ON p.id = e.project_id
JOIN data_encryption_keys k ON k.id = v.secret_key_id
WHERE v.is_secret AND k.status <> 'ACTIVE';

SELECT count(*) AS stale_webhooks FROM webhooks w
JOIN data_encryption_keys k ON k.id = w.signing_secret_key_id
WHERE k.status <> 'ACTIVE';
```

All three stale counts must be 0 after rotation. Retired DEK rows are retained while old key history exists; they can be retained indefinitely as wrapped metadata or deleted only after verifying zero references (`secret_key_id`, `signing_secret_key_id`).

**Important:** DEK rotation re-encrypts values but **does not erase historical secret values**. Old snapshots still hold previous secret values (newly re-encrypted under the active DEK) so authorized rollback can restore them. If a credential was exposed and compromise containment requires it to be unrecoverable, rotate the credential with the upstream provider, do not roll back to versions containing it, and for maximum assurance delete/recreate the environment/project containing its history. Webhook signing secrets are rotated only by DEK rotation (ciphertext changes, same signing secret) — delete and recreate a webhook to get a new signing secret.

### 5.2 KEK (master key) rotation — operator runbooks

Goal: move every wrapped DEK and user MFA secret to the active KEK (and latest Vault Transit key version) without touching data ciphertext. Choose the runbook for the configured provider.

#### 5.2.1 Local provider (`NEXORA_KEY_PROVIDER=local`)

**Preparation**

1. Generate a new 256-bit key: `openssl rand -base64 32`, assign a new id (e.g. `mk-2`).
2. Back up the current keyring out-of-band (secret manager version / sealed copy).
3. Choose a low-traffic window. No downtime is required, but new DEK creation and DEK rotation should not run during the re-wrap window.

**Step 1 — add the new key and make it active (keep old ids)**

Environment example:

```bash
# keep ALL old keys plus the new key
NEXORA_MASTER_KEYS="mk-1:<old-base64>,mk-2:<new-base64>"
NEXORA_ACTIVE_MASTER_KEY_ID="mk-2"
```

File-mounted example (recommended): update the secret file to the same comma-separated list, set `NEXORA_ACTIVE_MASTER_KEY_ID=mk-2`, and remove `NEXORA_MASTER_KEYS` so the file is used. Rolling-restart backend replicas one at a time. Startup fails fast if the active id is missing or any key is malformed. Confirm logs show `provider=local activeMasterKeyId=mk-2 availableKeyIds=[mk-1, mk-2]` (ids only, never key bytes).

**Step 2 — re-wrap each organization's DEKs**

Organization admins call **Security → Re-wrap DEKs** or:

```bash
curl -X POST "$NEXORA_URL/api/v1/organizations/$ORG_ID/security/rewrap-deks" \
  -H "Cookie: nexora_session=...; nexora_csrf=..." -H "X-CSRF-Token: ..."
```

- Each DEK wrapped by an older key id is unwrapped in memory and re-wrapped under `mk-2` with a fresh wrap nonce; DEKs already on `mk-2` are skipped.
- MFA secrets (`users.mfa_secret_*` and pending setup fields) are wrapped directly by the KEK provider, not an organization DEK. Any still wrapped by an older key id are re-encrypted under the active provider in the same transaction (counted in `mfaSecretsRewrapped`).
- Data ciphertext is untouched. Response: `{activeMasterKeyId, deksChecked, deksRewrapped, deksAlreadyUnderActiveKey, mfaSecretsRewrapped}`. Audited `KEK_REWRAPPED`.
- Repeat for every organization. (New DEKs created after Step 1 already use `mk-2`.)

**Step 3 — verify**

```sql
SELECT kek_key_id, count(*) FROM data_encryption_keys GROUP BY kek_key_id;
SELECT kek_key_id, count(*) FROM data_encryption_keys WHERE status='ACTIVE' GROUP BY kek_key_id;
SELECT DISTINCT mfa_kek_id FROM users WHERE mfa_kek_id IS NOT NULL AND mfa_kek_id <> 'mk-2';
SELECT DISTINCT mfa_pending_kek_id FROM users WHERE mfa_pending_kek_id IS NOT NULL AND mfa_pending_kek_id <> 'mk-2';
```

Every row must show `mk-2`, and the two MFA queries must return zero rows before removing `mk-1` from the keyring. Spot-check a secret reveal and a snapshot rollback in a non-critical environment.

**Step 4 — retire the old key**

1. Update the keyring to only `mk-2` (keep `NEXORA_ACTIVE_MASTER_KEY_ID=mk-2`) and rolling-restart.
2. Confirm readiness, reveal, and rollback still work.
3. Archive the old key in escrow per retention policy; if any backup still references wrapped DEKs under `mk-1`, keep `mk-1` available with that backup's recovery docs (restoring an old DB backup requires the old key, then rerun re-wrap after restore).

**If the KEK is compromised (local):** immediately add a new KEK, restart, re-wrap DEKs/MFA, then rotate every organization's DEK (Section 5.1), rotate all upstream credentials stored in Nexora, revoke all sessions and API tokens (for every user or by forcing password resets/database updates), and audit access logs.

#### 5.2.2 Vault / OpenBao Transit KEK (`NEXORA_KEY_PROVIDER=vault` or UI-managed `auto`)

Prerequisites: Vault/OpenBao reachable over TLS, Transit enabled, a least-privilege token policy (see [security.md §2](security.md#vault-transit-operations-and-policy)), and `NEXORA_STATE_SIGNING_KEY` configured (for `auto` UI mode it is generated automatically in `NEXORA_DATA_DIR` unless supplied). For the optional local Docker Compose Vault (`scripts/vault-local.sh setup`), run `scripts/vault-local.sh unseal` after a Vault container/host restart; keep `.vault-dev/init.json` safe (it contains the unseal key and root token).

**Connecting from the Security UI:** in `auto` mode (default), organization owners on a single-organization deployment can open **Security → Vault connection**, enter address/key name/transit mount/namespace/token/optional CA PEM, and click **Connect Vault** (or **Save connection**). Nexora validates the token with read + encrypt + decrypt checks, saves `/data/key-provider.json` (0600), switches the provider live, and writes `KEY_PROVIDER_CONFIGURED` to the audit log (no token). Existing local-key data stays readable via the legacy local key env while you run step 5; after verifying, remove the local key env/file and restart. In multi-organization deployments or if you prefer no token on the data volume, use the environment-managed steps below (`NEXORA_KEY_PROVIDER=vault`).

##### A. Migrate from the local provider to Vault Transit

1. **Provision the Transit key and token policy** (use a non-root token; prefer Vault Agent/Kubernetes auth writing `NEXORA_VAULT_TOKEN_FILE`):
   ```bash
   vault secrets enable transit   # skip if already enabled
   vault write -f transit/keys/nexora-kek
   vault read transit/keys/nexora-kek   # confirm latest_version and aes256-gcm96
   ```
2. **Generate a separate OAuth state signing key**: `openssl rand -base64 32` → `NEXORA_STATE_SIGNING_KEY`. Do not reuse a master key for this purpose.
3. **Keep the legacy local keyring configured** (`NEXORA_MASTER_KEY` / `NEXORA_MASTER_KEYS` / `*_FILE`) so existing local-wrapped DEKs and MFA secrets stay readable. Set:
   ```bash
   NEXORA_KEY_PROVIDER=vault
   NEXORA_VAULT_ADDR=https://vault.internal:8200
   NEXORA_VAULT_TOKEN_FILE=/run/secrets/vault-token   # or NEXORA_VAULT_TOKEN
   NEXORA_VAULT_KEY_NAME=nexora-kek
   # NEXORA_VAULT_TRANSIT_MOUNT=transit
   # NEXORA_VAULT_NAMESPACE=...
   # NEXORA_VAULT_CA_CERT_FILE=/etc/nexora/vault-ca.pem
   NEXORA_STATE_SIGNING_KEY=<new-base64-key>
   ```
   Rolling-restart backend replicas. Startup fails fast if Vault is unreachable, the token is denied, or the Transit key is missing. Logs show `provider=vault activeMasterKeyId=vault:nexora-kek availableKeyIds=[vault:nexora-kek, mk-1]` (ids only).
4. **Confirm read/write operation**: `GET /api/v1/organizations/{orgId}/security` returns `keyProvider: "vault"` and `activeMasterKeyId: "vault:nexora-kek"`. Existing secrets still reveal (legacy local DEK ids are routed to the local keyring); a new secret creates a `vault:nexora-kek` DEK.
5. **Re-wrap every organization** via **Security → Re-wrap DEKs** or `POST .../security/rewrap-deks`. Each call unwraps legacy local DEKs/MFA secrets with the composite provider and re-wraps them through Vault Transit executed by the active provider. Repeat for every organization. Data ciphertext is unchanged.
6. **Verify no legacy ids remain** before removing local key material:
   ```sql
   SELECT DISTINCT kek_key_id FROM data_encryption_keys
   UNION SELECT DISTINCT mfa_kek_id FROM users WHERE mfa_kek_id IS NOT NULL
   UNION SELECT DISTINCT mfa_pending_kek_id FROM users WHERE mfa_pending_kek_id IS NOT NULL;
   ```
   The query must return only `vault:nexora-kek`. Spot-check reveal and snapshot rollback. Then remove `NEXORA_MASTER_KEY(S)` / local key files from the backend deployment and rolling-restart. Keep the old local key escrowed only for restoring old database backups (a restore containing local-wrapped rows also requires rerunning this migration).
7. **Rollback note:** before step 6 the legacy local key is still present, so reverting `NEXORA_KEY_PROVIDER=local` works only while zero `vault:*` rows exist (i.e. before any re-wrap). After partial re-wrap, keep `provider=vault` + legacy local key until all orgs are re-wrapped.

##### B. Rotate the Transit key version (same key name)

1. Rotate in Vault:
   ```bash
   vault write -f transit/keys/nexora-kek/rotate
   vault read transit/keys/nexora-kek   # latest_version increases
   ```
   New wraps immediately use the new version; old ciphertext remains decryptable while `min_decryption_version` allows the older versions.
2. Re-wrap every organization: **Security → Re-wrap DEKs** or `POST .../security/rewrap-deks`. The endpoint refreshes Vault key metadata once at the start of the request, so rows whose ciphertext is below the latest version are detected even though their key id is still `vault:nexora-kek`; it unwraps and re-wraps those DEKs and member MFA secrets via Transit (data ciphertext untouched). Rows already on the latest version are counted in `deksAlreadyUnderActiveKey`.
3. Verify a second re-wrap pass reports `deksRewrapped: 0` and `mfaSecretsRewrapped: 0` (all current), inspect Vault audit logs, and only then consider raising `min_decryption_version` in Vault. Spot-check reveal and rollback.

##### C. Rotate to a new Transit key name

1. Create the new key (e.g. `nexora-kek-2`) in Vault and update the token policy to allow `read` on `transit/keys/nexora-kek-2` plus `update` on `transit/encrypt/nexora-kek-2` and `transit/decrypt/nexora-kek-2`; **keep the old key and its decrypt permission** until re-wrap completes.
2. Set `NEXORA_VAULT_KEY_NAME=nexora-kek-2` and rolling-restart. `activeKeyId` becomes `vault:nexora-kek-2`; existing `vault:nexora-kek` rows unwrap through the same Vault provider (key id suffix selects the old Transit key name on the same mount).
3. Run `rewrap-deks` for every organization. Verify the SQL query in A.6 now returns only `vault:nexora-kek-2`, then remove old key permissions/retire the old key per Vault retention policy. Changing the Transit mount or Vault cluster is not an in-place migration; use Vault's backup/restore or export/migrate procedures for a new cluster.

**Vault compromise response:** rotate the Transit key (or move to a new key name), run `rewrap-deks` for every organization, then rotate every organization's DEK (Section 5.1) so all data ciphertext is re-encrypted. Revoke/rotate the Vault token and issue a new one, inspect Vault audit devices, rotate all upstream credentials stored in Nexora, revoke all sessions/API tokens, and replace `NEXORA_STATE_SIGNING_KEY` (this invalidates in-flight OAuth state cookies only). If unseal/recovery shares or the Vault storage snapshot were exposed, treat all key versions and wrapped keys as compromised until rotation is complete.

---

## 6. Secret and credential rotation runbooks

### Rotate a variable secret

1. Environment page → row menu → **Rotate secret** (or `POST /environments/{envId}/variables/{varId}/rotate`). Generate a random value or paste the new credential from the upstream provider; set the next reminder if used.
2. A new version is created (`secretRotated: true`), audit `SECRET_ROTATED` recorded, notifications sent to project members (no values), webhooks `environment.updated` emitted.
3. Rotate the credential at the upstream provider and update any systems of record for the same credential; coordinate order to avoid downtime.
4. Developers pull the new version; CI jobs pick it up on the next run.

### Revoke a leaked API token

Dashboard → API Tokens → **Revoke**, or `DELETE /api/v1/tokens/{id}`. Effective on the next request. Check audit for recent `SYNC_PULL`/`SYNC_PUSH` by the token (actor email + `SYNC_*` events) and rotate any secrets that environment contained if the token had read access. Leaked CLI-login tokens are listed as "CLI session" and can be revoked the same way; `nexora logout` on the device also revokes it.

### Remove a team member

Organization → Team → remove. This deletes project memberships and explicit environment grants, revokes organization-bound service tokens, and immediately invalidates access (including their remaining tokens) because permissions are re-evaluated on every request. Also remove or rotate any shared credentials they could reveal.

### Session incidents

Personal Settings → Active sessions → revoke individual sessions or "Revoke others". Changing the password revokes all other sessions; password reset revokes all sessions. Disabling/changing access is immediate on the next request.

### Webhook signing secret

Signing secrets are shown once at creation. To replace one: delete the webhook and create a new one, updating the receiver. A DEK rotation re-encrypts the stored secret but does not change its value.

---

## 7. Incident response checklist

1. **Contain**: isolate affected hosts; revoke sessions/tokens; disable/remove compromised users; pause webhooks if exfiltration is suspected.
2. **Preserve evidence**: export audit logs (`/app/audit` or SQL), application logs by request id, access logs, database/KEK access logs.
3. **Assess scope**:
   - DB dump only → ciphertext + metadata; secrets not exposed unless KEK is also compromised.
   - KEK or backend runtime compromised → treat all secrets as exposed.
4. **Eradicate**: patch host; replace KEK (Section 5.2); rotate DEKs (5.1); rotate upstream credentials; rotate DB password.
5. **Recover**: restore from known-good backup if integrity is in doubt; start with new keys; verify with smoke tests.
6. **Notify**: follow organizational/legal breach notification obligations; use audit evidence to identify accessed secrets and affected customers.
7. **Post-incident**: document timeline, rotate credentials created during recovery, update runbooks, and add detection.

### Database-only compromise verification (to determine whether KEK was also exposed)

- Check secret-manager/secret-file access logs for reads by anyone other than the Nexora service identity.
- Review backend host access logs and process integrity.
- If only the database was exposed, rotate the DB password and consider rotating DEKs anyway as defense in depth; upstream secrets are not directly readable from the dump.

---

## 8. Routine maintenance

- **Expired sessions / reset tokens**: expired rows are ignored by the app but remain in the DB. Periodically prune with a reviewed maintenance job:
  ```sql
  DELETE FROM password_reset_tokens WHERE expires_at < now() - interval '30 days';
  DELETE FROM sessions WHERE expires_at < now() - interval '90 days';
  ```
  Do not prune `audit_logs` unless required by retention policy; export to immutable storage first if you must.
- **Webhook deliveries**: retained for inspection. `PENDING` deliveries can remain if a pod dies between commit and async execution (at-least-once outbox row exists, worker is in-process). Inspect `/webhooks/{id}/deliveries`; failed deliveries notify admins. Prune old `webhook_deliveries` rows by retention policy if needed.
- **PostgreSQL**: autovacuum on (default), monitor bloat on `audit_logs`, `variable_versions`, `environment_version_variables`; archive/retention as above. Version snapshots grow with every change; typical team use is small (see performance measurements).
- **Database statistics**: after bulk imports/rotations run `ANALYZE` if autovacuum lags.
- **Capacity planning**: default limits (1,000 vars/env, 1 MiB imports, 20 env/project, 100 projects/org) bound request work. Snapshot storage is roughly (variables × versions) rows; estimate growth before large rollouts.
- **Rolling upgrades**: see deployment.md. Keep at least one previous image available; back up first.
- **Capability checklist**: health probes green; backups succeed; KEK backup exists and is separate; TLS certificate expiry monitored; audit pipeline forwarding configured if required; team owners ≥2 and MFA enforced by policy.
