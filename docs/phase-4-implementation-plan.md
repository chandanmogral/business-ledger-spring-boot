# Phase 4 implementation plan — ledger-scoped journal (updated)

## Accounting mapping decision (resolved for server)

Demo postings (`posting.dart`) resolve accounts by **generated label** (e.g. `Accounts receivable — {ledger.name}`). The server uses UUID CoA accounts. **Mapping model:**

- Each ledger has `direction` (`RECEIVABLE` | `PAYABLE`) and optional `business_label`.
- Table `ledger_account_role` maps `(organization_id, ledger_id, role)` → `gl_account_id`.
- **Roles** (mirror demo): `PRIMARY` (AR or AP per direction), `SALES`, `RETURNS`, `EXPENSE`, `OPENING_BALANCE`, `ORG_BANK`, `CLEARING`.
- Org admin configures mappings when **creating a ledger** (or updates via API). Events never accept client account IDs for event-type posts.
- **Org-wide bank:** role `ORG_BANK` is stored once per organization (`ledger_id` NULL) and reused for receipt/payment events.

**Clearing (resolved for accounting, optional for display):** Each ledger maps `CLEARING` → a CoA account. For transfers, map **the same** clearing account on both ledgers (demo-equivalent). Demo strings `Inter-ledger clearing — A / B` are **names only**; the roadmap does not require auto-generated pair labels. Optional parity: create CoA accounts with descriptive names when provisioning ledgers — no schema change required.

## Authorization

| Role | Ledger read | Ledger write (post/transfer/reverse) |
|------|-------------|--------------------------------------|
| `ORG_ADMIN` | All ledgers in org | All ledgers in org |
| `MEMBER` + `VIEWER` grant | Granted ledger only | Denied |
| `MEMBER` + `MANAGER` grant | Granted ledger only | Granted ledger only |
| Unassigned member | Denied | Denied |

Uses `AuthorizationService.requireLedgerRead` / `requireLedgerManage`. Cross-org or unassigned IDs → **403**.

## API routes (additive `/api/v1`)

| Method | Path | Notes |
|--------|------|-------|
| GET | `/organizations/{orgId}/ledgers` | Visible ledgers + balances (paise) |
| POST | `/organizations/{orgId}/ledgers` | Org admin; body includes role→account map |
| GET | `/organizations/{orgId}/ledgers/{ledgerId}` | Detail + balance |
| GET | `/organizations/{orgId}/ledgers/{ledgerId}/entries` | Posted history (`fromDate`, `toDate`, `entryEvent`, pagination) |
| GET | `/organizations/{orgId}/ledgers/{ledgerId}/entries/{entryId}` | Entry detail (paise lines) |
| POST | `/organizations/{orgId}/ledgers/{ledgerId}/events` | Paise event post (`eventType`, `amountPaise`, …) |
| POST | `/organizations/{orgId}/ledgers/transfers` | Paired transfer (source, dest, amountPaise) |
| GET | `/organizations/{orgId}/ledgers/transfers/{transferId}` | Transfer detail |
| POST | `/organizations/{orgId}/ledgers/{ledgerId}/entries/{entryId}/reverse` | Ledger-scoped reverse; path `ledgerId` must match entry `ledger_id` |

**Legacy (compatibility — deprecation staged):** `/organizations/{orgId}/journal-entries` decimal-major drafts. See [legacy-journal-api-deprecation.md](legacy-journal-api-deprecation.md). **Preferred writes:** ledger-scoped paise routes above.

## Event types (demo-aligned)

`OPENING`, `INVOICE`, `RECEIPT`, `CREDIT_NOTE`, `BILL`, `PAYMENT`, `DEBIT_NOTE`, `TRANSFER_OUT`, `TRANSFER_IN` — validated against ledger `direction` per `eventsFor()` in demo.

## Paise

- Public ledger API: `amountPaise` as JSON integer (`long`), no floats.
- DB: `debit_paise`/`credit_paise` authoritative for ledger routes; `NUMERIC(19,2)` kept in sync on write.
- Legacy decimal API: reject amounts not exactly representable in paise.

## Transfers

- Same organization; source ≠ destination; caller `requireLedgerManage` on **both**.
- One TX: `ledger_transfer` row + two `POSTED` journal entries (`TRANSFER_OUT` / `TRANSFER_IN`) + shared `transfer_id`.
- Idempotency operation `TRANSFER` with canonical digest including both ledger IDs and amount.

## Reversal

- Mandatory `reason` (existing).
- **Authorization policy (server):** Ledger-scoped reversals require `requireLedgerManage` on the entry’s ledger (org admin or **ledger MANAGER**). This extends the roadmap’s org-admin-only wording — documented intentional extension in [phase-4-roadmap-gap-analysis.md](phase-4-roadmap-gap-analysis.md).
- Route `…/ledgers/{ledgerId}/entries/{entryId}/reverse` rejects when `{ledgerId}` does not match the entry’s `ledger_id` (generic forbidden; no ledger leak).
- Ledger-scoped reversals persist `ledger_id`, `amount_paise`, and `entry_event` on the reversal header so balances and history net correctly.
- Entries with `transfer_id` **cannot** be reversed individually (fail-closed until paired transfer reversal exists).
- One reversal per original (unchanged).

## Migrations (post-V7)

- **V8:** ledger metadata, `ledger_account_role`, `ledger_transfer`, journal `entry_event`/`transfer_id`/`amount_paise`, extend idempotency operations.
- No backfill of `ledger_id` on legacy org-wide entries.

## Idempotency

- `journal_write_idempotency` + SHA-256 of **canonical JSON** (length-prefixed strings, **preserved line order** for drafts).
- Operations: `CREATE_DRAFT`, `REVERSE`, `POST_EVENT`, `TRANSFER`.
- Post draft: state-based only (no header).

## Known partial items (post–Phase 4)

- Paired **transfer reversal** API not implemented (individual transfer legs rejected).
- Org-wide decimal journal API retained for compatibility — see deprecation doc.

## Tests & Compose

Integration tests for auth, events, transfers, balances, reversals (route ledger binding), idempotency, Flyway V8, `mvn clean test`, Compose health.

## Next phase

**Phase 5 — Reports** — [phase-5-readiness.md](phase-5-readiness.md). Reconcile: [phase-4-roadmap-gap-analysis.md](phase-4-roadmap-gap-analysis.md).