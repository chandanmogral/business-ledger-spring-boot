# Business Ledger Server

Standalone backend for **Business Ledger** (separate from the Flutter client).
Phase 1 provides a production-minded foundation: Spring Boot modular monolith, PostgreSQL,
Flyway, Docker Compose for local development, and CI build verification.

## Version pins

| Component | Version |
|-----------|---------|
| Java (LTS) | **17** — tested with JDK 17.0.6; container uses `eclipse-temurin:17.0.13_11` |
| Spring Boot | **3.5.9** (via Maven parent BOM) |
| PostgreSQL (local Compose) | **16.6** (`postgres:16.6-bookworm`) |
| Maven Wrapper | **3.9.9** (generated; use `./mvnw`) |

## Prerequisites

- JDK 17
- Docker with Compose v2 (for the full local stack)
- Optional: PostgreSQL 16+ if you run the API on the host without Compose

## Quick start — Docker Compose

```bash
cp .env.example .env
docker compose up --build
```

The API waits until PostgreSQL is healthy, then Flyway runs migrations on startup.

- App health: `http://localhost:8080/api/v1/health`
- Readiness: `http://localhost:8080/actuator/health/readiness`

**Local Compose is for developer convenience only** — not the production hosting or HA design.

## Run on the host (local profile)

With PostgreSQL available (e.g. only the `db` service from Compose):

```bash
cp .env.example .env
export SPRING_PROFILES_ACTIVE=local   # Windows: set SPRING_PROFILES_ACTIVE=local
./mvnw spring-boot:run
```

On Windows: `mvnw.cmd spring-boot:run`.

## Build

```bash
./mvnw -B -ntp -Dmaven.test.skip=true clean package
```

Tests are intentionally skipped in Phase 1 CI and documented build; a test suite comes later.

## Configuration

| Variable | Purpose |
|----------|---------|
| `DATABASE_URL` | JDBC URL |
| `DATABASE_USERNAME` | DB user |
| `DATABASE_PASSWORD` | DB password |
| `SERVER_PORT` | HTTP port (default 8080) |
| `SPRING_PROFILES_ACTIVE` | `local` enables dev-friendly defaults |

Copy `.env.example` to `.env` for local use. Never commit `.env` or real credentials.

## Flyway migrations

Scripts live in `src/main/resources/db/migration` and run automatically at startup.

To add a migration:

1. Create `V2__short_description.sql` (next version number).
2. Use idempotent DDL where practical; never rely on Hibernate auto-DDL.
3. Rebuild/restart the application (or run Compose with `--build`).

Phase 1 includes only `V1__baseline.sql` (empty `app` schema placeholder).

## Logs and operations

See [docs/operations.md](docs/operations.md) for health paths and logging expectations.
See [docs/architecture.md](docs/architecture.md) for module boundaries and API versioning.

## CI

GitHub Actions (`.github/workflows/ci.yml`) runs JDK 17 Temurin and `./mvnw -B -ntp -Dmaven.test.skip=true clean package`
on push/PR to `main` or `master`. Initialize git and push to GitHub to enable it.

## Deferred to later phases

- Passkeys / sign-in / JWT
- Organizations, businesses, multi-tenancy
- Authorization and role checks
- Ledger, journal, and accounting APIs
- Reporting and web/mobile UI
- Cloud deployment topology and secrets management