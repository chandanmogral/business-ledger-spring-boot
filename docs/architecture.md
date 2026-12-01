# Business Ledger server — architecture (Phase 1)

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
| `identity` | Authentication and principals (later) |
| `platform` | Cross-tenant platform services (later) |
| `organizations` | Org membership and settings (later) |
| `businesses` | Business entities (later) |
| `ledgers` | Ledger definitions and balances (later) |
| `journal` | Journal entries and posting (later) |
| `reports` | Read models and reporting (later) |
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

## Phase 1 scope

Foundation only: build, container, local Compose, Flyway baseline, health surfaces, and
module placeholders. Product features (passkeys, tenants, ledgers, reports) are later phases.