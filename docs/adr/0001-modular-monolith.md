# ADR 0001 — Modular monolith on Spring Boot + PostgreSQL

- Status: Accepted
- Date: 2026-12-16

## Context

Nexora needs authentication, RBAC, envelope encryption, versioned environment snapshots, optimistic sync, audit logging, and notifications. The first self-hosted deployment must run with only Nexora and PostgreSQL and remain approachable for small teams.

## Decision

Build a single Spring Boot 4.2 / Java 25 / Gradle backend organized by feature packages (`auth`, `organization`, `projects`, `environments`, `variables`, `secrets`, `synchronization`, `versioning`, `audit`, `notifications`, `integrations`, `access`, `tokens`, `dashboard`). Each feature follows MVC layering (`controller`, `dto`, `entity`, `model`, `repository`, `service`, `service/impl`). Use Spring Data JPA with Flyway migrations, HikariCP, and bounded/projection queries. Cross-module collaboration happens through service interfaces implemented in `service/impl`, not repositories.

## Consequences

- Configuration changes, version snapshots, audit records, notification rows, and webhook outbox rows commit in one database transaction.
- One deployable unit and one stateful dependency simplify operations and local development.
- Rate limiting and DEK caching are in-process; horizontal scale is supported for stateless request handling, but rate limits are per replica. A distributed limiter is an explicit future adapter if measured load requires it.
- Module boundaries are enforced by package conventions and review; a future extraction is possible because modules communicate through service APIs and IDs.
