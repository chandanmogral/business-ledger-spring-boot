# Web Phase 4 — Read-only financial workspace

## Pages

| Route | Purpose |
|-------|---------|
| `/overview` | Server overview totals, per-ledger balances, recent entry search (14 days) |
| `/ledgers` | Business-grouped ledger list with balances |
| `/ledgers/{ledgerId}` | Ledger detail, balance, paginated posted history with filters |
| `/ledgers/{ledgerId}/entries/{entryId}` | Posted entry lines (paise) |
| `/activity` | Entry search, filters in URL, stable pagination |

Phase 4 is **read-only**: no post, transfer, reversal, admin, or export creation UI.

## BFF routes (same-origin, `Cache-Control: no-store`)

| BFF | Spring |
|-----|--------|
| `GET /api/bff/financial/overview` | `GET …/reports/overview` (+ `businessId` scope) |
| `GET /api/bff/financial/ledgers` | `GET …/ledgers` |
| `GET /api/bff/financial/ledgers/{id}` | `GET …/ledgers/{id}` |
| `GET /api/bff/financial/ledgers/{id}/entries` | `GET …/ledgers/{id}/entries` |
| `GET /api/bff/financial/ledgers/{id}/entries/{entryId}` | `GET …/ledgers/{id}/entries/{entryId}` |
| `GET /api/bff/financial/reports/date-semantics` | `GET …/reports/date-semantics` |
| `GET /api/bff/financial/reports/entries` | `GET …/reports/entries` (+ `businessId`) |
| `GET /api/bff/financial/reports/activity` | `GET …/reports/activity` (ORG_ADMIN; forwards `businessId` scope) |
| `GET /api/bff/financial/reports/ledgers/{id}/activity` | `GET …/reports/ledgers/{id}/activity` |

All financial BFF routes require an opaque session, load access-context, validate `org` + `business` query scope, and forward bearer tokens server-to-server only.

## Scope behavior

- Selected **business IDs** narrow BFF and Spring requests; they never grant access.
- Empty business selection means all businesses the user can access in the selected organization.
- Ledger routes reject ledgers whose `businessId` is outside the selected business set (BFF) before returning data.
- Spring continues to enforce organization path and ledger grants on every upstream call.

## API additions (Spring)

- `businessId` on `LedgerSummaryResponse` and overview `LedgerBalanceResponse`.
- Repeatable `businessId` query on `reports/overview` and `reports/entries` for authorized business-scoped filtering with stable server pagination.

## Money and dates

- Spring responses are read as text and parsed with a **JSON-aware** `parseSpringJsonLossless` scanner: only numeric values of known paise property names are quoted; string values (including escaped `amountPaise`-like text) are never rewritten (`web/src/lib/server/parse-spring-json.ts`).
- Amounts normalized to **string paise** in BFF JSON (`web/src/lib/money.ts`); unsafe JS `number` paise is rejected.
- Overview totals on the server use `Math.addExact` aggregation and return **400** when the signed 64-bit sum overflows (`ReportPaiseMath`).
- INR display uses `BigInt` arithmetic only.
- `entry_date` values stay calendar dates (`YYYY-MM-DD`); display uses UTC date formatting without local timezone shift.

## Tests

- Spring: `ReportIntegrationTest.overviewExposesBusinessIdAndBusinessScopeFilter`, existing report/search suites updated for new method signatures.
- Web: `money.test.ts`, `dates.test.ts`, `activity-filters.test.ts`, `bff-financial.test.ts`, prior isolation/scope tests unchanged.

## Remaining gaps

- Ledger history API has no total count; UI uses next/previous page sizing only.
- Org-wide activity summary UI not exposed (entry search + ledger activity suffice for non-admin).
- No CSV export or write workflows (Phase 5+).