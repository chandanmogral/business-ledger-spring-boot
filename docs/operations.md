# Operations notes (Phase 1)

## Health and readiness

| Path | Purpose |
|------|---------|
| `GET /api/v1/health` | Lightweight liveness JSON (`{"status":"UP"}`) for clients |
| `GET /actuator/health/liveness` | Kubernetes-style liveness probe |
| `GET /actuator/health/readiness` | Readiness (includes DB when configured) |

Actuator exposes **no detailed health components** to unauthenticated callers (`show-details: never`).
Sensitive actuator endpoints (env, beans, heap dump, etc.) are disabled.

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

Basic JVM and HTTP metrics via Actuator `metrics`. Scraping integrations are deferred to deployment phases.