# Business Ledger Server

Standalone backend for **Business Ledger** (separate from the Flutter client).
Phase 1 provides a production-minded foundation: Spring Boot modular monolith, PostgreSQL,
Flyway, Docker Compose for local development, and CI build verification.

## Version pins

| Component | Version |
|-----------|---------|
| Java (LTS) | **17** — Adoptium/Temurin **17.0.21+9**; container `eclipse-temurin:17.0.21.1_2-jammy` |
| Spring Boot | **3.5.16** (Maven Central parent BOM) |
| PostgreSQL (local Compose) | **16.6** (`postgres:16.6-bookworm`) |
| Maven Wrapper | **3.9.9** (generated; use `./mvnw`) |
| Node.js (web) | **22.23.5** LTS — see `web/.nvmrc` and `web/package.json` `engines` |
| Next.js (web) | **16.5.0** (Active LTS) — see [web/README.md](web/README.md) |

## Prerequisites

- JDK **17** (Temurin **17.0.21** or compatible 17.x patch)
- Docker with Compose v2 (for the full local stack)
- Optional: PostgreSQL 16+ if you run the API on the host without Compose
- Optional: **Node.js 22.23.5** if you develop the web app on the host (see `web/README.md`)

## Quick start — Docker Compose

```bash
cp .env.example .env
docker compose up --build
```

This starts **three separate services**: PostgreSQL, the Spring API, and the Next.js web app. The API waits until PostgreSQL is healthy, then Flyway runs migrations on startup. The web service does not depend on API readiness in Phase 1.

Compose publishes **web, API, and PostgreSQL ports on `127.0.0.1` only** (not the LAN). The API connects to Postgres via the internal hostname `db`. Local CSV exports are written to `/var/lib/business-ledger/report-exports` on the named volume `business_ledger_report_exports` (UID/GID 10001). That volume is kept across API recreation. See [docs/operations.md](docs/operations.md).

| Service | URL |
|---------|-----|
| Web UI | `http://127.0.0.1:3000` (`WEB_PORT` overrides the host port) |
| API health | `http://127.0.0.1:8080/api/v1/health` |
| API readiness | `http://127.0.0.1:8080/actuator/health/readiness` |
| Web health | `http://127.0.0.1:3000/api/health` |

Actuator exposes **`health` only** on the app port (no public `metrics` until access control or an internal scrape path is designed).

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

Run the full suite with `./mvnw test` (requires Docker for Testcontainers). See [docs/testing.md](docs/testing.md).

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

## Web UI (Phase 1 foundation)

The browser client lives in [`web/`](web/) as an independent **Next.js + TypeScript** project (separate Node runtime and Docker image from Spring Boot). Phase 1 provides:

- Responsive application shell and Ledger-aligned design tokens (no fabricated balances or entries)
- `docker compose up --build` for **database + API + web** on loopback
- CI **web** job: `npm ci`, lint, typecheck, production build (parallel to the Maven job)

**Not in Phase 1:** passkey login, BFF session/cookies, API integration, business authorization, or financial workflows. See [docs/web-ui-development-plan.md](docs/web-ui-development-plan.md) and [web/README.md](web/README.md).

**Web-only dev** (from `web/`): `npm ci` && `npm run dev` → `http://localhost:3000` while the API runs separately (Compose or `./mvnw spring-boot:run`).

## CI

GitHub Actions (`.github/workflows/ci.yml`) runs, in parallel:

- **Java:** JDK 17 Temurin and `./mvnw -B -ntp -Dmaven.test.skip=true clean package`
- **Web:** Node 22, `npm ci`, lint, typecheck, and production build in `web/`

on push/PR to `main` or `master`. Initialize git and push to GitHub to enable it.

## Phase 3 (organization invitations)

Org admins invite members; recipients onboard with a passkey using `X-Invitation-Token`. Email delivery uses a durable
outbox plus AES-GCM encrypted delivery secrets (key ring in `.env.example`: active id + legacy/retired keys). Outbox rows
become `SENT` only when `EmailDeliveryGateway` reports confirmed delivery; without a configured provider they stay
retryable `FAILED`. See [ADR-0002](docs/decisions/ADR-0002-organization-invitations.md), `docs/operations.md`, and OpenAPI.

## Phase 2 (identity & authorization)

Passkey auth, JWT sessions, tenant schema, and `AuthorizationService` are in place. See
[docs/security.md](docs/security.md), [docs/openapi-phase2.yaml](docs/openapi-phase2.yaml), and
[docs/decisions/ADR-0001-identity-and-passkeys.md](docs/decisions/ADR-0001-identity-and-passkeys.md).

**Tests:** `./mvnw test` runs unit tests and PostgreSQL integration tests (Testcontainers). **Docker Desktop must be running** on the developer machine. See [docs/testing.md](docs/testing.md) for the singleton test database and optional Testcontainers reuse opt-in.

Local JWT material: copy or generate `jwt-dev-combined.pem` into gitignored **`.local/`** (see `.env.example`).

Run with `SPRING_PROFILES_ACTIVE=local` and configured `WEBAUTHN_*` / `JWT_*` variables (see `.env.example`).

## Phase 4 (journal and ledger API)

**Delivered:** ledger-scoped paise API (events, transfers, balances, history, reversals with path `ledgerId` binding), org CoA, idempotency (V7/V8), plus **legacy** org `/journal-entries` decimal API for compatibility.

Docs: [phase-4-implementation-plan.md](docs/phase-4-implementation-plan.md), [roadmap gap analysis](docs/phase-4-roadmap-gap-analysis.md), [legacy journal deprecation stages](docs/legacy-journal-api-deprecation.md), [ADR-0003](docs/decisions/ADR-0003-organization-general-ledger.md), [openapi-phase4.yaml](docs/openapi-phase4.yaml).

**Phase 5 (partial):** overview/activity, entry search, async CSV exports, org `timezone` (V9) — see [phase-5-readiness.md](docs/phase-5-readiness.md), [openapi-phase5.yaml](docs/openapi-phase5.yaml).

## Deferred to later phases

- Phase 5 completion (PDF, production p95 targets, org timezone settings API); Phase 6 staging/hosting; Phase 7 Flutter API handoff
- Formal `business` entity API (Phase 3 partial)
- Platform org provisioning HTTP API
- Production login domain / mobile associated domains
- Removal of legacy org journal API (staged — see deprecation doc)