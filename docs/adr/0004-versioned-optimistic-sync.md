# ADR 0004 — Versioned, hash-planned, optimistic synchronization

- Status: Accepted
- Date: 2026-12-16

## Context

Developers need fast, low-bandwidth synchronization between local `.env` files and central environments. Two developers may edit the same environment concurrently. Accidental overwrites, downloading unchanged environments, uploading entire files, and leaking secrets in conflict output must all be prevented. Local parsing and validation should stay in the Go CLI.

## Decision

- Every environment has `version` (starting at 0) and ETag `"env-{id}-v{version}"`. Every applied change increments the version in the same transaction as variable mutations, snapshots (`environment_version_variables`), per-key change records (`variable_versions`), audit entries, and notifications.
- Writers lock the environment row with `SELECT … FOR UPDATE`; pushes must supply the `baseVersion` they last synced. Mismatch returns `409 VERSION_CONFLICT`; no automatic merge or overwrite occurs.
- Pull: `GET /api/v1/sync/environments/{id}` supports `If-None-Match`; matching ETags return `304` with no values. Response includes all values for authorized reveal-capable principals. Full pulls are audited.
- Push is two-phase:
  1. `POST …/plan` sends `{baseVersion, local:[{key, sha256(value)}]}`. The server compares hashes against decrypted current values and returns `added`, `modified`, `deleted`, counts, and conflict state without returning server values.
  2. `POST …/apply` sends `{baseVersion, upserts:[{key,value,isSecret?}], deletes:[…]}` containing only changed values. The server re-locks, re-validates `baseVersion`, validates inputs, determines secret classification for new keys, and applies atomically.
- Sync write operations require write access plus reveal capability, because `plan` could otherwise act as a hash oracle for secret values. Deliberate design trade-off documented in security docs; read-only CI tokens remain the recommended deployment credential.
- The CLI keeps `.nexora.json` (non-secret sync state: project/environment ids, API URL, baseVersion, baseHash, local file path, last sync) and computes local dirty state from canonical parse + hash. Pull refuses to overwrite dirty files without `--force`. Deletions in push require confirmation or `--yes`.
- Files are written via same-directory temp file, mode `0600`, `fsync`, atomic rename. `.env.example` contains keys with empty values. `init` adds `.env` to `.gitignore` when needed.
- Sync hash algorithm: lowercase hex SHA-256 of the UTF-8 value bytes; only values are hashed (key match is separate). No hashes are persisted server-side.

## Consequences

- Normal pushes use two small round trips. Unchanged pulls transfer no value payload.
- Conflict detection is exact for concurrent writers; resolution is explicit (diff/pull/re-apply), which is safer than silent merges for secrets.
- The single-process CLI model works across Linux, macOS, and Windows with Go's standard library atomic file operations.
- Future enhancements could add a three-way merge UI, but it must preserve the no-silent-overwrite invariant.
