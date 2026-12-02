# Phase 5 report performance evidence

## Measured query (entry search)

Both benchmarks time `ReportService.searchEntries`, which runs:

1. `countSearchPostedInLedgers` (same WHERE as the page query)
2. `JournalEntryRepository.searchPostedInLedgers` with `ORDER BY entry_date DESC, id DESC`, `LIMIT`/`OFFSET`

Predicates are built in `JournalEntryRepository` (`appendSearchPostedPredicates`). When present, the text filter is:

`(reference ILIKE :textPattern ESCAPE '\' OR description ILIKE :textPattern ESCAPE '\')`

`EXPLAIN` in tests uses `JournalEntryRepository.explainSearchPostedInLedgers` — the same **column projection** (`JOURNAL_ENTRY_MAP_SELECT_COLUMNS` / `mapEntry` fields), predicates, ordering, and pagination as `searchPostedInLedgers` (shared `appendSearchPostedInLedgersQueryPrefix`; not a hand-written variant).

## Developer baseline (default CI)

- **Test:** `ReportPerformanceBaselineTest` (`@Tag("integration")`).
- **Workload:** 200 posted `INVOICE` rows on one receivable ledger; org admin.
- **Measured call:** `searchEntries(admin, org, 2024-01-01..2024-12-31, ledgerId=<ledger>, entryEvent=null, textQuery="REF-", page=0, size=50)`.
- **Last run (local Testcontainers, 2026-12-02):** `search_ms≈25`, `entries_matched=200`.
- **Planner (search page SELECT):** `Index Scan using journal_entry_org_ledger_posted_date_idx` (V9 partial index on posted rows with `ledger_id`), with date bounds and `ILIKE` on reference/description applied as filters.
- **Purpose:** regression guard — **not** production p95/SLA evidence.

## Optional load profile (higher volume)

```bash
.\mvnw.cmd -B -ntp -Pperformance test
```

- **Test:** `ReportPerformanceLoadIntegrationTest` (`@Tag("performance")`, excluded from default `mvn test`).
- **Workload:** 1,000 posted rows on one ledger; org admin.
- **Measured call:** `searchEntries(admin, org, 2024-01-01..2024-12-31, ledgerId=null, textQuery="L-", page=0, size=25)` (visible-ledgers `IN` list = single ledger).
- **Last run (local Testcontainers, 2026-12-02):** `overview_ms≈30`, `search_page_ms≈35`, `activity_ms≈36` (search includes count + page).
- **Planner (search page SELECT):** `Index Scan using journal_entry_org_status_date_idx` (V6: `(organization_id, status, entry_date DESC, id DESC)`), with `ledger_id IN (...)`, `ILIKE`, and `ledger_id IS NOT NULL` as **Filter** steps — not V9’s partial ledger index for this predicate mix.
- **Interpretation:** planner choice depends on filters; V9’s `journal_entry_org_ledger_posted_date_idx` is not always selected when text search is present without an equality `ledger_id` filter.

## Production p95 / staging

- **Status:** **Pending** — no approved staging environment with representative multi-ledger, month+ history was measured.
- **Required before Phase 6 load claims:** staging deploy, agreed seed volume, capture p50/p95 for overview, entry search (with realistic filter mixes), ledger activity, and export job completion.
- **Do not** treat Testcontainers timings above as production evidence.

## Indexes (reference)

| Index | Migration | Definition (abbrev.) |
|-------|-----------|----------------------|
| `journal_entry_org_status_date_idx` | V6 | `(organization_id, status, entry_date DESC, id DESC)` |
| `journal_entry_org_ledger_posted_date_idx` | V9 | `(organization_id, ledger_id, entry_date DESC, id DESC) WHERE status = 'POSTED' AND ledger_id IS NOT NULL` |

No additional indexes were added in this correction; review staging `EXPLAIN` before proposing new partial or text indexes.