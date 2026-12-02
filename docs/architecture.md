# Business Ledger server — architecture

## Shape

This repository is a **modular monolith**: one deployable Spring Boot application with
**package-by-feature** boundaries. We stay monolithic until traffic, team topology, or
operational needs justify splitting services. Boundaries are enforced by convention and
review, not by separate Maven modules yet.

## Package map

| Package | Ownership |
|---------|-----------|
| `shared.config` | Spring cross-cutting wiring (data source, web, future security config) |
| `shared.errors` | HTTP error envelope and global exception handling |
| `shared.observability` | Public liveness API, metrics/logging policy hooks |
| `identity` | Passkeys, JWT/refresh sessions, `/api/v1/auth`, `/api/v1/me` |
| `platform` | Platform admin grant (not org membership) |
| `organizations` | Tenants, membership, authorization services |
| `businesses` | Business entities (later) |
| `ledgers` | Ledger definitions, grants, ledger-scoped journal API, transfers (Phase 4, V8) |
| `ledger` | Organization chart of accounts, legacy org journal drafts, shared posting services |
| `reports` | Overview, activity, entry search, async CSV exports (Phase 5) |
| `audit` | Immutable audit trail (later) |

## Dependency direction

```text
shared  ←  all feature packages
feature packages  →  other features' **application APIs** only (not their repositories/entities)
reports  →  read-oriented APIs from ledgers/journal where needed
```

Business modules must not depend on another module's persistence layer (repositories, entity
mappers, or SQL). Shared code is for infrastructure only — not a grab bag for domain logic.

## API versioning

HTTP resources are versioned under **`/api/v1`**. Breaking changes require a new prefix
(e.g. `/api/v2`) or explicit negotiation documented in release notes. Actuator endpoints
remain under `/actuator` and are restricted in configuration.

## Data and migrations

PostgreSQL is the system of record. Schema changes run **only** through Flyway versioned
scripts in `src/main/resources/db/migration`. Hibernate/JPA schema auto-update is not used.

## Phase 2 additions

- Flyway `V2__phase2_identity_tenant.sql` in schema `app`
- Stateless security: default-deny JWT filter chain; WebAuthn4J ceremonies
- Reusable `AuthorizationService` for org admin, member grants, platform admin separation

See [security.md](security.md) and [openapi-phase2.yaml](openapi-phase2.yaml).

## Still deferred

Business CRUD, platform org provisioning HTTP API (Phase 3 partial). Phase 5 reports: `ReportService` + `reports.export` (DB jobs, `local` or `s3` `ReportExportStorage`, scheduled worker). PDF export deferred pending product layout spec. Ledger-scoped journal is implemented; legacy org `/journal-entries` retained per [legacy-journal-api-deprecation.md](legacy-journal-api-deprecation.md).