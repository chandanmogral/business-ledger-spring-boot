# Legacy organization-scoped journal API — compatibility and deprecation

This document describes the **decimal-major** org GL API introduced in Phase 4 (Flyway V6/V7) and how it relates to the **ledger-scoped paise** API (V8+). No routes are removed by this policy; removal requires an explicit breaking-change release.

## Evidence: client usage

- The Flutter **Business Ledger** app (`businessLedger/`) has **no HTTP client** and **does not call** `/api/v1/...` journal routes. All posting is local (`DemoStore`, `posting.dart`).
- No production mobile/web client depends on the legacy API today.
- **Server tests** still exercise the legacy surface via `JournalEntryService` / `GeneralLedgerIntegrationTest` and `JournalIdempotencyIntegrationTest` (org-admin draft → post → reverse flows).

## Legacy routes (decimal-major)

Base path: `/api/v1/organizations/{organizationId}`

| Method | Path | Amount representation | Auth today |
|--------|------|----------------------|------------|
| GET | `/journal-entries` | Header only (no line amounts in list) | Active membership |
| POST | `/journal-entries` | Lines: `debit` / `credit` `BigDecimal` (2 dp) | Org admin |
| GET | `/journal-entries/{entryId}` | Lines: decimal majors | Active membership |
| PUT | `/journal-entries/{entryId}` | Lines: decimal majors | Org admin (draft) |
| POST | `/journal-entries/{entryId}/post` | — | Org admin |
| POST | `/journal-entries/{entryId}/reverse` | — (reason required) | Org admin; ledger manage if `ledger_id` set |
| GET | `/accounts/{accountId}/ledger` | Posted lines: decimal + running balance | Active membership |

Related org GL:

| Method | Path | Notes |
|--------|------|-------|
| GET/POST/PATCH | `/accounts` | CoA maintenance (still needed for ledger role mapping) |

**Not legacy (preferred):** `/organizations/{organizationId}/ledgers/*` — see [phase-4-implementation-plan.md](phase-4-implementation-plan.md).

### Storage

- Lines persist `debit_amount` / `credit_amount` (`NUMERIC(19,2)`) and `debit_paise` / `credit_paise` (V7+). Ledger event posts write both; legacy draft API populates paise from decimal on insert.

### Risks of removal

- Breaks any future or internal tooling that posts arbitrary balanced lines (org-wide GL drafts) without using event templates.
- Breaks existing **integration tests** until rewritten to ledger-scoped APIs or retained as compatibility harness.
- Org-wide drafts have **no `ledger_id`**; removing the API removes the only supported path for non-ledger experimental postings.

## Preferred API (ledger-scoped, paise)

| Method | Path |
|--------|------|
| GET/POST | `/ledgers` |
| GET | `/ledgers/{ledgerId}` |
| GET | `/ledgers/{ledgerId}/entries` |
| POST | `/ledgers/{ledgerId}/events` |
| POST | `/ledgers/transfers` |
| GET | `/ledgers/transfers/{transferId}` |
| POST | `/ledgers/{ledgerId}/entries/{entryId}/reverse` |

`amountPaise` and line `debitPaise`/`creditPaise` are JSON integers; no floating-point amounts.

## Staged deprecation plan

### Stage 1 — Document preference (this release)

- Mark ledger-scoped paise API as **preferred** in OpenAPI and Phase 4 docs.
- Keep legacy routes fully functional.

### Stage 2 — Deprecation markers (no behavior change)

- Add `Deprecated` in Java controllers (or OpenAPI `deprecated: true`) on org `journal-entries` write endpoints and account ledger reads that duplicate ledger history.
- Add `Sunset` response header or log line **only after** a product-approved date is chosen (do not invent a date).
- Expand `openapi-phase4.yaml` with ledger paths and `deprecated` flags on legacy paths.

### Stage 3 — Caller migration

- When Flutter (Phase 7) integrates, wire **only** ledger-scoped routes for product posting.
- Migrate server integration tests: keep **one** legacy compatibility test for idempotency/draft semantics until Stage 5; move financial scenarios to `LedgerJournalIntegrationTest`.
- Add contract tests (OpenAPI or fixture JSON) for ledger routes as the canonical contract.

### Stage 4 — Measurable removal criteria

Remove legacy journal **write** routes only when **all** are true:

1. No registered client (Flutter, web, scripts) calls legacy write routes in staging/prod telemetry for **≥ 90 days** (or explicit waiver).
2. Ledger-scoped APIs cover: events, transfers, reversal, history, balance.
3. CoA setup documented for ledger creation (role mappings + org bank).
4. Integration and contract tests pass without legacy writes.
5. Stakeholders sign off on breaking-change release (`/api/v2` or documented removal).

Reads (`GET /journal-entries`, account ledger) may remain longer for org-admin GL tooling until reports (Phase 5) subsume them.

### Stage 5 — Breaking removal (explicit approval)

- Separate release; never silent removal.
- Preserve immutable posted history; no migration that rewrites amounts.

## Current status (documentation only)

| Stage | Status |
|-------|--------|
| 1 Preferred API documented | **Done** (this file + implementation plan) |
| 2 Deprecation markers in OpenAPI/code | **Not started** |
| 3 Client migration | **N/A** (no API client yet) |
| 4 Removal criteria defined | **Done** (above) |
| 5 Removal | **Not scheduled** |