# Phase 5 readiness — reports, exports, performance

**Roadmap:** `businessLedger/BACKEND_PLAN.md` § Phase 5.

## Roadmap checklist

| Requirement | Status | Evidence |
|-------------|--------|----------|
| Overview totals / balances by ledger | **Complete** | `GET …/reports/overview`; `ReportIntegrationTest` |
| Activity by date range (ledger + org admin) | **Complete** | Activity routes; reversal nets to zero in tests |
| Entry search (reference/description, filters) | **Complete** | `GET …/reports/entries`; `ReportEntrySearchIntegrationTest` |
| Org timezone column | **Complete** | Flyway **V9** `organization.timezone` default `Asia/Kolkata` |
| Org timezone **settings API** | **Complete** | `PATCH/GET …/settings/timezone`; `OrganizationTimezoneIntegrationTest` |
| Date boundary semantics documented | **Complete** | Inclusive `entry_date`; timezone for client context, not `posted_at` conversion |
| Async CSV export jobs | **Complete** | Durable jobs, claim tokens (V10), scope revalidation, integration tests |
| PDF export | **Deferred** | See [PDF decision](#pdf-export-decision) below |
| DB-backed job lifecycle | **Complete** | Claim tokens, lease recovery, per-attempt artifacts |
| Protected artifact download | **Complete** | DB authority + ledger scope revalidation |
| Object-store export adapter | **Complete (code)** | `S3ReportExportStorage` + LocalStack tests; **staging exercise pending** |
| Local export storage | **Complete** | Default `storage-type=local`; existing integration suite |
| Performance indexes + dev baseline | **Complete** | V6/V9 indexes; `ReportPerformanceBaselineTest` uses repository-aligned `EXPLAIN` (see [phase-5-performance.md](phase-5-performance.md)) |
| Production p95 / staging load evidence | **Pending** | [phase-5-performance.md](phase-5-performance.md) — dev load profile logs planner index per workload |
| Rebuildable summary tables | **Not needed** | Index scan sufficient at measured dev volumes |

## PDF export decision

- **Roadmap:** Phase 5 mentions CSV/PDF async exports when sync response is unsuitable.
- **Current product spec:** No approved PDF layout, typography, or per-report section rules exist in server docs; `POST …/exports` with `PDF` returns **400** by design.
- **Decision:** **Defer PDF** for Phase 5 server exit. **Pilot acceptable with CSV-only** exports (per prior readiness note). Acceptance of PDF requires: report-type layout spec, bounded-memory rendering approach, and artifact lifecycle parity with CSV.
- **Do not invent** financial presentation rules in code without product sign-off.

## API summary

| Route | Auth |
|-------|------|
| `GET …/reports/overview` | Active member (visible ledgers) |
| `GET …/reports/date-semantics` | Active member |
| `GET …/reports/entries` | Active member; ledger filter requires ledger read |
| `GET …/reports/ledgers/{ledgerId}/activity` | `requireLedgerRead` |
| `GET …/reports/activity` | Org admin |
| `GET/PATCH …/settings/timezone` | GET: active member; PATCH: active org admin |
| `POST …/reports/exports` | Same as underlying report type |
| `GET …/reports/exports/{id}` | Requester or org admin; incomplete `ENTRY_SEARCH` pollable without persisted scope |
| `GET …/reports/exports/{id}/download` | Requester or org admin when `COMPLETED`; `ENTRY_SEARCH` requires persisted scope + current ledger grants |

## Configuration

See `business-ledger.report-exports` in `application.yml` and [operations.md](operations.md).

## Phase 5 exit (server)

**Substantially complete** for CSV reporting, exports, timezone admin API, and S3 adapter code.

**Still pending for full roadmap/Phase 6 handoff:** staging validation of S3 exports, production p95 measurements, and PDF (if later mandated).