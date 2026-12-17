# ADR 0003 — In-process envelope encryption with external KEK

- Status: Accepted
- Date: 2026-12-16

## Context

Secret values must never be stored in plaintext in PostgreSQL. The initial deployment must not require Vault or an external KMS, but the design should allow an external KMS/Vault adapter later. Key rotation must be possible without rewriting application code or exposing key material to the database, frontend, or CLI.

## Decision

- Implement a `secrets` module with two responsibilities: `MasterKeyRing` (KEK loading/key ids) and `KeyManagementService` / `EnvelopeCryptoService` (DEK lifecycle + AES-256-GCM).
- KEK: 256-bit keys loaded from environment variables or a mounted secret file, supporting multiple key ids and an active id. Fail fast if missing/invalid. Never stored in PostgreSQL or images.
- DEK: random 256-bit per-organization keys, wrapped with the active KEK using AES-256-GCM and stored only wrapped in `data_encryption_keys`. Active and retired states support rotation.
- Secret values use AES-256-GCM with random 96-bit nonces and AAD `nexora:v1:{orgId}:{purpose}:{logicalKey}`. Snapshots duplicate ciphertext; rollbacks re-encrypt under the active DEK. Webhook signing secrets use a distinct purpose. MFA secrets are KEK-encrypted directly because they are not organization-scoped.
- Unwrapped DEKs are cached only in process memory for 10 minutes, bounded and zeroed on eviction/shutdown.
- DEK rotation re-encrypts live secrets, snapshots, and webhook secrets transactionally. KEK rotation re-wraps DEKs under the new active KEK (and re-encrypts user-scoped MFA secrets wrapped by old key ids) and retires the old keyring entry after verification.
- The `KeyManagementService` interface is the seam for a future external KMS/Vault adapter.

## Addendum — 2026-12-17: pluggable KeyProvider and Vault Transit implementation

- Implemented the `KeyProvider` seam (`src/main/java/com/nexora/secrets/provider/`): `LocalKeyProvider` keeps the existing env/file AES-256-GCM keyring behavior byte-for-byte compatible; `VaultTransitKeyProvider` calls HashiCorp Vault / OpenBao Transit `encrypt`/`decrypt` so raw KEK material never enters Nexora; `CompositeKeyProvider` routes wraps to the active provider and unwraps by key-id ownership (`vault:*` vs local ids) so legacy local-wrapped DEKs and MFA secrets stay readable during migration.
- Provider selected by `NEXORA_KEY_PROVIDER=local` (default) or `vault`; unknown values fail startup. Startup validates the Vault address/key/token and reads key metadata (latest version). Vault requests use TLS with optional `NEXORA_VAULT_CA_CERT_FILE`, no redirects, bounded timeouts, and token from env or file read per request.
- Because Transit `encrypt`/`decrypt` does not accept AEAD AAD, the wrapped plaintext envelope includes a 4-byte big-endian AAD length + AAD bytes; decrypt verifies the AAD in constant time. AES-256-GCM data encryption and per-org DEK design are unchanged.
- `isCurrentWrap` + `refreshActiveKey` extend the seam so a re-wrap pass detects both key-id rotation and Vault Transit key-version rotation (ciphertext `vault:vN:` below the refreshed latest version), including MFA secrets whose `mfa_kek_id` equals the active `vault:<name>`. The MFA candidate query now loads all members with MFA secrets and lets the service decide per row.
- OAuth state signing moved to `StateSigningKey`: uses `NEXORA_STATE_SIGNING_KEY` when set; local provider falls back to the active local KEK for compatibility; remote providers require the explicit key even if a legacy local keyring is present.
- `POST /organizations/{id}/security/rewrap-deks` works unchanged for local rotation and becomes the migration and rotation tool for Vault Transit (local → Vault, Transit key version rotation, key-name migration on the same mount). The Security overview returns `keyProvider` alongside key ids and provider type.
- Trade-offs: Vault Transit adds an external availability dependency for wrap/unwrap operations and requires TLS/token/backup discipline for Vault itself. `CompositeKeyProvider` does not support a legacy Vault provider under a local active provider (downgrade after partial migration); changing the Transit mount or Vault cluster is not an in-place migration. Unit/integration tests use an in-process mock Vault HTTP server; a live Vault/OpenBao staging drill remains an operator step.

## Addendum — 2026-12-17: UI-managed Vault connection and first-run setup

- `NEXORA_KEY_PROVIDER=auto` is now the default. `KeyProviderManager` initializes at startup in this order: saved UI connection (`NEXORA_DATA_DIR/key-provider.json`), Vault env vars, local env keyring, or unconfigured setup mode when the database has no encrypted rows/docs. `local`/`vault` explicit modes remain strict deployment-managed configuration and are read-only in the UI.
- Organization owners on single-organization instances (or the user who first connected Vault) can `PUT /api/v1/organizations/{orgId}/security/key-provider/vault` from **Security → Vault connection** in `auto` mode. The backend builds the Vault provider, runs `validate()` plus a wrap/unwrap self-test, persists the token/optional CA PEM in 0600 files in the persistent backend data directory (never PostgreSQL, never returned by APIs), swaps the active provider without restart, clears the DEK cache, and audits `KEY_PROVIDER_CONFIGURED` with non-secret metadata.
- A stored UI config that is unreachable/invalid at startup starts the app in degraded mode with an error surfaced on Security so the owner can correct it; encryption operations fail until reconnected. Blank token/CA fields on update preserve saved values. State signing keys for `auto` without a local master key are generated and persisted to `NEXORA_DATA_DIR/state-signing.key` (0600). Docker Compose mounts `nexora_backend_data` at `/data`; multi-replica production deployments should share a protected volume or use env-managed Vault config.

## Consequences

- A database-only compromise does not reveal secret values, but exposes non-secret configuration, metadata, wrapped DEKs, and hashes. This is documented honestly; Nexora is not zero-knowledge.
- Database backups and KEK backups must be protected separately. Losing the KEK is unrecoverable.
- The backend process holds plaintext transiently during authorized operations and is the highest-value runtime component; host hardening, least privilege, and TLS are mandatory.
- Re-encryption touches all snapshot rows for an organization; for very large histories this can be moved to batched background jobs while reusing the same key states.
