# ADR 0002 — Built-in auth with opaque hashed sessions and revocable API tokens

- Status: Accepted
- Date: 2026-12-16

## Context

Nexora must be secure and self-contained. Keycloak/OIDC should be optional, not a prerequisite. Both browser clients and a CLI/CI need authentication with immediate revocation and clear session management.

## Decision

- Store users locally with BCrypt(12) password hashes.
- Issue 256-bit opaque session tokens in an `HttpOnly`, `SameSite=Strict`, `Secure` (production) cookie. Store only SHA-256 hashes in `sessions`. Pair each session with a CSRF token exposed via a readable cookie (`nexora_csrf`) and verified using the double-submit header pattern on unsafe cookie-authenticated requests.
- Keep the security filter chain stateless at the Spring Security layer; authentication is resolved per request from the session cookie or a bearer API token.
- CLI login issues a revocable CLI-type API token (`nexora_…`), stored hashed with expiry, last-used time, and type. Service tokens are scoped (`sync:read`, `sync:write`) and optionally bound to a project/environment.
- Add optional TOTP MFA with hashed recovery codes; MFA secrets are encrypted directly under the KEK.
- Leave an `IdentityProvider` seam and document OIDC/Keycloak as a future adapter. No OIDC code path is required for the initial release.

## Consequences

- Every request performs one indexed token-hash lookup. A small in-memory cache of validated session metadata is safe but not required for initial scale; writes to `last_used_at` are throttled.
- Revoking a session or token takes effect on the next request; no JWT denylist is needed.
- Browsers rely on same-origin API delivery (Next.js proxy/reverse proxy) so cookies are first-party and CSRF tokens are readable by the dashboard bundle.
- Password reset without SMTP is usable in development via an explicit dev-only reset URL setting; production operators configure an email adapter or deliver the one-time link through their identity process.
