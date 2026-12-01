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