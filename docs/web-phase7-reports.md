# Phase 7 — Reports and CSV exports

Spring remains authoritative for report access, ledger grants, export jobs, and downloads. The browser talks only to same-origin BFF routes.

## Pages

- `/reports` — overview balances, activity, entry search, and CSV export. Navigation item “Activity & reports” opens this page.
- `/activity` remains available for the earlier search workspace.

## Read routes already present

- `GET /api/bff/financial/overview`
- `GET /api/bff/financial/reports/activity` (organization admin)
- `GET /api/bff/financial/reports/ledgers/{ledgerId}/activity`
- `GET /api/bff/financial/reports/entries`
- `GET /api/bff/financial/reports/date-semantics`

Date filters are inclusive `entry_date` values. The date-semantics payload supplies the organization IANA timezone. Reports do not convert `posted_at`. Amounts stay exact paise strings and are formatted to rupees in the browser without binary floating point.

## Export routes added

- `POST /api/bff/financial/reports/exports`
- `GET /api/bff/financial/reports/exports/{exportId}`
- `GET /api/bff/financial/reports/exports/{exportId}/download`

These forward to the existing Spring paths under `/api/v1/organizations/{organizationId}/reports/exports`. Supported types are `OVERVIEW`, `LEDGER_ACTIVITY`, `ORG_ACTIVITY`, and `ENTRY_SEARCH`, format `CSV` only. `PDF` is rejected in the BFF with an explanation and is not sent to Spring.

Writes require Origin, CSRF, an active session, and `Idempotency-Key` (8–200 characters). The same attempt reuses that key. A lost response can be retried after refresh without creating a second job. The browser keeps only the idempotency key, canonical request, organization id, and selected business ids in `sessionStorage`, bound to the current BFF session. That entry is cleared after a confirmed create, an explicit discard, logout, or a session change. Export files, report rows, download URLs, and credentials are not stored. A different request cannot reuse the saved key. Leaving the page stops polling. Polling continues only for `PENDING` and `PROCESSING`, with delay increasing from 2 seconds up to 8 seconds.

Downloads stream the Spring response body. The browser receives `Cache-Control: no-store`, a CSV content type, and a safe `Content-Disposition` attachment name. Spring bearer tokens and object-storage URLs are not returned to the browser.

## Local Compose storage

The API container runs as UID/GID 10001 and cannot create `./data/report-exports` under root-owned `/app`. Compose stores local CSV artifacts at `/var/lib/business-ledger/report-exports` on the named volume `business_ledger_report_exports`. The API entrypoint gives that directory to UID/GID 10001 before Java starts, including when Docker creates the volume as root. That volume is separate from `business_ledger_pgdata` and remains after the API container is recreated. Set `REPORT_EXPORT_STORAGE_TYPE=s3` plus the S3 variables to use object storage instead; production S3 behavior is unchanged. See [operations.md](operations.md).

## Business scope

`parameters.businessIds` is an optional list of business ids. When the session has businesses selected, the BFF accepts only that exact set and Spring keeps the export inside it for overview, organization activity, and entry search. A ledger filter must belong to one of those businesses. The generated job stores the ledger ids that were included. Status and download check the caller can still read every named business; members also need current read access to the persisted ledgers. Denial is a generic forbidden response.

When no business is selected, the export includes every ledger the caller can currently read. The export panel states that scope directly. It is the same scope as the on-screen overview.

## Compose check

A signed-in Compose session created an overview CSV, saw it reach `COMPLETED`, and downloaded it through `/api/bff/financial/reports/exports/{exportId}/download`. The organization had no businesses, ledgers, or journal entries, so the file was only the empty overview: header `ledger_id,display_name,balance_paise` and one `TOTAL` row with balance `0`. Populated business-scope contents remain covered by `ReportExportBusinessScopeIntegrationTest`.

## Still unverified outside this repository

- `ORG_ACTIVITY` remains organization-admin only, matching Spring.
- A failed or expired job is terminal. Requesting it again after the create succeeded uses a new idempotency key. Retrying a create whose response was lost uses the original key.
- Opening a CSV in spreadsheet software was not done.
- Staging S3 export storage and production latency targets are unchanged and were not exercised.
