# ADR-0003: Organization general ledger (Phase 4)

## Status

Accepted (Phase 4 foundation; superseded for **writes** by ledger-scoped paise API — see [phase-4-roadmap-gap-analysis.md](../phase-4-roadmap-gap-analysis.md))

## Decision

- Chart of accounts and journal are scoped by **`organization_id`** (not `ledger_id` in this phase).
- Amounts use **`NUMERIC(19,2)`** and Java `BigDecimal` with scale ≤ 2 (no floating point).
- Journal states: `DRAFT` (editable) and `POSTED` (immutable). Corrections via **reversal** only.
- Posting requires debits = credits; posting uses a single DB transaction with CAS `DRAFT→POSTED`.
- `ORG_ADMIN` writes; `MEMBER` reads within the organization.

## Idempotency (V7)

`Idempotency-Key` is tracked in `journal_write_idempotency` with operation type and SHA-256 digest. Mismatch → HTTP **409**; posting relies on draft/posted state (no header).

## Roadmap status

See [phase-4-roadmap-gap-analysis.md](../phase-4-roadmap-gap-analysis.md). **Roadmap Phase 4 core journal/ledger work is complete**; partial items (filters, entry detail, reversal `ledger_id` on reversal header) and legacy API deprecation are documented there.

## Deferred

Legacy org decimal journal **removal** (staged — [legacy-journal-api-deprecation.md](../legacy-journal-api-deprecation.md)); **Phase 5** reports ([phase-5-readiness.md](../phase-5-readiness.md)).