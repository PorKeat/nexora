# Nexora CLI (`nexora`)

`nexora` is the cross-platform command-line client for Nexora. It synchronizes
environment variables between a local `.env` file and an Nexora environment
with an optimistic, hash-first protocol:

- `push` uploads only key hashes for planning and only changed values on apply.
- `pull` is conditional (`If-None-Match`); unchanged environments transfer no
  values at all (`304 Not Modified`).
- Local edits are never overwritten silently, and remote deletions are never
  applied without explicit confirmation.
- Secret values are masked in diff output, never printed by commands, and
  blanked in generated `.env.example` files.
- Local writes are atomic (same-directory temp file, `fsync`, `rename`).
- TLS certificate verification is always on; there is no insecure flag.

---

## 1. Requirements and building

- Go **1.24 or newer** (the module targets `go 1.24.0`).
- Dashboard users can open **CLI** (`/app/cli`) for copyable install, login, token, and command snippets prefilled with the current dashboard URL.
- No C compiler is needed: builds use `CGO_ENABLED=0` and produce static
  binaries for Linux, macOS, and Windows (amd64 / arm64).
- Runtime dependencies are limited to `github.com/spf13/cobra` (command line)
  and `golang.org/x/term` (hidden password prompt).

All commands below are run from the repository's `cli/` directory.

```sh
cd cli

# Build for the host platform -> cli/bin/nexora
make build
# equivalent:
CGO_ENABLED=0 go build -o bin/nexora ./cmd/nexora

# Static binaries for linux/darwin/windows (amd64 + arm64) -> cli/dist/
make cross

# Quality gates
make check        # gofmt + go vet + go test
make test         # go test ./...
make vet          # go vet ./...
make fmt          # gofmt -w .
```

Inject a version (the default is `0.1.0`):

```sh
go build -ldflags "-s -w -X github.com/nexora/nexora/cli/internal/cli.Version=1.2.3" \
  -o bin/nexora ./cmd/nexora
# or: make build VERSION=1.2.3
```

`nexora version` and `nexora --version` print `nexora <version>`.

---

## 2. Quick start

```sh
# 1. Authenticate. The password prompt does not echo; the issued CLI token is
#    stored in your per-user config file (0600).
nexora login

# 2. Bind the current directory to a project environment. Creates .nexora.json,
#    protects .env in .gitignore (inside a git work tree), and pulls values when
#    no local .env exists yet.
nexora init --project acme-web --env staging

# 3. Day-to-day workflow
nexora list                # alias of projects: list projects and environments
nexora status              # alias check: local vs remote state, no values
nexora diff                # + added / ~ modified / - removed (secrets masked)
nexora merge               # merge local .env with remote and resolve conflicts
nexora compare --project acme-web --from staging --to production  # remote env vs env, secrets masked
nexora pull                # download values into .env (conditional GET)
#   ... edit .env ...
nexora push                # hash-only plan, then upload only changed values
nexora push --dry-run      # preview a push without applying or changing state

# 4. Run a command with environment values, without touching .env
nexora run -- npm test
nexora run --env production -- ./deploy.sh

# 5. Inspect and manage
nexora whoami
nexora projects
nexora env                 # list environments of the current project
nexora env staging         # switch .nexora.json to another environment
nexora pull                # download the newly selected environment
nexora logout              # revoke and clear the stored token
```

---

## 3. How sync works

### 3.1 Protocol overview

```
                 ┌──────────────────────────────┐
   nexora pull  │ GET /sync/environments/{id}  │  If-None-Match: "<etag>"
                 └──────────────┬───────────────┘
                                │
             304 Not Modified ◄─┼─► 200 { version, etag, variables[] }
             (no values)        │        │
             print "Already     │        ▼
             up to date"       │   write .env.example + .env atomically (0600)
                               │   update base_version / base_etag / base_hash
                               │
   nexora push  ┌─────────────▼────────────────┐
                 │ POST .../{id}/plan           │  { baseVersion, local:[{key,hash}] }
                 └─────────────┬────────────────┘
                               │  added[], modified[], deleted[], conflict?, upToDate?
                 conflict? ────┼──► stop: version conflict (nothing changed)
                               │
                 delete keys? ─┼──► require confirmation (TTY y/N) or --yes
                               │
                 ┌─────────────▼────────────────┐
                 │ POST .../{id}/apply          │  { baseVersion, message?,
                 └─────────────┬────────────────┘    upserts:[changed values only], deletes }
                               │
                 409 VERSION_CONFLICT ──► stop: conflict (nothing applied)
                               │
                 200 { version, etag, changed, added, updated, deleted, unchanged }
                               │
                               ▼
                 update base state + regenerate .env.example
```

Supporting endpoints:

| Command | Endpoint |
| --- | --- |
| `login` | `POST /api/v1/auth/cli/login` |
| `logout` | `POST /api/v1/auth/cli/logout` |
| `whoami` | `GET /api/v1/cli/me` |
| `projects` / `list` / `ls`, `init`, `env`, `run --env` | `GET /api/v1/cli/projects` |
| `merge` | `GET /api/v1/sync/environments/{id}` (unconditional), then `POST .../apply` only when local/merged changes must be uploaded |
| `compare` | `GET /api/v1/cli/projects/{projectId}/compare?base={envId}&target={envId}` |
| `status` | `GET /api/v1/sync/environments/{id}/status` |
| `pull` | `GET /api/v1/sync/environments/{id}` (with `If-None-Match`) |
| `diff` | `GET .../status`, then `GET .../{id}` (only when needed) |
| `push` | `POST .../plan`, then `POST .../apply` |
| `run` | `GET /api/v1/sync/environments/{id}` (unconditional) |

All API requests except CLI login send `Authorization: Bearer <token>`.
API errors have the shape `{"error":{"code","message","details","requestId"}}`
and are printed as `error: <message>`. A `401` adds advice to run
`nexora login` (except for `login` itself, which just reports the failure).
`5xx` errors print the server request ID when available. Request bodies,
tokens, and variable values never appear in error messages.

### 3.2 Local baseline and dirty detection

`.nexora.json` stores a baseline per project directory:

- `base_version` — the environment version last pulled or pushed.
- `base_etag` — the ETag returned for that version.
- `base_hash` — `SHA-256` of the canonical parsed local map, computed as:
  sorted keys, and for each key `key + "\x00" + value + "\n"` (UTF-8 bytes)
  fed into the hash. The empty map hashes to the SHA-256 of empty input
  (`e3b0c442…`). An empty string means "no local file / no baseline".
- `last_synced_at` — RFC 3339 timestamp of the last successful pull/push.

Per-key hashes sent to `/plan` are lowercase hex SHA-256 of the UTF-8 value
bytes.

A local env file is **dirty** when it exists and either has no recorded
baseline (`base_hash` is empty) or its current map hash differs from
`base_hash`. Treating a file with no baseline as unsynced guarantees that a
pre-existing `.env` is never overwritten silently, even right after `init`.
A missing file is never dirty.

### 3.3 `pull`

1. Parse the local env file (if any) and compute dirty state.
2. If the file is dirty and `--force` is not given, exit with an error that
   points to `nexora diff`, `nexora push`, and `nexora pull --force`. No
   network request is made.
   If the file exists but cannot be parsed, the error includes the parser
   message and `--force` overwrites it.
3. Send `If-None-Match: "<base_etag>"` when `base_etag` is non-empty; otherwise
   send the computed ETag `"env-<environmentId>-v<base_version>"`. A conditional
   header is always sent on this first request.
4. On **304 Not Modified**:
   - If a confirmed server baseline is recorded (`base_etag` non-empty) and the
     local file exists: print `Already up to date (v<baseVersion>)` and stop.
     Nothing is overwritten (this is also true with `--force`: the remote is
     unchanged, so there is nothing newer to write).
   - If the local file is **missing** (for example a fresh clone with a
     committed `.nexora.json`) or **no confirmed server baseline is recorded
     yet** (`base_etag` is empty, for example right after switching
     environments), the `304` was answered against a computed ETag. The CLI
     therefore fetches the environment once more without `If-None-Match` and
     materializes the files and baseline from the authoritative response. This
     recreates missing files and replaces a stale file carried over from a
     previous environment, even when the target environment is empty at
     version 0.
5. On **200**:
   - Write `.env.example` atomically (mode `0644`): non-secret values included,
     secret values blank (`KEY=`).
   - Write the local env file atomically (mode `0600`) with header
     `# Managed by Nexora — <project> / <env> (v<version>)` and sorted keys
     formatted canonically.
   - Only after both writes succeed, update `base_version`, `base_etag`,
     `base_hash`, `last_synced_at`, and any renamed project/environment labels
     in `.nexora.json` (mode `0644`).
   - Print `Pulled <Env> v<N> (X variables, Y secrets) -> <file>`.

Write errors leave `.nexora.json` untouched; the local env file is never
partially written. If writing `.env.example` fails (for example the path is a
directory), nothing else is written and the config is unchanged.

A `403 SECRET_REVEAL_FORBIDDEN` means the token owner lacks reveal permission
for an environment that contains secrets; the error is shown and no file is
modified.

### 3.4 `push`

1. Parse and validate the local env file (`<file> not found` or the parser
   error is reported; no network call is made). Keys and sizes are validated
   locally first.
2. `POST .../plan` with `baseVersion` and `[{key, hash}]` — hashes only, never
   values.
3. If `plan.conflict` is true (`base_version != serverVersion`), print a clear
   conflict error (`local base is vN, server is vM`, nothing changed) telling
   you to run `nexora status` and `nexora diff`, save local edits, run
   `nexora pull --force`, and retry. Nothing is refreshed or overwritten.
4. If the plan is up to date: record `base_version = serverVersion`,
   `base_etag = plan.etag`, `base_hash = hash(local map)`, `last_synced_at`,
   regenerate `.env.example`, and print `Already in sync with <Env> v<N> (no changes).`
5. Otherwise print the plan by key names only:

   ```
   Changes for Production (base v3, server v3):
     added (2): API_SECRET, NEW_FLAG
     modified (1): APP_NAME
     deleted (1): PORT
     unchanged: 1
   ```

   With `--dry-run` the command stops here: no apply call, no config or
   `.env.example` changes, exit code 0.
6. If the plan deletes remote keys and `--yes` is not given:
   - Interactive stdin (TTY): prompt
     `Delete N remote variable(s): K1, K2. Continue? [y/N] ` and accept only
     `y`/`yes` (case-insensitive).
   - Non-interactive stdin: fail with exit code 1 and instruct to re-run with
     `--yes`.
   Deletions are never applied silently.
7. `POST .../apply` with `baseVersion`, optional `message`, `upserts` for
   added and modified keys only, and `deletes` (key names only). The CLI never
   sends `isSecret` or `valueType`: the server auto-classifies new keys by
   name and preserves metadata (secret flag, value type) of existing keys.
8. A `409 VERSION_CONFLICT` (for example a concurrent push between plan and
   apply) is reported with the server's version; nothing was applied and no
   local state changes.
9. On success: update `base_version`, `base_etag`, `base_hash`,
   `last_synced_at`, regenerate `.env.example`, and print
   `Pushed to <Env> v<N> (+a ~u -d, =unchanged)`.

### 3.5 Conflicts

Nexora uses optimistic concurrency on a monotonically increasing environment
version. A push whose `base_version` is behind the server is rejected without
side effects (from `plan`, or from `apply` if the environment changed in
between). Resolution:

```sh
nexora status          # see local vs remote state (never prints values)
nexora diff            # review differences; secrets stay masked
cp .env .env.my-edits   # keep your local edits if needed
nexora pull --force    # take the server version as the new baseline
# re-apply the edits you want, then:
nexora push
```

### 3.6 `init` and existing local files

`init` always requires authentication, calls `GET /api/v1/cli/projects`, and
never prompts:

- If there is exactly one project it is selected automatically; otherwise
  `--project <id|slug|name>` is required and the error lists the choices.
- The same rule applies to environments (`--env`).

Before writing `.nexora.json`, `init` checks for an existing
`.nexora.json`; reinitializing requires `--force`.

When the directory is inside a git work tree (`.git` exists in the directory or
an ancestor) and `--no-gitignore` is not set, `init` ensures the repository
root's `.gitignore` ignores `.env` and `.env.*` while keeping
`!.env.example`:

```
# Nexora: keep local environment files out of version control
.env
.env.*
!.env.example
```

- If `.gitignore` already has a simple covering line (`.env`, `/.env`,
  `.env*`, `.env.*`, `*.env`), it is left untouched.
- Otherwise the block is appended to the repository root `.gitignore`
  (preserving existing content); the file is created only inside a git
  repository.
- `.nexora.json` is never added to `.gitignore` (it contains no secrets and
  is meant to be committed).
- Outside a git work tree, or with `--no-gitignore`, nothing is changed.

Initial pull behavior:

| Local env file | Flags | Result |
| --- | --- | --- |
| does not exist | any (unless `--no-pull`) | Pull runs (conditional GET) and writes the file, example, and baseline. |
| exists | `--force` | Pull runs with force and overwrites the file with the remote environment. |
| exists | no `--force` | File is left untouched, **no pull is made**, and the baseline stays `base_version=0`, `base_etag=""`, `base_hash=""`. |
| any | `--no-pull` | No pull. Baseline is empty. |

When an existing file is left untouched, `init` prints:

```
Existing .env left untouched. Run `nexora diff`, then `nexora pull --force` to overwrite or `nexora push` to upload your changes.
```

Why `push` fails in that state: `base_version` is `0` while a populated
environment is usually at a higher version, so `/plan` reports a conflict (no
changes are made). This is intentional: upload your changes only against an
environment you have actually seen. Use `nexora diff` to compare, then
`nexora pull --force` to take the server version (re-applying any local edits
you want to keep) or sync the environment to an empty base first. If the remote
environment is still at version 0, a push from `base_version=0` can succeed.

`--file` selects a different local file (for example `--file .env.production`
or `--file config/.env`). It must be a relative path inside the project
directory. The example path is derived (`.env` → `.env.example`; any other
name gets `.example` appended) and stored in `example_file`.

### 3.7 Switching environments (`nexora env`)

- `nexora env` lists the current environment and all environments of the
  current project with version, counts, access mode, reveal policy,
  capabilities, and ids.
- `nexora env <id|slug|name>` matches case-insensitively among the current
  project's environments and updates `.nexora.json`:
  `base_version=0`, `base_etag=""`, `last_synced_at=""`, and
  `base_hash` = hash of the current local file (or `""` if it is missing).
- Before switching, a dirty local file (including a file with no baseline)
  blocks the switch unless `--force` is given. The local env file itself is
  never modified by `env`.
- The next `nexora pull` downloads the new environment. Because `base_hash`
  was set to the hash of the current local file, that file counts as clean and
  the pull replaces it with the new environment's values; because `base_etag`
  is empty, the pull materializes from an unconditional fetch even if the new
  environment is still at version 0 and the conditional probe returns `304`.
  With `--force`, any un-synced local edits that were present at switch time
  are therefore discarded by the following pull — push them first if you want
  to keep them.
- If the local file was missing at switch time, `base_hash` is empty and the
  next pull simply writes a fresh file.

---

## 4. Command reference

General behavior:

- `nexora --help` lists every command; `nexora <command> --help` shows flags.
- Errors print `error: <message>` on stderr and exit with a non-zero code.
- API base URL resolution:
  - `login`: `--api-url` > `NEXORA_API_URL` > stored global `api_url` > `http://localhost:8080`.
  - `init`: `--api-url` > `NEXORA_API_URL` > existing `.nexora.json` `api_url` (re-init) > stored global `api_url` > default. The resolved URL is stored in `.nexora.json`.
  - Other project commands: `NEXORA_API_URL` > `.nexora.json` `api_url` > stored global `api_url` > default.
  - Global commands (`whoami`, `projects`, `logout`): `NEXORA_API_URL` > stored global `api_url` > default.
- Token resolution: `NEXORA_TOKEN` (never written to disk) > stored token from `login`.
- All project commands (`init`, `pull`, `push`, `status`, `diff`, `env`,
  `run`) require `.nexora.json` in the current directory; a missing file
  produces a helpful error to run `nexora init`.

### `nexora login`

Authenticate with email/password (and MFA if enabled) and store a revocable
CLI token in the user config file.

| Flag | Description |
| --- | --- |
| `--api-url <url>` | API base URL to use and store. |
| `--email <email>` | Account email. Prompted interactively when omitted. |
| `--password-stdin` | Read the password from stdin (required when not interactive). One trailing newline is stripped. |
| `--code <code>` | 6-digit authenticator code or recovery code for MFA accounts. |
| `--token-name <name>` | Name for the issued token. Default `Nexora CLI`. |

- The password is never accepted as a flag, never echoed (hidden terminal
  input), never stored, and never printed.
- Non-interactive: `--email` and `--password-stdin` are required; MFA accounts
  also need `--code`. The CLI never blocks on a prompt without a TTY.
- MFA: if the server replies `401 MFA_REQUIRED` or `INVALID_MFA_CODE` and
  stdin is a TTY, the CLI prompts for a code or recovery code and retries
  exactly once. Non-interactive accounts receive an error explaining `--code`.
- Success prints `Logged in as <name> <email>` and writes `api_url`, `token`,
  `token_prefix`, `email`, `name`, and `token_expires_at` to the global config.
- Failed logins print `error: <server message>` without the "run nexora login"
  advice.

### `nexora logout`

Calls `POST /api/v1/auth/cli/logout` with the stored token (if present) to
revoke it, warns on stderr if revocation fails, clears `token`, `token_prefix`,
`email`, `name`, and `token_expires_at` in the global config (keeping
`api_url`), and prints confirmation (`Logged out. CLI token revoked.`,
`Logged out locally. The server token could not be revoked.`, or
`Not logged in. No stored token to revoke.`). A token supplied through
`NEXORA_TOKEN` is not stored and is not affected; a note is printed when that
variable is set. Logout exits 0 even if server revocation fails.

### `nexora whoami`

`GET /api/v1/cli/me`. Prints name, email, user id, token name/id/type, scopes,
token expiry (with `(expired)` if past), and token project/environment bindings
when present. Never prints the token itself.

### `nexora projects` / `nexora list` / `nexora ls`

`GET /api/v1/cli/projects`. Prints each organization, project (`Name (slug)`,
role, id), and environment row with name, slug, version, variable/secret
counts, access mode, reveal policy, capabilities (`pull`, `write`, `reveal`,
`manage`), and environment id. Prints `No projects found for this account…`
when empty. Never prints values.

### `nexora init`

| Flag | Description |
| --- | --- |
| `--project <id\|slug\|name>` | Project to bind. Auto-selected when only one is available. |
| `--env <id\|slug\|name>` | Environment to bind. Auto-selected when only one is available. |
| `--file <path>` | Local env file path relative to the project directory. Default `.env`. Persisted as `file`. |
| `--api-url <url>` | API base URL to store in `.nexora.json`. |
| `--force` | Allow reinitializing an existing `.nexora.json` and overwrite an existing local env file with the initial pull. |
| `--no-pull` | Skip the initial pull. |
| `--no-gitignore` | Do not touch `.gitignore`. |

See section 3.6 for selection, gitignore, and existing-file behavior. The
command never prompts. Prints a summary (organization, project, environment,
config/env/example paths, gitignore result) followed by the pull result or the
"Existing .env left untouched…" message.

### `nexora pull [--force]`

Downloads the environment and writes the local env file and example atomically.
`--force` allows overwriting a dirty or unparseable local file. See section 3.3.

### `nexora push [--message <text>] [--yes] [--dry-run]`

Uploads local changes using hash-only planning and minimal apply. The message
is recorded with the new version and must not contain secret values (the CLI
never adds values to it). `--yes` confirms remote deletions without a prompt
(required for non-interactive use). `--dry-run` prints the plan and exits 0
without calling apply or modifying local state. See section 3.4.

### `nexora merge [--prefer-local | --prefer-remote] [--dry-run] [--message <text>]`

Compares the local `.env` with the remote environment and merges both sides:

- keys only in local `.env` are uploaded;
- keys only in the remote environment are added to local `.env`;
- keys present on both sides with different values are conflicts — choose local
  or remote for each;
- no keys are ever deleted by merge; the result is the union of both sides.

After a successful merge, `.env`, `.env.example`, `.nexora.json` baseline, and
the remote environment are in sync. The merge uses the remote version as the
optimistic-concurrency base, so a concurrent remote change makes `apply` fail
without modifying local files; re-run `nexora merge`. Missing local `.env`
files are materialized from the remote environment.

Interactive runs prompt for each conflict and show non-secret local/remote
values (secret values stay masked as `•••••••• (secret)`). Non-interactive runs
must specify `--prefer-local` or `--prefer-remote` when conflicts exist. Use
`--dry-run` to preview the merge summary without writing files or uploading
anything. Conflict summaries show key names only; secret values are never
printed. Uploading local-only keys or local-resolved conflicts requires a token
with `sync:write` scope and write + reveal capability in the environment.

### `nexora compare [base] [target]`

Compares two different remote environments in the same project through the CLI
API. The server compares values and never returns secret values; secrets are
rendered as `••••••••`, missing keys as `—`, and non-secret values are
truncated to 60 characters. Output shows base/target versions, summary counts
(`keys · same · changed · only in base · only in target`), and a table with
`KEY`, `STATUS`, `BASE`, `TARGET`, and `TYPE`. Environment and project names may
be ids, slugs, or names. `--project` defaults to `.nexora.json` when run inside
an initialized project. `nexora cmp` is an alias.

### `nexora status`

Also available as `nexora check`. Prints project, environment, environment id, local base version, remote
version, remote ETag, last synced time, remote variable/secret counts, local
file state (`clean`, `modified`, `missing`), and the sync state:

| State | Meaning |
| --- | --- |
| `in sync` | Local file exists, matches the baseline, and remote version equals `base_version`. |
| `local changes (ahead)` | Local file differs from the baseline; remote version matches. |
| `remote changes (behind)` | Local file is clean; remote version differs from `base_version`. |
| `diverged — local and remote changes` | Both local and remote changed. |
| `local file missing` | The local env file does not exist. |

`status` is informational: it exits 0 in every state, even when local and
remote changes diverge. It never prints values.

### `nexora diff`

Compares the local env file with the remote environment:

```
+ KEY=value        key exists only locally
- KEY              key exists only remotely
~ KEY: remote -> local   key exists on both sides with different values
```

- If the local file exists, is clean, and the remote version equals
  `base_version`, the CLI prints `No differences` after only the metadata
  status call — no values are downloaded.
- Otherwise it fetches the full environment and compares maps.
- If the local file is missing, the CLI prints a note and compares an empty
  local set (every remote key appears as `- KEY`).
- Secret values are masked as `••••••••`: any key flagged secret on the
  remote, or matching the conservative name heuristic (`secret`, `password`,
  `passwd`, `token`, `private_key`, `api_key`, `apikey`, `access_key`,
  `accesskey`, `credential`, `dsn`, `database_url`, `connection_string`,
  signing/encryption/master keys, and `_token`, `_pass`, `_pwd`, `_key`
  suffixes/bare names).
- Non-secret values are displayed, truncated to 80 characters with `…`, and
  quoted when they contain whitespace, quotes, `#`, or control characters.
- ANSI colors are used only when stdout is a terminal and `NO_COLOR` is unset.
- Output ends with `Summary: A added, M modified, R removed`.

Exit codes: **0** no differences, **1** differences found, **2** error (API,
config, parse, or flag errors). Error output goes to stderr as `error: …`.

### `nexora env [name] [--force]`

Without an argument: prints the current environment (name, slug, id, base
version) and lists the current project's environments from `/cli/projects`
(marking the current one with `*`). With an argument: switch `.nexora.json` to
the environment matching id, slug, or name (case-insensitive). See section 3.7.
`--force` allows switching despite un-synced local changes.

### `nexora run [--env <name>] -- <command> [args...]`

Fetches the target environment (current `.nexora.json` environment by default,
or the environment selected by `--env <id|slug|name>` within the current
project) and executes `<command>` directly — never through a shell — with the
remote variables merged into the inherited environment. Remote keys override
inherited variables with the same name (case-insensitively on Windows).

- Stdin, stdout, and stderr are inherited by the child process.
- stderr receives `nexora: running `<cmd>` with <Env> v<N> (<n> variables)`
  before execution. Values are never printed.
- The child's exit code is propagated; if the child is terminated by a signal
  the CLI exits with `128 + signal`. Failure to start the command exits 1
  (`command not found: <cmd>` for lookup failures).
- Neither `.nexora.json` nor the local `.env` file is modified, even when
  `--env` differs from the bound environment.
- The separator `--` is recommended and required whenever the child command has
  flags of its own. Flag parsing stops at the first positional argument, so
  `nexora run npm test` also works when the child has no leading flags.

### `nexora version`

Prints `nexora <version>`.

---

## 5. Files and configuration

### 5.1 `.nexora.json` (project config, committed)

Located in the current directory. Mode `0644`, written atomically. It contains
only non-secret metadata: never tokens, never variable values.

| Field | Type | Description |
| --- | --- | --- |
| `project_id` | string | Project UUID. |
| `project_name` | string | Project display name. |
| `project_slug` | string | Project slug. |
| `environment_id` | string | Bound environment UUID (used by all sync calls). |
| `environment_name` | string | Environment display name. |
| `environment_slug` | string | Environment slug. |
| `api_url` | string | API base URL for this project. |
| `base_version` | int64 | Environment version of the last pull/push baseline. |
| `base_etag` | string | ETag for that version (`env-<id>-v<version>`, unquoted). |
| `base_hash` | string | Canonical local map hash of the baseline; `""` when absent/unsynced. |
| `last_synced_at` | string | RFC 3339 UTC timestamp of the last pull/push, or `""`. |
| `file` | string | Local env file path relative to the project directory (default `.env`). |
| `example_file` | string | Example file path relative to the project directory (default `.env.example`). |

Example:

```json
{
  "project_id": "1ab025d7-a875-491b-b123-ae5fbff9ad91",
  "project_name": "Payments API",
  "project_slug": "payments-api",
  "environment_id": "6d65c045-0ffa-40b0-a585-75b869e9177f",
  "environment_name": "Staging",
  "environment_slug": "staging",
  "api_url": "http://localhost:8080",
  "base_version": 3,
  "base_etag": "env-6d65c045-0ffa-40b0-a585-75b869e9177f-v3",
  "base_hash": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
  "last_synced_at": "2026-12-16T13:12:04Z",
  "file": ".env",
  "example_file": ".env.example"
}
```

### 5.2 Global config

`<os.UserConfigDir()>/nexora/config.json`, directory mode `0700`, file mode
`0600`, written atomically:

- macOS: `~/Library/Application Support/nexora/config.json`
- Linux: `$XDG_CONFIG_HOME/nexora/config.json` or `~/.config/nexora/config.json`
- Windows: `%AppData%\nexora\config.json`

| Field | Description |
| --- | --- |
| `api_url` | Last API base URL used by `login`. |
| `token` | CLI token (`nexora_…`) or `""` after logout. Never printed. |
| `token_prefix` | Non-secret token prefix returned by login. |
| `email` | Account email. |
| `name` | Account display name. |
| `token_expires_at` | RFC 3339 token expiry. |

Saving tightens the directory to `0700` and the file to `0600`. No other file
ever receives the token.

### 5.3 Local `.env` format

The parser (used for `.env` and `.env.example`) supports standard dotenv
syntax:

- UTF-8 text with optional UTF-8 BOM; CRLF and lone CR are normalized to LF.
- Blank lines and lines whose first non-space character is `#` are ignored.
- Optional `export ` prefix before `KEY=value` (`export` followed by space or
  tab; `export_ME=…` is an ordinary key).
- Keys must match `^[A-Za-z_][A-Za-z0-9_]{0,127}$`.
- Unquoted values run to end of line; trailing spaces/tabs are trimmed. A `#`
  starts an inline comment when it is preceded by whitespace (`KEY=abc # note`)
  or appears at the start of the value after whitespace (`KEY= # note` →
  empty). `KEY=abc#def` and `KEY=#abc` keep the `#` as part of the value.
- Single-quoted values are literal (no escapes), may span lines, and keep
  everything until the closing quote.
- Double-quoted values support escapes `\n`, `\r`, `\t`, `\\`, `\"`, `\$`,
  `\'`, `\uXXXX` (including surrogate pairs such as `\uD83D\uDE00`), and a
  backslash followed by an actual newline (line continuation: both characters
  are removed). Raw newlines inside double quotes are preserved. Unknown
  escapes and invalid unicode escapes are syntax errors.
- After a closing quote only spaces/tabs and an optional `# comment` are
  allowed.
- `KEY=` is an empty value.
- **No variable interpolation**: `$HOME` stays the literal text `$HOME`.
- Duplicate keys are rejected. The error lists the key names and their line
  numbers (`duplicate keys: FOO (lines 1 and 5)`).
- Malformed input reports the line number and a generic reason without echoing
  file content, so malformed secret lines are not leaked in errors. Invalid
  keys are named only when the name uses a safe identifier charset.
- Limits: local file at most **1 MiB**; each value at most **64 KiB**
  (65,536 UTF-8 bytes); values must be valid UTF-8.

Canonical formatting (used when writing `.env`/`.env.example`): keys are
sorted; a value is written unquoted when it is non-empty and all characters are
in `[A-Za-z0-9_./:@+,%=-]`; otherwise it is double-quoted with escapes for
`\`, `"`, newline (`\n`), carriage return (`\r`), and tab (`\t`). The parser and
formatter round-trip every valid value, including empty values, spaces,
quotes, `#`, `$`, backslashes, control characters, and multi-line values.

### 5.4 Generated `.env` and `.env.example`

`.env` begins with:

```
# Managed by Nexora — <project> / <env> (v<version>)
```

`.env.example` begins with the same header plus
`# Example file generated by Nexora. Secret values are blank.` and contains
every key sorted; secret values are written as `KEY=` and non-secret values
are included. The `.env` file is mode `0600`; `.env.example` is `0644`.

Secret classification for `.env.example`:

- On `pull`, the server's `isSecret` flag for each variable is used.
- On `push`, the CLI has no per-key secret flags (the plan/apply responses do
  not include them). It blanks values whose names match the conservative local
  heuristic, and additionally keeps blank any key that was blank in the
  existing `.env.example` (so a variable manually classified as secret on the
  server with a non-secret-looking name stays blank).

---

## 6. Environment variables

| Variable | Effect |
| --- | --- |
| `NEXORA_API_URL` | Overrides the API base URL for every command. Takes precedence over stored config (and over `.nexora.json` `api_url` for project commands); `login --api-url` and `init --api-url` flags take precedence over it. |
| `NEXORA_TOKEN` | Overrides the stored CLI token without writing it to disk. Useful in CI. `logout` never clears or modifies it. |
| `NO_COLOR` | When set (non-empty or empty), disables ANSI colors in `diff`. Colors are also disabled whenever stdout is not a terminal. |

---

## 7. Exit codes

| Command | Code | Meaning |
| --- | --- | --- |
| all | 0 | Success. |
| all | 1 | General error: API error, authentication required, missing/invalid config, invalid local file, conflict, refused overwrite, unconfirmed deletion, usage error. |
| `diff` | 0 | No differences. |
| `diff` | 1 | Differences found (diff lines were printed to stdout). |
| `diff` | 2 | Error (API, project config, local parse, flags). |
| `status` | 0 | Always, once the report is printed (including diverged states). |
| `run` | child code | The child's exit code is propagated as-is (128+signal when terminated by a signal). `run` itself exits 1 for setup failures such as a missing command. |

---

## 8. CI usage

CI jobs are non-interactive: the CLI never prompts without a TTY and instead
fails with an actionable error.

```yaml
# Example GitHub Actions step
- name: Sync environment
  env:
    NEXORA_API_URL: https://nexora.example.com
    NEXORA_TOKEN: ${{ secrets.NEXORA_TOKEN }}   # never written to disk
  run: |
    # .nexora.json is committed in the repository
    nexora pull
    nexora run -- npm run build
```

Guidelines:

- **Token**: create a CLI/service token in Nexora and expose it as
  `NEXORA_TOKEN` (or run `nexora login --email … --password-stdin --code …`
  with the password piped from a secret; never pass passwords on the command
  line). `NEXORA_TOKEN` takes precedence over any stored token and is never
  persisted by the CLI.
- **API URL**: set `NEXORA_API_URL` (or store it in `.nexora.json` during
  `init`). HTTPS with normal certificate verification is recommended outside
  local development.
- **Read-only tokens**: a token with only read scope (`sync:read`) can run
  `projects`/`list`, `whoami`, `init`, `env`, `status`/`check`, `diff`,
  `compare`, `pull`, and `run`. `merge --dry-run` also works read-only, while a
  real `merge` that needs to upload local-only keys or local-resolved conflicts
  requires `sync:write` plus write and reveal capability. `push` (including
  `--dry-run`, whose plan endpoint enforces write capability on the server)
  requires write access and reveal capability on environments that contain
  secrets; read-only tokens receive `403` errors. `compare` never returns secret values, so it works with
  `sync:read` even when the token owner cannot reveal secrets; environment-bound
  tokens can only compare their bound environment and are rejected for a
  different target.
- **`push` in CI**: deletions require `--yes`; without it the push fails before
  calling apply. Use `--dry-run` first to review the plan, and `--message` to
  record context.
- **Stale checkout**: if `.nexora.json` has an old `base_version`, the push is
  rejected as a conflict. Run `nexora pull --force` (or `nexora pull` if the
  local `.env` is absent) before pushing, or run the job without committing
  `.nexora.json` and initialize a scratch directory with
  `nexora init --project … --env … --no-pull`, then `nexora pull`.
- **Fresh clone**: `.nexora.json` is committed, `.env` is not. `nexora pull`
  detects the missing local file, fetches values even when the remote ETag
  matches the recorded one, and writes `.env` at mode `0600`.

---

## 9. Security properties

- **No secret values in output or logs**: commands never print variable
  values. `status`, merge summaries, and plan output show key names/counts
  only; `diff` and interactive merge conflict prompts mask secrets as
  `••••••••`; errors never include request or response bodies, tokens, or local
  file contents.
- **Passwords and tokens**: passwords are read from stdin or a hidden prompt
  (`term.ReadPassword`), never from argv flags, never echoed, never stored.
  Tokens are stored only in the global config file (`0600` inside a `0700`
  directory) and are never printed. `NEXORA_TOKEN` stays in memory only.
- **File permissions**: global config directory `0700`, global config `0600`,
  local `.env` `0600`, `.nexora.json` and `.env.example` `0644`.
- **Atomic writes**: local env files, example files, and both config files are
  written to a same-directory temporary file, flushed with `fsync`, and renamed
  into place; directories are best-effort `fsync`ed. Readers never see a
  partial file. On pull, `.nexora.json` is only updated after both file writes
  succeed, and the local env file is never written partially.
- **Protecting local secrets**: dirty or unparseable local env files are never
  overwritten by `pull`, `init` (without `--force`), or `env` switching. A
  file with no recorded baseline is treated as unsynced. `init` adds
  `.env`/`.env.*`/`!.env.example` to the repository `.gitignore` so a pulled
  `.env` is not committed by accident; `.nexora.json` contains only metadata
  and hashes.
- **Deletion safety**: remote deletions require either an interactive `y`/`yes`
  confirmation or `--yes`; non-interactive runs fail closed.
- **Hash-first planning**: `/plan` receives only key names and SHA-256 hashes;
  `/apply` sends only added/modified values and deleted key names. `isSecret`
  and `valueType` are not sent, so the client cannot override server-side
  classification.
- **TLS**: the API client uses Go's `net/http` defaults with system roots and
  hostname verification. There is deliberately no `--insecure` or
  skip-verify option. `api_url` accepts only `http` and `https` URLs.
- **Conditional pulls**: unchanged environments return `304` with no values,
  reducing secret exposure over the wire and in logs.
- **`nexora run`**: executes the child directly (no shell), passes values only
  through the child's environment, and prints only the command, environment
  name, version, and variable count.
- **Expired tokens**: the server rejects expired tokens with `401`; the CLI
  reports the error and advises `nexora login`. The stored expiry is shown by
  `whoami`. Revoked tokens stop working immediately after `nexora logout`.
- **Auditing**: pull, plan/apply, login, and logout are recorded by the Nexora
  server; the CLI adds no extra logging or telemetry.

---

## 10. Limitations and notes

- **Pull `--force` does not rewrite an unchanged remote.** If the local file
  is dirty but the remote is still at the recorded version, the conditional
  request returns `304` and `pull --force` prints `Already up to date` without
  rewriting the local file (there is no newer remote content to write).
  Restore the file from version control or a backup, or delete the local file
  and run `nexora pull` again: the missing-file fallback fetches the current
  values and recreates it atomically.
- **`push` cannot record deletions without reveal access.** Both plan and apply
  require write and secret-reveal capability on environments containing
  secrets; read-only tokens receive `403` errors from the server.
- **`.env.example` on push uses a heuristic.** Plan/apply responses do not
  include per-key secret flags, so push regenerates the example using the
  secret-name heuristic plus keys that were blank in the previous example.
  Run `nexora pull` to regenerate the example from authoritative server flags.
  If `.env.example` is deleted and an existing variable is marked secret on the
  server under a non-secret-looking name, a push-generated example can include
  that value; keep `.env.example` tracked or run a pull.
- **Existing `.env` right after `init`**: the baseline is empty until you pull
  or push. `push` against an environment whose version is greater than 0 is
  rejected as a conflict by design (see section 3.6); use `nexora diff` and
  `nexora pull --force` first.
- **Parser strictness**: no variable interpolation, no `KEY = value` with
  spaces around `=` (the key would be invalid), no duplicate keys, no
  unquoted multi-line values, no `export` without an assignment, and only the
  documented escapes inside double quotes. Syntax errors report line numbers
  without content.
- **Single environment per directory**: `.nexora.json` binds one project and
  one environment. Use multiple directories, `--file` variants with separate
  project directories, or `nexora run --env <name>` to target another
  environment without changing the binding.
- **Push limit**: at most 1,000 local variables per push (enforced by the
  server); the CLI checks the count before calling plan.
- **Hash collisions on the baseline hash**: `base_hash` uses the documented
  SHA-256 over `key\0value\n` for local dirty detection only; it is not a
  security boundary.
- **Retry behavior**: the CLI does not automatically retry failed requests or
  resolve conflicts; every conflict is reported and left for the user to
  resolve explicitly.
- **`nexora` never prompts for `init`**: in both TTY and non-TTY sessions,
  ambiguous project/environment selection fails with a list of choices.
- **Colored diff**: colors depend on stdout being a terminal; piping output
  automatically disables them. `NO_COLOR` disables them too.

---

## 11. Development

```sh
cd cli
gofmt -w .
go vet ./...
go test ./...

# targeted test suites
go test ./internal/env ./internal/diff ./internal/config ./internal/api ./internal/sync ./internal/cli
```

Package layout:

| Path | Responsibility |
| --- | --- |
| `cmd/nexora` | `main` entry point. |
| `internal/cli` | Cobra commands, prompts, exit codes, error presentation. |
| `internal/sync` | Pull/push/status/diff/init/env/run orchestration; unit-tested against `httptest` fake API servers. |
| `internal/api` | HTTP client, DTOs, structured error parsing, ETag helpers, TLS-verified transport. |
| `internal/config` | Global config (`0700`/`0600`) and `.nexora.json` (`0644`) load/save. |
| `internal/env` | Dotenv parser/formatter, hashing, `.env.example` generation, secret-name heuristic, atomic writes, environment merging. |
| `internal/diff` | Local-vs-remote diff model, secret masking, rendering. |

Tests cover dotenv parsing (quotes, escapes, comments, multi-line values,
`export`, duplicates, malformed input without content leaks), formatter
round-trips, hashing, atomic writes and file permissions, diff masking and
truncation, config permissions, API error parsing, HTTP request shapes, and
full sync flows (pull 304/fallback, dirty protection, init with existing
`.env`, gitignore handling, plan/apply conflicts, deletion confirmation,
environment switching, run target resolution) using `httptest` servers.
