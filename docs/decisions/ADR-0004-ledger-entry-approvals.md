# ADR-0004: Ledger entry approvals

## Status

Accepted. Replaces the "stored, not enforced" note on `organization_configuration.ledger_logger_entry_approval_required` (V29).

## Who needs approval

When an organization turns on **Ledger logger entries need approval**, a ledger event (`POST /ledgers/{id}/events`)
is held for approval when the poster is **not** an organization admin and **not** a business admin of the ledger's
business. In practice that means ledger loggers (and legacy `MANAGER` grant holders without a business admin role).
Organization admins and business admins keep posting directly. Transfers and reversals already need business-admin
rights, so they never wait.

Turned off, every entry posts directly. Entries already waiting stay waiting and can still be approved, rejected or
withdrawn: switching the setting off never posts or drops anything silently.

## Where a waiting entry lives

A waiting entry is **not** a journal entry. It is a row in `ledger_entry_submission` holding the request
(event, amount, date, note, reference). Balances, history, reports and exports read only `journal_entry`, so nothing
changes there until the last required approval. At that moment the server posts the entry in the same transaction:
`created_by` is the submitter, `posted_by` is the approver whose approval completed it, and the submission keeps
`journal_entry_id`. A rejected or withdrawn submission never touches the ledger.

## Approval rule (policy)

A policy has three parts, plus one organization-wide switch:

| Part | Values | Meaning |
|------|--------|---------|
| `approverSource` | `BUSINESS_ADMINS`, `CUSTOM`, `NONE` | Who approves at the business level. `CUSTOM` names people for one business. `NONE` skips the business level. |
| `quorum` | `ANY`, `ALL` | One of those people, or every one of them (horizontal flow). |
| `orgAdminRequired` | boolean | An organization admin must also approve (vertical flow). |
| `orgAdminOverride` (organization-wide) | boolean | An approval by any organization admin completes the entry on its own. |

The organization has a default policy (`BUSINESS_ADMINS` or `NONE`). Each business can override it, which is the
only place `CUSTOM` approvers can be named. The cases asked for map like this:

| Case | Policy |
|------|--------|
| Any business admin approves | `BUSINESS_ADMINS` + `ANY` |
| All business admins approve | `BUSINESS_ADMINS` + `ALL` |
| Any business admin and an org admin | `BUSINESS_ADMINS` + `ANY` + `orgAdminRequired` |
| All business admins and an org admin | `BUSINESS_ADMINS` + `ALL` + `orgAdminRequired` |
| Org admin only | `NONE` + `orgAdminRequired` |
| Named approvers for one business, with or without org admin | `CUSTOM` + `ANY`/`ALL` (+ `orgAdminRequired`) |
| Org admin approval is final | `orgAdminOverride` on |

The levels are evaluated together, not in a fixed order: an organization admin may sign off before or after the
business level. The entry posts as soon as every required level is met.

### Rules that keep the flow from getting stuck or abused

- **The policy is frozen per submission.** The rule and the business-level approver list in force when the entry was
  submitted are stored on the submission, so editing a policy never changes entries already waiting.
- **No self-approval.** The submitter is never an approver of their own entry, even if they are also on a list.
- **People who leave drop out.** An approver who is no longer an active member (or, for `BUSINESS_ADMINS`, no longer a
  business admin of that business) is not counted or required. Under `ANY` + `BUSINESS_ADMINS`, a business admin added
  later can approve.
- **Nobody left to approve.** If the business level has no eligible approver at all, an organization admin's approval
  satisfies it.
- **Business admins stay in their lane.** A business admin can act only on entries of businesses they administer.
- **One rejection ends it.** Any eligible approver, and any organization admin, can reject with a reason. The
  submitter can withdraw while it waits. Both are final; the logger submits again if needed.
- **One decision per person.** Each person decides once; approving again is a no-op that returns the current state.
  The submission row is locked while deciding, so two final approvals can never post twice.

## Visibility

- **Pending approvals**: organization admins see every waiting entry; business admins and named approvers see the
  ones they can act on, plus everything waiting in businesses they administer.
- **Approval history**: organization admins see all of it; business admins see only their own businesses
  (and entries they decided themselves).
- **Submitters** see their own waiting and recently rejected entries on the ledger page, separate from posted
  transactions, and never in balances.

## Idempotency

A held entry is stored under the request's `Idempotency-Key`. Repeating the request with the same key and body
returns the same submission (202); a different body is a 409. The idempotency status lookup reports `submitted`
for a key that is waiting, and `committed` once it is approved and posted.
