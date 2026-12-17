#!/usr/bin/env bash
set -euo pipefail

# Local development helper for the optional Docker Compose Vault service.
# Secrets (unseal key, root token, scoped Transit token) are stored only under
# the git-ignored .vault-dev/ directory with 0600 permissions.
#
# Usage:
#   scripts/vault-local.sh up       Start Vault and unseal it (initializes on first run).
#   scripts/vault-local.sh setup    Up + enable Transit key/policy/token + update local .env.
#   scripts/vault-local.sh unseal   Start Vault if needed and unseal after a restart.
#   scripts/vault-local.sh status   Show initialized/sealed state (no secrets).

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO"

VAULT_CONTAINER="nexora-vault"
STATE_DIR="$REPO/.vault-dev"
INIT_FILE="$STATE_DIR/init.json"
TOKEN_FILE="$STATE_DIR/token"

VAULT_PORT="$(grep -E '^VAULT_PORT=' "$REPO/.env" 2>/dev/null | tail -1 | cut -d= -f2- || true)"
VAULT_PORT="${VAULT_PORT:-8200}"
VAULT_HTTP="http://127.0.0.1:${VAULT_PORT}"

start_container() {
  docker compose --profile vault up -d vault >/dev/null
  for _ in $(seq 1 30); do
    if curl -fsS "$VAULT_HTTP/v1/sys/seal-status" >/dev/null 2>&1; then
      return 0
    fi
    sleep 1
  done
  echo "Vault did not become reachable at $VAULT_HTTP" >&2
  exit 1
}

seal_field() {
  curl -fsS "$VAULT_HTTP/v1/sys/seal-status" | python3 -c '
import json,sys
value = json.load(sys.stdin).get(sys.argv[1])
print(str(value).lower() if isinstance(value, bool) else value)
' "$1"
}

ensure_initialized() {
  mkdir -p "$STATE_DIR"
  chmod 700 "$STATE_DIR"
  if [ -s "$INIT_FILE" ]; then
    return 0
  fi
  if [ "$(seal_field initialized)" = "true" ]; then
    echo "Vault is already initialized, but $INIT_FILE is missing. Restore the unseal key/init file before continuing." >&2
    exit 1
  fi
  local tmp
  tmp="$(mktemp "$STATE_DIR/init.XXXXXX")"
  docker exec -e VAULT_ADDR=http://127.0.0.1:8200 "$VAULT_CONTAINER" \
    vault operator init -key-shares=1 -key-threshold=1 -format=json >"$tmp"
  chmod 600 "$tmp"
  mv "$tmp" "$INIT_FILE"
  echo "Initialized local Vault; unseal key and root token saved to $INIT_FILE (0600)."
}

ensure_unsealed() {
  ensure_initialized
  if [ "$(seal_field sealed)" = "false" ]; then
    return 0
  fi
  local body
  body="$(python3 - "$INIT_FILE" <<'PY'
import json, sys
data = json.load(open(sys.argv[1]))
for field in ("unseal_keys_b64", "keys_base64", "unseal_keys_hex", "keys"):
    keys = data.get(field)
    if keys:
        print(json.dumps({"key": keys[0]}))
        raise SystemExit(0)
raise SystemExit("No unseal key found in init file")
PY
)"
  printf '%s' "$body" | curl -fsS -X PUT -H 'Content-Type: application/json' --data-binary @- \
    "$VAULT_HTTP/v1/sys/unseal" >/dev/null
  if [ "$(seal_field sealed)" != "false" ]; then
    echo "Vault failed to unseal" >&2
    exit 1
  fi
}

root_token() {
  python3 - "$INIT_FILE" <<'PY'
import json, sys
print(json.load(open(sys.argv[1]))["root_token"])
PY
}

configure_vault() {
  local root
  root="$(root_token)"

  local mounts has_transit
  mounts="$(curl -fsS -H "X-Vault-Token: $root" "$VAULT_HTTP/v1/sys/mounts")"
  has_transit="$(printf '%s' "$mounts" | python3 -c '
import json, sys
data = json.load(sys.stdin).get("data", {})
print("yes" if "transit/" in data else "no")
')"
  if [ "$has_transit" != "yes" ]; then
    curl -fsS -X POST -H "X-Vault-Token: $root" -H 'Content-Type: application/json' \
      -d '{"type":"transit"}' "$VAULT_HTTP/v1/sys/mounts/transit" >/dev/null
  fi

  local key_code
  key_code="$(curl -sS -o /dev/null -w '%{http_code}' -H "X-Vault-Token: $root" \
    "$VAULT_HTTP/v1/transit/keys/nexora-kek")"
  if [ "$key_code" != "200" ]; then
    curl -fsS -X POST -H "X-Vault-Token: $root" -H 'Content-Type: application/json' \
      -d '{"type":"aes256-gcm96"}' "$VAULT_HTTP/v1/transit/keys/nexora-kek" >/dev/null
  fi

  local policy_body
  policy_body="$(python3 - <<'PY'
import json
policy = '''path "transit/keys/nexora-kek" {
  capabilities = ["read"]
}
path "transit/encrypt/nexora-kek" {
  capabilities = ["update"]
}
path "transit/decrypt/nexora-kek" {
  capabilities = ["update"]
}
'''
print(json.dumps({"policy": policy}))
PY
)"
  printf '%s' "$policy_body" | curl -fsS -X PUT -H "X-Vault-Token: $root" \
    -H 'Content-Type: application/json' --data-binary @- \
    "$VAULT_HTTP/v1/sys/policies/acl/nexora-transit" >/dev/null

  local token=""
  if [ -s "$TOKEN_FILE" ]; then
    local existing
    existing="$(cat "$TOKEN_FILE")"
    local lookup_code
    lookup_code="$(curl -sS -o /dev/null -w '%{http_code}' -H "X-Vault-Token: $existing" \
      "$VAULT_HTTP/v1/auth/token/lookup-self")"
    if [ "$lookup_code" = "200" ]; then
      token="$existing"
    fi
  fi
  if [ -z "$token" ]; then
    local create_body
    create_body="$(curl -fsS -X POST -H "X-Vault-Token: $root" -H 'Content-Type: application/json' \
      -d '{"policies":["nexora-transit"],"orphan":true,"ttl":"87600h"}' \
      "$VAULT_HTTP/v1/auth/token/create")"
    token="$(printf '%s' "$create_body" | python3 -c '
import json, sys
print(json.load(sys.stdin)["auth"]["client_token"])
')"
    printf '%s' "$token" >"$TOKEN_FILE"
    chmod 600 "$TOKEN_FILE"
  fi
}

update_env() {
  local token
  token="$(cat "$TOKEN_FILE")"
  VAULT_TOKEN_VALUE="$token" python3 - "$REPO/.env" <<'PY'
import base64, os, secrets, sys

path = sys.argv[1]
try:
    lines = open(path, encoding="utf-8").read().splitlines()
except FileNotFoundError:
    lines = []

existing = {}
for line in lines:
    stripped = line.lstrip()
    if stripped.startswith("#") or "=" not in line:
        continue
    key, value = line.split("=", 1)
    existing[key.strip()] = value.strip()

updates = {
    "COMPOSE_PROFILES": "vault",
    "NEXORA_KEY_PROVIDER": "vault",
    "NEXORA_VAULT_ADDR": "http://vault:8200",
    "NEXORA_VAULT_TRANSIT_MOUNT": "transit",
    "NEXORA_VAULT_KEY_NAME": "nexora-kek",
    "NEXORA_VAULT_TOKEN": os.environ["VAULT_TOKEN_VALUE"],
}
if not existing.get("NEXORA_STATE_SIGNING_KEY"):
    updates["NEXORA_STATE_SIGNING_KEY"] = base64.b64encode(secrets.token_bytes(32)).decode()

seen = set()
out = []
for line in lines:
    stripped = line.lstrip()
    if not stripped.startswith("#") and "=" in line:
        key = line.split("=", 1)[0].strip()
        if key in updates:
            if key not in seen:
                out.append(f"{key}={updates[key]}")
                seen.add(key)
            continue
    out.append(line)
for key, value in updates.items():
    if key not in seen:
        out.append(f"{key}={value}")
open(path, "w", encoding="utf-8").write("\n".join(out) + "\n")
PY
  chmod 600 "$REPO/.env"
}

case "${1:-}" in
  up)
    start_container
    ensure_unsealed
    echo "Vault is running and unsealed at $VAULT_HTTP"
    ;;
  unseal)
    start_container
    ensure_unsealed
    echo "Vault is unsealed at $VAULT_HTTP"
    ;;
  setup)
    start_container
    ensure_unsealed
    configure_vault
    update_env
    echo "Vault Transit key nexora-kek and policy nexora-transit are ready."
    echo "Scoped token stored at $TOKEN_FILE (0600); local .env updated for NEXORA_KEY_PROVIDER=vault."
    echo "Legacy local NEXORA_MASTER_KEY(S) were kept for migration. Restart the backend, then run"
    echo "Security -> Re-wrap DEKs for every organization, verify, and remove legacy local key material."
    ;;
  status)
    curl -fsS "$VAULT_HTTP/v1/sys/seal-status" | python3 -c '
import json, sys
d = json.load(sys.stdin)
print("initialized=%s sealed=%s version=%s" % (d.get("initialized"), d.get("sealed"), d.get("version")))
'
    ;;
  *)
    echo "Usage: $0 {setup|up|unseal|status}" >&2
    exit 1
    ;;
esac
