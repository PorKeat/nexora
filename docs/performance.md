# Performance Measurements

> Measured on 2026-12-16, not projected. Raw numbers are in [`performance-results.json`](performance-results.json). Re-run the benchmark yourself with the command in §6; results vary by hardware, JVM warm-up, dataset, and storage.
>
> Historical baseline note: these numbers were captured on the previous Spring Boot 3.5.16 / Maven build before the Spring Boot 4.2 / Gradle migration and feature-first package refactor. The REST contract, schema, and algorithms are unchanged; re-run the benchmark on the current build before using these figures as capacity targets.

## 1. Environment and workload

| Item | Value |
|---|---|
| Host | Apple Silicon macOS (single machine); client, backend, and PostgreSQL share the host |
| Backend | Packaged `nexora-backend-1.0.0.jar`, Java 25 (GraalVM 25.0.2), Spring Boot 3.5.16, HikariCP pool 10, single replica, HTTP loopback (TLS terminated in production adds handshake/connection overhead, amortized by keep-alive) |
| Database | PostgreSQL 17.12 in Docker (`postgres:17-alpine`), default configuration, localhost network |
| Load generator | Node.js 22.23.4 `fetch` (keep-alive not tuned), 3 warm-up calls before each measured batch |
| Dataset | 1 organization, 1 project, 1 environment, **200 variables (170 config, 30 secrets)**, version 1; 30 audit events grow as pulls/operations run |
| Auth paths exercised | Cookie session (list/dashboard/project/audit), bearer CLI token (status/pull/plan/apply) |

```bash
# Reproduce:
node --version            # v22+
docker compose up -d postgres backend   # or local backend jar on :8080
BASE_URL=http://localhost:8080 node scripts/benchmark.mjs > docs/performance-results.json
```

The benchmark registers a fresh user/project each run, imports 200 variables through the real import endpoint, creates a CLI token, then measures the hot paths. It never prints secret values or tokens.

## 2. API latency results

Sample-based (p50/p95/p99), milliseconds, measured in the benchmark run recorded in `performance-results.json`:

| Operation | Samples | min | mean | p50 | p95 | p99 | Budget (p95) | Within budget? |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| List 200 variables (config values only, secrets masked/omitted) | 30 | 4.9 | 6.7 | 6.4 | **10.5** | 10.7 | < 200 ms | Yes |
| Sync status (metadata only) | 30 | 4.4 | 5.2 | 5.2 | **6.0** | 6.3 | < 100 ms | Yes |
| Full sync pull, 200 variables incl. 30 decrypted secrets | 20 | 7.0 | 8.5 | 7.5 | **10.6** | 17.2 | < 300 ms | Yes |
| Sync pull with matching `If-None-Match` → 304 (no values) | 30 | 3.2 | 3.8 | 3.8 | **4.3** | 4.4 | < 100 ms | Yes |
| Dashboard aggregate (counts + 14-day series + activity) | 20 | 5.7 | 7.0 | 6.7 | **10.1** | 10.1 | < 150 ms (metadata read) | Yes |
| Project detail + accessible environments/counts | 20 | 3.7 | 4.3 | 4.0 | **5.4** | 5.5 | < 150 ms | Yes |
| Audit page, 30 rows (org admin, filtered by org index) | 15 | 2.8 | 3.2 | 3.0 | **3.9** | 3.9 | — | — |
| Sync plan: 200 local hashes, 20 changed, 180 unchanged | 20 | 5.7 | 6.3 | 6.1 | **6.8** | 8.6 | < 350 ms | Yes |
| Sync apply: 20 changed values (write lock, validation, 20 encrypted updates, new snapshot of 200 vars, audit, notifications) | 6 | 52.9 | 57.0 | 54.9 | **65.5** | 65.5 | < 350 ms | Yes |

**Notes**

- Pull decrypts 30 secret values per full request; 304 pulls perform no decryption, no variables query, and no audit write. The 304 response still authenticates the token and checks metadata.
- Apply is the heaviest single operation because it serializes on the environment row, re-encrypts changed secrets, copies a 200-row immutable snapshot, and writes audit/notification/outbox rows atomically. 65.5 ms p95 for 20 changes leaves substantial headroom. Larger environments (up to the 1,000-variable limit) scale roughly linearly in snapshot size; measure with your own dataset if you approach the limit.
- Dashboard re-uses batched aggregate queries and does not issue per-project queries.

## 3. Concurrent pull load

8 concurrent workers × 10 full pulls (80 pulls, 200 variables / 30 secrets each) against the single backend replica:

| Run | Wall time | Throughput | p50 | p95 | p99 |
|---|---:|---:|---:|---:|---:|
| Recorded run (`performance-results.json`) | 125 ms | 640 req/s | 10.9 ms | **17.0 ms** | 18.7 ms |
| Earlier run (same dataset, cold JIT/caches, more DB contention) | 330 ms | 242 req/s | 13.9 ms | **181.1 ms** | 187.5 ms |

**Interpretation:** all 80 requests succeeded and returned complete, consistent snapshots. Concurrent full pulls each write `last_synced_at` and a `SYNC_PULL` audit row in an independent transaction, so lock contention on the environment row explains the high variance between runs. p95 stayed below 200 ms in both runs, but the spread is real. If concurrent pull volume grows, expected improvements are: coalescing `last_synced_at` updates, asynchronous audit/outbox batching, or serving pull audit writes from a queue — none change security or correctness semantics. Read-only sync status, 304 pulls, and plan calls have no such write contention.

This is a single-host localhost benchmark, not a substitute for testing on your production network/storage; treat numbers as directional and re-run on target hardware.

## 4. CLI timing measurements

Static binary `cli/bin/nexora` (Go 1.25-compatible module, `CGO_ENABLED=0`), same machine, loopback API, environment with **200 variables (30 secrets)**, warm CLI process each invocation (startup included), measured with `/usr/bin/time -p` (`real` seconds, 10 ms resolution; wall-clock includes process start and HTTP round trip):

| Command | Result | Time |
|---|---|---:|
| `nexora pull` when up to date (If-None-Match → 304) | "Already up to date (v1)" — no values downloaded | 0.01–0.02 s (3 runs) |
| `nexora status` | in sync, metadata only | 0.01 s |
| `nexora diff` when local matches remote | "No differences" (skips full download when clean + same version) | 0.01 s |
| `nexora push` with 1 added variable (plan + apply, hash-only plan, 1 value uploaded) | Pushed to v2 (+1 added) | 0.10 s |
| `nexora pull` immediately after push (304) | Already up to date (v2) | 0.01 s |
| `nexora run --env development -- true` (201 variables now) | Child process injected and executed | 0.02 s |

The `.env` parser, hashing, diffing, example generation, and atomic write happen locally in Go and were not the bottleneck at this size. Production adds network RTT (two round trips for push, one for pull/run) and TLS; unchanged pulls cost one conditional request.

## 5. Database query performance

Measured with `EXPLAIN (ANALYZE, BUFFERS)` on the seeded 200-variable dataset:

| Query | Plan used | Execution time |
|---|---|---:|
| Variables for one environment ordered by key, LIMIT 200 | Index Scan using `environment_variables_env_idx` (`environment_id` index condition) | **0.284 ms** (planning 2.0 ms) |
| Org audit page, newest 30 rows | Index Scan using `audit_logs_org_idx` (ordering satisfied by index; remaining rows filtered on org) | **0.341 ms** (planning 1.3 ms) |

These are trivial at the benchmark size. Batched project aggregates use `GROUP BY project_id` over indexed environment/project foreign keys and remain proportional to the bounded page size (≤48 projects). The schema avoids N+1 patterns as documented in `database.md` §5.

## 6. Memory footprint

Observed RSS / container memory after the benchmark:

| Process | Observed | Notes |
|---|---|---:|
| Backend JVM (`java -jar`, default ergonomics on this host) | **~354–396 MB RSS** | Includes JVM heap reserved/touched after benchmark iterations. The container sets `-XX:MaxRAMPercentage=75` and exit-on-OOM; plan for **768 MiB–1 GiB** container limit for this workload and tune via `JAVA_TOOL_OPTIONS`/`-Xmx` if needed. |
| PostgreSQL 17 container (`docker stats`) | **~97–103 MiB** | Default shared buffers/autovacuum; grows with dataset and connections. |
| Frontend dev server worker (`next dev`, measurement environment only) | ~60 MB RSS (worker) | Development hot-reload processes; not comparable to the standalone production image. Next.js standalone production process is single Node server per replica. |
| CLI process (Go) | Short-lived; tens of MB typical | Not separately benchmarked; static binary, local parsing only. |

The unwrapped DEK cache is bounded (≤2,048 entries, 10-minute TTL, zeroed on eviction) so its memory is negligible per organization.

## 7. What is verified by tests vs. measured here

- **Correctness under concurrency** is enforced and tested: `NexoraIntegrationTest` covers stale-version push rejection (409 `VERSION_CONFLICT`), ETag/304 behavior, plan/apply payload minimization, token bindings/scopes/revocation, secret visibility policies, encryption ciphertext checks, DEK rotation, webhook signatures, and MFA. See `docs/testing.md`.
- **Load test coverage**: the benchmark exercises sequential latency for 10 API paths and an 8×10 concurrent full-pull burst. It does not simulate 100+ concurrent writers or multi-hour soak; extend `scripts/benchmark.mjs` or use k6/vegeta against the same endpoints for capacity planning.
- **Budgets**: every operation measured in §2 met its p95 engineering budget on this environment, including concurrent pulls in both runs (<200 ms p95). Re-run on your hardware before claiming targets for your deployment.
