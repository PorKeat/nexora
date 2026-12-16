#!/usr/bin/env node
/**
 * Nexora benchmark: seeds a representative project (200 variables, 30 secrets) through the public API
 * and measures latency for the hot read/write paths. Uses only built-in Node.js APIs (Node 22+).
 *
 * Usage:
 *   BASE_URL=http://localhost:8080 node scripts/benchmark.mjs > docs/performance-results.json
 *
 * The script creates a uniquely named user/org/project each run. It never prints secret values or tokens.
 */
import { createHash } from "node:crypto";
import { performance } from "node:perf_hooks";

const BASE = (process.env.BASE_URL ?? "http://localhost:8080").replace(/\/+$/, "");
const stamp = Date.now();
const EMAIL = process.env.BENCH_EMAIL ?? `bench-${stamp}@example.test`;
const PASSWORD = process.env.BENCH_PASSWORD ?? "Nexora!Benchmark2026";

const cookies = new Map();

function cookieHeader() {
  return Array.from(cookies.entries()).map(([k, v]) => `${k}=${v}`).join("; ");
}

function storeCookies(response) {
  const list = typeof response.headers.getSetCookie === "function" ? response.headers.getSetCookie() : [];
  for (const raw of list) {
    const [pair] = raw.split(";");
    const idx = pair.indexOf("=");
    if (idx > 0) cookies.set(pair.slice(0, idx), pair.slice(idx + 1));
  }
}

async function request(method, path, { body, token, headers = {}, cookie = false } = {}) {
  const h = { Accept: "application/json", ...headers };
  if (body !== undefined) h["Content-Type"] = "application/json";
  if (token) h.Authorization = `Bearer ${token}`;
  if (cookie) {
    h.Cookie = cookieHeader();
    if (cookies.has("nexora_csrf")) h["X-CSRF-Token"] = decodeURIComponent(cookies.get("nexora_csrf"));
  }
  const started = performance.now();
  const response = await fetch(`${BASE}${path}`, {
    method,
    headers: h,
    body: body === undefined ? undefined : JSON.stringify(body),
    redirect: "manual",
  });
  const durationMs = performance.now() - started;
  if (cookie) storeCookies(response);
  const text = await response.text();
  let json = null;
  if (text) {
    try { json = JSON.parse(text); } catch { json = null; }
  }
  return { status: response.status, json, text, durationMs, headers: response.headers };
}

function expectStatus(res, statuses, label) {
  const ok = Array.isArray(statuses) ? statuses.includes(res.status) : res.status === statuses;
  if (!ok) {
    const code = res.json?.error?.code ?? "no-code";
    throw new Error(`${label} failed with HTTP ${res.status} (${code})`);
  }
  return res;
}

function stats(samples) {
  const sorted = [...samples].sort((a, b) => a - b);
  const pick = (p) => sorted[Math.min(sorted.length - 1, Math.max(0, Math.ceil((p / 100) * sorted.length) - 1))];
  const sum = sorted.reduce((a, b) => a + b, 0);
  return {
    samples: sorted.length,
    minMs: round(sorted[0]),
    meanMs: round(sum / sorted.length),
    p50Ms: round(pick(50)),
    p95Ms: round(pick(95)),
    p99Ms: round(pick(99)),
    maxMs: round(sorted[sorted.length - 1]),
  };
}

function round(value) {
  return Math.round(value * 10) / 10;
}

function sha256(value) {
  return createHash("sha256").update(value, "utf8").digest("hex");
}

async function measure(name, iterations, fn, { warmup = 3 } = {}) {
  for (let i = 0; i < warmup; i++) await fn(i, true);
  const durations = [];
  for (let i = 0; i < iterations; i++) {
    const started = performance.now();
    await fn(i, false);
    durations.push(performance.now() - started);
  }
  return [name, stats(durations)];
}

async function main() {
  const health = await fetch(`${BASE}/actuator/health/readiness`);
  if (!health.ok) throw new Error("Backend is not ready");
  const database = health.headers.get("x-nexora-benchmark") ?? undefined;

  // 1. Account + project
  const registration = expectStatus(await request("POST", "/api/v1/auth/register", {
    cookie: true,
    body: { name: "Benchmark User", email: EMAIL, password: PASSWORD, organizationName: `Benchmark ${stamp}` },
  }), 201, "register");
  const orgId = registration.json.organizations[0].id;

  const project = expectStatus(await request("POST", `/api/v1/organizations/${orgId}/projects`, {
    cookie: true,
    body: { name: "Benchmark API", description: "Representative dataset for latency measurements" },
  }), 201, "create project");
  const projectId = project.json.id;
  const devEnv = expectStatus(await request("POST", `/api/v1/projects/${projectId}/environments`, {
    cookie: true,
    body: {
      name: "Development",
      slug: "development",
      type: "DEVELOPMENT",
      description: "Representative benchmark environment",
      accessMode: "OPEN",
      revealPolicy: "DEVELOPERS",
    },
  }), 201, "create environment");
  const envId = devEnv.json.id;

  // 2. Seed 200 variables (170 config + 30 secrets) in one import.
  const plain = new Map();
  const lines = [];
  for (let i = 0; i < 170; i++) {
    const key = `BENCH_CONFIG_${String(i).padStart(3, "0")}`;
    const value = i % 3 === 0 ? `https://service-${i}.internal.example/path/${"x".repeat(24)}` : `value-${i}-${"abc123".repeat(4)}`;
    plain.set(key, value);
    lines.push(`${key}=${value}`);
  }
  for (let i = 0; i < 30; i++) {
    const key = `BENCH_SECRET_${String(i).padStart(3, "0")}`;
    const value = `bench-secret-${i}-${"s3cr3t".repeat(5)}`;
    plain.set(key, value);
    lines.push(`${key}="${value}"`);
  }
  const imported = expectStatus(await request("POST", `/api/v1/environments/${envId}/variables/import`, {
    cookie: true,
    body: { format: "env", content: lines.join("\n") + "\n", mode: "merge", secretMode: "auto", message: "Seed benchmark dataset" },
  }), 200, "seed variables");
  if (imported.json.total !== 200) throw new Error(`Expected 200 seeded variables, got ${imported.json.total}`);

  // 3. CLI token
  const cli = expectStatus(await request("POST", "/api/v1/auth/cli/login", {
    body: { email: EMAIL, password: PASSWORD, tokenName: "Benchmark token" },
  }), 200, "cli login");
  const token = cli.json.token;

  const results = {};
  const versionBefore = imported.json.version;

  // Status read
  const statusRes = expectStatus(await request("GET", `/api/v1/sync/environments/${envId}/status`, { token }), 200, "sync status");
  const etagBefore = statusRes.json.etag;
  results.dataset = { variables: 200, secrets: 30, initialVersion: versionBefore };

  // Warm sync state
  const warmPull = expectStatus(await request("GET", `/api/v1/sync/environments/${envId}`, { token }), 200, "pull");
  const currentEtag = warmPull.headers.get("etag");

  Object.assign(results, Object.fromEntries([
    await measure("variablesList200", 30, async () => {
      expectStatus(await request("GET", `/api/v1/environments/${envId}/variables?page=0&size=200`, { cookie: true }), 200, "variables list");
    }),
    await measure("syncStatus", 30, async () => {
      expectStatus(await request("GET", `/api/v1/sync/environments/${envId}/status`, { token }), 200, "sync status");
    }),
    await measure("syncPull200Variables", 20, async () => {
      expectStatus(await request("GET", `/api/v1/sync/environments/${envId}`, { token }), 200, "sync pull");
    }, { warmup: 2 }),
    await measure("syncPullNotModified304", 30, async () => {
      expectStatus(await request("GET", `/api/v1/sync/environments/${envId}`, { token, headers: { "If-None-Match": currentEtag } }), 304, "sync pull 304");
    }),
    await measure("dashboard", 20, async () => {
      expectStatus(await request("GET", `/api/v1/organizations/${orgId}/dashboard`, { cookie: true }), 200, "dashboard");
    }),
    await measure("projectDetail", 20, async () => {
      expectStatus(await request("GET", `/api/v1/projects/${projectId}`, { cookie: true }), 200, "project");
    }),
    await measure("auditLogsPage30", 15, async () => {
      expectStatus(await request("GET", `/api/v1/audit?orgId=${orgId}&page=0&size=30`, { cookie: true }), 200, "audit");
    }),
  ]));

  // Plan payload: 180 unchanged, 20 modified
  const planVersion = statusRes.json.version;
  const localHashes = [];
  let modifiedCount = 0;
  for (const [key, value] of plain.entries()) {
    if (key.startsWith("BENCH_CONFIG_") && modifiedCount < 20 && Number(key.slice(-3)) < 20) {
      localHashes.push({ key, hash: sha256(`${value}-modified`) });
      modifiedCount++;
    } else {
      localHashes.push({ key, hash: sha256(value) });
    }
  }

  Object.assign(results, Object.fromEntries([
    await measure("syncPlan200Keys20Changes", 20, async () => {
      const res = expectStatus(await request("POST", `/api/v1/sync/environments/${envId}/plan`, {
        token,
        body: { baseVersion: planVersion, local: localHashes },
      }), 200, "sync plan");
      if (res.json.conflict || res.json.modified.length !== 20) throw new Error("Unexpected plan result");
    }),
  ]));

  // Apply: twenty changes per request. Each apply advances the version, so track it sequentially.
  let applyVersion = planVersion;
  const applyDurations = [];
  const applyIterations = 6;
  for (let i = 0; i < applyIterations; i++) {
    const upserts = [];
    for (let j = 0; j < 20; j++) {
      const key = `BENCH_CONFIG_${String((i * 20 + j) % 170).padStart(3, "0")}`;
      upserts.push({ key, value: `applied-${i}-${j}-${"z".repeat(20)}` });
    }
    const started = performance.now();
    const res = expectStatus(await request("POST", `/api/v1/sync/environments/${envId}/apply`, {
      token,
      body: { baseVersion: applyVersion, message: `Benchmark apply ${i + 1}`, upserts, deletes: [] },
    }), 200, "sync apply");
    applyDurations.push(performance.now() - started);
    applyVersion = res.json.version;
  }
  results.syncApply20Changes = stats(applyDurations);

  // Concurrent pulls: 8 workers x 10 full pulls.
  const concurrency = 8;
  const perWorker = 10;
  const concurrentDurations = [];
  const concurrentStart = performance.now();
  await Promise.all(Array.from({ length: concurrency }, async () => {
    for (let i = 0; i < perWorker; i++) {
      const started = performance.now();
      expectStatus(await request("GET", `/api/v1/sync/environments/${envId}`, { token }), 200, "concurrent pull");
      concurrentDurations.push(performance.now() - started);
    }
  }));
  const concurrentWallMs = performance.now() - concurrentStart;
  results.syncPullConcurrent8x10 = {
    ...stats(concurrentDurations),
    concurrency,
    totalRequests: concurrency * perWorker,
    wallMs: round(concurrentWallMs),
    requestsPerSecond: round((concurrency * perWorker * 1000) / concurrentWallMs),
  };

  const finalStatus = expectStatus(await request("GET", `/api/v1/sync/environments/${envId}/status`, { token }), 200, "final status");
  results.finalVersion = finalStatus.json.version;
  results.meta = {
    generatedAt: new Date().toISOString(),
    baseUrlHost: new URL(BASE).host,
    node: process.version,
    notes: "Single backend replica and one PostgreSQL 17 container on the same machine. Measurements include HTTP, JSON serialization, JWT-free opaque token lookup, and database work. Secret values are never printed.",
    ...(database ? { database } : {}),
  };
  // Remove undefined values
  for (const key of Object.keys(results.meta)) if (results.meta[key] === undefined) delete results.meta[key];
  console.log(JSON.stringify(results, null, 2));
}

main().catch((error) => {
  console.error("Benchmark failed:", error.message);
  process.exit(1);
});
