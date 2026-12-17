# Local development Vault for Nexora (persistent file storage).
# LOCAL USE ONLY: TLS is disabled on a loopback-published port for developer
# convenience. Production Vault/OpenBao must use TLS, proper storage/HA, and
# unseal/auto-unseal + backup procedures (see docs/deployment.md section 4.2).
ui = false
disable_mlock = true

storage "file" {
  path = "/vault/file"
}

listener "tcp" {
  address = "0.0.0.0:8200"
  tls_disable = true
}

api_addr = "http://vault:8200"
cluster_addr = "http://vault:8201"
default_lease_ttl = "168h"
max_lease_ttl = "87600h"
