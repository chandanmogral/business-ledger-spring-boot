# Phase 4 roadmap gap analysis

**Authoritative roadmap:** `businessLedger/BACKEND_PLAN.md`  
**Server:** Flyway V1–V8, 90 integration/unit tests (`mvn clean test`).

## Phase 4 completion statement

**Roadmap Phase 4 journal/ledger requirements are complete** for production-shaped operations: ledger-scoped paise API, events, transfers, idempotency, balances/history with filters, entry detail, reversal with ledger association, and transfer-leg fail-closed.

Remaining: paired transfer reversal (product/API), legacy decimal API sunset (staged doc), optional clearing display names.

---

## Reversal and balance (verified)

| Topic | Before | After |
|-------|--------|-------|
| Reversal `ledger_id` | `insertPosted` left null | `insertLedgerReversalPosted` copies `ledger_id`, `amount_paise`, `entry_event` |
| Balance after reverse | Original counted; reversal excluded | Nets to zero on PRIMARY account |
| History | Reversal invisible on ledger | Both entries in `GET …/entries` |
| Transfer legs | Could reverse one side | **Rejected** if `transfer_id` set |

---

## Reversal authorization policy

| Source | Policy |
|--------|--------|
| `BACKEND_PLAN.md` § Security | Organization admin only |
| **Server product policy** | Org admin **or** ledger **MANAGER** on the entry’s ledger (`AuthorizationService.requireLedgerManage`) |

**Decision:** Keep MANAGER reversal as an **intentional extension** for delegated ledger operations (documented here and in implementation plan). Amend Flutter `BACKEND_PLAN.md` when editing that repo to record this extension.

Org-wide `/journal-entries/{id}/reverse` without ledger context remains **org-admin** (or ledger manage when `ledger_id` present).

---

## Phase 4 requirement matrix (current)

| Requirement | Status |
|-------------|--------|
| Ledger CRUD/read, events, transfers, paise | **Complete** |
| Balances reconcile with posted lines incl. reversals | **Complete** |
| History filters + entry detail | **Complete** |
| Reversal reason, audit, route ledger binding | **Complete** |
| Paired transfer reversal | **Blocked** — individual leg reversal rejected |
| Legacy decimal journal API | **Compatibility** — [legacy-journal-api-deprecation.md](legacy-journal-api-deprecation.md) |
| Pair-specific clearing **names** | **Optional** — shared clearing GL via role mapping |

---

## Phase 5 status

Initial report endpoints shipped; see [phase-5-readiness.md](phase-5-readiness.md). **Not complete:** async export jobs, org timezone column, entry search across org, performance profiling.

---

## Suggested `BACKEND_PLAN.md` amendments (Flutter repo — not edited here)

1. Phase 4 exit: ledger MANAGER may reverse ledger-scoped entries.
2. Transfer reversal: require future paired API; until then single-leg reversal disallowed.
3. Phase 5 started: overview + date-bounded activity reports (paise).

---

## Next phase

Continue **Phase 5** (exports, search, timezone, indexes). Phase 6 hosting unchanged in sequence.