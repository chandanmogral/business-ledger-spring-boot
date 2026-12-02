# Testing (Business Ledger server)

## Maven

From the server project root:

```powershell
.\mvnw.cmd -B -ntp clean test
```

Integration tests need a running Docker daemon (Docker Desktop on Windows). The build does **not** require Testcontainers container reuse.

## PostgreSQL in tests

All integration tests share **one** `TestPostgresContainer` instance per Maven JVM. That gives Spring’s cached test contexts a **single stable JDBC URL** for the duration of one `mvn test` run, without relying on cross-run reuse.

## Testcontainers reuse (optional, per developer)

[Testcontainers reuse](https://java.testcontainers.org/features/reuse/) is **experimental** and **opt-in**. It is intentionally **not** enabled from this repository (`src/test/resources/testcontainers.properties` is not used for reuse).

To reuse containers **across** separate `mvn test` runs on your machine, enable reuse in **one** of these ways:

| Mechanism | Setting |
|-----------|---------|
| Environment variable | `TESTCONTAINERS_REUSE_ENABLE=true` |
| User properties file | `testcontainers.reuse.enable=true` in `%USERPROFILE%\.testcontainers.properties` (Windows) or `~/.testcontainers.properties` |

See `config/testcontainers.properties.example` for a template. Do not commit personal `.testcontainers.properties` files.

When reuse is **not** enabled, tests still pass: the singleton container starts once per JVM and is stopped when the test process exits (Ryuk may be disabled in `pom.xml` for some Windows setups; the singleton still prevents stale JDBC URLs within one run).

## Integration profile

```powershell
.\mvnw.cmd -Pintegration test
```

Runs the same `@Tag("integration")` tests; Docker is still required.