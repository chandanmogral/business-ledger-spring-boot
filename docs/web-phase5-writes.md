# Web Phase 5 — entry creation, transfers, reversal

## Scope

Phase 5 adds browser write workflows for server-generated ledger events, paired transfers, and entry reversal. Journal lines are never composed in the browser. Phase 6 administration and Phase 7 export UI are unchanged.

## BFF write routes

All routes require a valid BFF session, browser `Origin` validation, `X-CSRF-Token`, and `Idempotency-Key`. Scope query parameters (`org`, `business`) are revalidated against a fresh Spring access context before forwarding the server-held bearer token. Responses use `Cache-Control: no-store`.

| Method | BFF path | Spring path |
|--------|----------|-------------|
| POST | `/api/bff/financial/ledgers/{ledgerId}/events` | `/api/v1/organizations/{orgId}/ledgers/{ledgerId}/events` |
| POST | `/api/bff/financial/transfers` | `/api/v1/organizations/{orgId}/ledgers/transfers` |
| POST | `/api/bff/financial/ledgers/{ledgerId}/entries/{entryId}/reverse` | `/api/v1/organizations/{orgId}/ledgers/{ledgerId}/entries/{entryId}/reverse` |

Ledger routes verify the target ledger’s `businessId` is within the selected business scope. Transfer validates both ledgers.

Upstream errors map to safe BFF JSON: `400` validation, `403` forbidden, `409` idempotency conflict (`code: idempotency_conflict`), `401` unauthenticated, `502` upstream/retryable.

## Money handling

- UI accepts decimal rupee strings only; conversion uses `BigInt` via `rupeesToPaise`.
- BFF forwards `amountPaise` as a decimal integer **string** in JSON.
- Spring `PostLedgerEventRequest`, `TransferRequest`, and related DTOs deserialize paise through `ExactLongPaiseDeserializer` (string or JSON integer).
- BFF read/write paths preserve paise losslessly via `parseSpringJsonLossless`.

## Idempotency and retry

- The client generates one `Idempotency-Key` per intentional submission (`crypto.randomUUID()`).
- Retries after timeout or ambiguous failure reuse the same key and body; the UI blocks double-submit while pending.
- HTTP `409` indicates the key was reused with different payload — the UI does not rotate the key automatically.
- “Retry with same key” is offered only for retryable failures (`financialWriteJson` network/timeout/5xx); it is hidden for `409` conflicts.

### Retryable client failures

- `financialWriteJson` wraps `fetch` in try/catch, uses an abortable **60s** bounded timeout, and never throws to callers.
- Timeout → `{ code: timeout, retryable: true, ambiguous: true }` (server may have committed). `writeFailureMessage` prioritizes the timeout-specific warning over generic `body.message`.
- Network / fetch rejection → `{ code: network_error, retryable: true, ambiguous: true }`.
- Write screens clear `pending` in `finally` and gate the retry affordance with `reduceWriteSubmitResult()`.

### Immutable request / idempotency key pairing

- On first confirmed submit, `WriteAttemptController` freezes `{ idempotencyKey, serializedBody, path }`.
- **Retry** resends that frozen JSON and key; it never rebuilds from editable form state.
- If the user edits any field after an ambiguous failure, **Retry with same key** is removed, submit is blocked until the user checks ledger history or clicks **Abandon uncertain attempt** (new key only after abandon, with acknowledgement checkbox).
- Event posting, transfer, and reversal share this controller.

### Ambiguous recovery across navigation and refresh

- **Check ledger history** opens in a **new tab** so the form stays mounted with the frozen attempt.
- On ambiguous failure, the BFF stores an **AES-GCM encrypted** snapshot in `web_bff.session.ambiguous_write_ciphertext` (per BFF session; not `localStorage`). New ciphertext uses a **versioned envelope** (`0x01 0x01` + session-bound AES-GCM with AAD `ambiguous-write-v1:{sessionId}`).
- **Legacy** pre-envelope snapshots cannot be bound to a session; invalid ciphertext is dropped via **compare-and-set** (exact ciphertext bytes plus matching slot key and request digest, including `NULL`) so a concurrent reservation cannot be wiped by a stale reader. The **V16 slot key is preserved** until idempotency status is checked and the user explicitly abandons. The UI shows “check ledger history — recovery unavailable” when verification fails.
- **Pre-V17 V16 slots** (`ambiguous_write_slot_key` set, `ambiguous_write_request_digest` null) may exist without browser-persisted ciphertext if the write became ambiguous before the client `PUT` snapshot. `GET` returns `unresolvedLegacySlot` (not an empty “no recovery” state). The BFF **does not** attach a new digest or ciphertext for that slot (`409 unresolved_legacy_write`); retry is allowed only when a session-bound snapshot already exists and its canonical digest matches. A matching snapshot triggers **digest backfill** via compare-and-set; abandon/`DELETE` clears slot+digest+ciphertext together (never success while a slot remains). The UI blocks review/submit until commit is checked and the slot is abandoned.
- **Reserve → execute → client-ack lifecycle** (Flyway **V16** slot key, **V17** request digest):
  1. Before Spring, the BFF runs one transaction: `SELECT … FOR UPDATE`, sets `ambiguous_write_slot_key`, `ambiguous_write_request_digest` (SHA-256 of kind, scope, BFF path, serialized body, idempotency key), and encrypts the full recovery record into `ambiguous_write_ciphertext`. If reservation/persist fails (encryption/config, database, or transaction error), **Spring is not called** and the BFF returns `503` `recovery_persist_failed` with `Cache-Control: no-store` (generic body, no internal details).
  2. Same idempotency key with a **different** digest → `409 request_mismatch`. A **different** key while a slot is held → `409 unresolved_write_attempt`.
  3. After Spring returns, the BFF **does not** clear slot/snapshot on HTTP success. The browser must **DELETE** `/api/bff/financial/ambiguous-attempt` with the matching idempotency key (client ack) after it processes the success. Until then, refresh restores the exact frozen request; idempotency status can show `committed`.
  4. **Definitive pre-commit rejection** (BFF clears slot+digest+ciphertext via compare-and-set): Spring `400` validation, `403` forbidden, `409` `idempotency_conflict`. Treat anything else as possibly committed: `401`, `5xx`, fetch/network errors, malformed JSON on `200`, and client-visible timeouts.
  5. Client **PUT** may only update taint flags on an identical frozen attempt; **DELETE** clears only when the key/digest CAS matches (or acknowledged abandon).
- At most **one unresolved financial write per BFF session** across orgs, businesses, and kinds. The snapshot is always returned to an active session; the UI restores the recorded kind/scope or blocks until the user switches org, retries, checks status, or abandons.
- Expired, idle-expired, or revoked sessions cannot read, write, or clear recovery data. Logout clears the snapshot.
- Financial POST routes reject a different `Idempotency-Key` while a snapshot exists (`409 unresolved_write_attempt`). Retry must reuse the frozen key; ambiguous `PUT`/`DELETE` use dedicated maintenance paths.
- Persistence/clear failures fail closed: the UI does not treat recovery as saved or cleared until the BFF returns success. Failed compare-and-set **clear** (definitive rejection or client DELETE ack) returns `503` `recovery_clear_failed` without wiping recovery state.
- `PUT /api/bff/financial/ambiguous-attempt` validates version, kind, idempotency key bounds, allowed path/body shape, scope match, and JSON size before encrypting.
- `DELETE /api/bff/financial/ambiguous-attempt` clears on success (matching key) or acknowledged abandon (`abandon-*` maintenance key); unrelated keys cannot clear another attempt.
- `GET /api/bff/financial/idempotency-keys/{key}/status` proxies Spring `GET .../ledger-writes/idempotency-keys/{key}`. Active org membership is required before any lookup. **Committed** details are returned only when the caller has ledger read on the result; otherwise the response is **unknown** (same as a missing key). No request digests or write payloads are exposed.

Automated coverage: `bff-ambiguous-write.test.ts`, `ambiguous-write-validate.test.ts`, `bff-financial-write.guard.test.ts`, `write-attempt-controller.test.ts`, `ambiguous-write-recovery.test.ts`, `financial-write.test.ts`, `write-submit-flow.test.ts`, and Spring `LedgerJournalIntegrationTest` idempotency status cases.

## Authorization matrix (presentation)

Capabilities come from the server access context and per-ledger summary `capabilities`. Spring remains authoritative.

| Role / grant | Post event | Transfer | Reverse |
|--------------|------------|----------|---------|
| ORG_ADMIN | Yes (scoped org) | Yes | Yes |
| BUSINESS_ADMIN | Yes (assigned businesses) | Yes (manage both ledgers) | Yes |
| LEDGER_LOGGER | Yes | No | No |
| LEDGER_VIEWER | No | No | No |
| Legacy MANAGER grant | Merged into business caps: post + transfer + reverse | Yes (server manage) | Yes |

Reversal UI requires `write.reversal` and hides when `transferId` or `reversedByEntryId` is set on the entry.

## UI surfaces

- `/new-entry` — guided post event and paired transfer with review step.
- Ledger detail — links to write flows when capabilities allow.
- Entry detail — reversal panel when eligible.

## BFF write guard tests

Focused Vitest coverage (mocked session / Spring, no database):

- `bff-financial-write.guard.test.ts` — disallowed Origin, **missing Origin**, invalid CSRF, **missing `X-CSRF-Token`**, malformed idempotency key, valid happy path on `requireBffFinancialWrite()`.
- `bff-financial-write-routes.test.ts` — event, transfer, and reversal routes reject bad Origin / missing idempotency before `springFinancialPost`, and forward valid requests with `Cache-Control: no-store`.
- Financial BFF origin/unauthenticated denials use `Cache-Control: no-store` via `assertBrowserOrigin` / `unauthorized`.

## Known gaps

- Immutable retry policy is covered by `WriteAttemptController` tests (form-edit-after-timeout case included). Browser E2E is still Phase 8.
- No browser E2E for passkey + write flows (Phase 8).
- Transfer deep-link preselection (`?mode=transfer`) not implemented; both flows share `/new-entry`.
- Ledger refresh after success relies on `router.refresh()`; optimistic cache invalidation not added.