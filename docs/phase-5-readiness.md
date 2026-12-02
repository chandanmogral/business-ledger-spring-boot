# Phase 5 readiness — reports, exports, performance

**Roadmap:** `businessLedger/BACKEND_PLAN.md` § Phase 5.

## Implemented (foundation)

| Capability | Route | Notes |
|------------|-------|-------|
| Overview balances | `GET …/reports/overview` | Per visible ledger + `totalBalancePaise` |
| Ledger activity in range | `GET …/reports/ledgers/{ledgerId}/activity?fromDate&toDate` | Optional `entryEvent`; net PRIMARY paise + count |
| Org activity in range | `GET …/reports/activity?fromDate&toDate` | **Org admin**; aggregates visible ledgers |
| OpenAPI sketch | [openapi-phase5.yaml](openapi-phase5.yaml) | |

**Tests:** `ReportIntegrationTest` — overview reconciliation; activity with reversal nets to zero.

**Prerequisites now satisfied:** Reversal rows carry `ledger_id`; balances and reports include reversals.

## Date semantics

- `fromDate` and `toDate` are **inclusive** on `journal_entry.entry_date` (calendar dates; org `timezone` column not yet added).
- All totals use **integer paise** in SQL (`debit_paise` / `credit_paise`).

## Authorization

| Endpoint | Who |
|----------|-----|
| Overview | Active member (ledgers visible per grants) |
| Ledger activity | `requireLedgerRead` |
| Org activity | Org admin |

## Remaining Phase 5 work

| Item | Status |
|------|--------|
| Entry search (reference/description) | **Missing** |
| Async CSV/PDF export jobs | **Missing** |
| `organization.timezone` migration | **Missing** |
| `EXPLAIN` performance baselines | **Missing** |
| Rebuildable summary tables | **Not needed yet** |

## Phase 4 dependencies (closed)

- ~~Reversal `ledger_id`~~ **Fixed**
- ~~History filters / entry GET~~ **Fixed**

## Acceptance criteria progress

1. Totals reconcile on fixtures — **passing in tests** for overview and post-reversal activity.
2. p95 latency targets — **not measured**
3. Export job parity — **not started**
4. Cross-tenant isolation — covered by existing auth + report tests (extend for viewer boundaries).