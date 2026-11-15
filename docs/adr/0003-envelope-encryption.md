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

## Consequences

- A database-only compromise does not reveal secret values, but exposes non-secret configuration, metadata, wrapped DEKs, and hashes. This is documented honestly; Nexora is not zero-knowledge.
- Database backups and KEK backups must be protected separately. Losing the KEK is unrecoverable.
- The backend process holds plaintext transiently during authorized operations and is the highest-value runtime component; host hardening, least privilege, and TLS are mandatory.
- Re-encryption touches all snapshot rows for an organization; for very large histories this can be moved to batched background jobs while reusing the same key states.
