# Operations notes (Phase 1)

## Health and readiness

| Path | Purpose |
|------|---------|
| `GET /api/v1/health` | Lightweight liveness JSON (`{"status":"UP"}`) for clients |
| `GET /actuator/health/liveness` | Kubernetes-style liveness probe |
| `GET /actuator/health/readiness` | Readiness (includes DB when configured) |

Actuator exposes **no detailed health components** to unauthenticated callers (`show-details: never`).
Sensitive actuator endpoints (env, beans, heap dump, `metrics`, `info`, etc.) are disabled or not web-exposed.
Only `health` is included in `management.endpoints.web.exposure.include`.

## Required environment variables (runtime)

| Variable | Description |
|----------|-------------|
| `DATABASE_URL` | JDBC URL for PostgreSQL |
| `DATABASE_USERNAME` | Database user |
| `DATABASE_PASSWORD` | Database password |
| `SERVER_PORT` | HTTP port (default `8080`) |
| `SPRING_PROFILES_ACTIVE` | e.g. `local` for developer defaults |

## Logging

Structured ISO-8601 timestamps on stdout. Do **not** log authorization headers, cookies,
passwords, SQL bind parameters, or financial amounts until redaction policies exist in later phases.

## Metrics

JVM/HTTP metrics are **not** exposed on the public application port in Phase 1. Enable scraping later via an
internal network path or after authentication/access-control is in place.

## Local Compose networking

Docker Compose binds published ports to **`127.0.0.1`** (API and PostgreSQL). This limits exposure to the developer
machine; it is not a substitute for production network policy.

## Phase 2 local identity setup

1. Copy `.env.example` → `.env`; set `SPRING_PROFILES_ACTIVE=local`.
2. Place a dev JWT PEM at **`file:.local/jwt-dev-combined.pem`** (gitignored; not packaged in the JAR).
3. Set `WEBAUTHN_ALLOWED_ORIGINS` to exact browser origins (e.g. `http://127.0.0.1:8080,http://localhost:8080`) and matching `WEBAUTHN_RP_ID`.
4. Optional bootstrap user: enable `LOCAL_ONLY_BOOTSTRAP_*`, set a high-entropy `LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN`, then use `/api/v1/auth/passkey/local-bootstrap/register/*` once for that user’s first passkey.

Auth rate limits are **per JVM process** until a shared store is added.

## Local Compose prerequisites

1. Copy `.env.example` → `.env` (optional if you rely on Compose defaults; recommended for clarity).
2. Place `jwt-dev-combined.pem` at **`.local/jwt-dev-combined.pem`** (mounted read-only into the API container at `/app/.local`).

Integration test notes: [testing.md](testing.md).

## Invitations

- Default TTL: `INVITATION_DEFAULT_TTL_HOURS` (default 168).
- Set `INVITATION_DELIVERY_ENCRYPTION_KEY` (openssl rand -base64 32), optional `INVITATION_DELIVERY_ACTIVE_KEY_ID`, optional retired keys (`INVITATION_DELIVERY_ENCRYPTION_KEY_V1`, …), and `INVITATION_ACCEPT_BASE_URL` before creating invitations.
- **Rotation:** add the new active key, keep prior keys in the ring until `SELECT COUNT(*) FROM app.invitation_delivery_ciphertext WHERE key_id = ?` is zero for that id, then remove the old key from configuration.
- Outbox: `PENDING`/`FAILED` → worker claims `PROCESSING` → `SENT` only after provider confirms delivery. Stale `PROCESSING` rows revert to `FAILED` after lease expiry.
- Without a configured provider, messages stay `FAILED` with `email delivery unavailable` — not `SENT`.
- Retry: re-run the outbox worker (post-commit listener is wake-up only).
- Local: `GET /api/v1/dev/notification-outbox` is redacted; `RecordingEmailDeliveryGateway` records delivery metadata in tests only.