# Phase 6 — Business and organization administration

Spring remains authoritative. The web UI hides controls using access-context capabilities (`admin.organization`, `admin.business`, `admin.invitations`). A hidden control is not a security boundary.

## Authorization

| Actor | Businesses | Assignments | Invitations | Ledger setup |
|-------|------------|-------------|-------------|--------------|
| ORG_ADMIN | Create, rename, archive in the selected organization | Any business role on businesses in that organization | Create, list, revoke | Create ledgers bound to a business |
| BUSINESS_ADMIN | Rename assigned businesses only | LEDGER_LOGGER and LEDGER_VIEWER on assigned businesses | No | Create ledgers for assigned businesses |
| LEDGER_LOGGER / LEDGER_VIEWER | No administration workspace | No | No | No |

Business selection only narrows the current view. It does not grant access. Cross-organization identifiers are rejected by organization-scoped lookups.

Per-ledger VIEWER/MANAGER grants still take precedence over a broader business role. Business admins cannot grant `BUSINESS_ADMIN` or `ORG_ADMIN`.

Archiving a business sets status `ARCHIVED` and keeps journal history. It does not delete accounting rows.

## APIs (Spring)

Organization-scoped:

- `GET/POST /api/v1/organizations/{organizationId}/businesses`
- `GET /api/v1/organizations/{organizationId}/businesses/managed`
- `GET/PATCH /api/v1/organizations/{organizationId}/businesses/{businessId}` (`name`, or `archive` + `archiveReason`)
- `GET /api/v1/organizations/{organizationId}/members`
- `GET /api/v1/organizations/{organizationId}/business-assignments`
- `GET/POST /api/v1/organizations/{organizationId}/businesses/{businessId}/assignments`
- `PATCH /api/v1/organizations/{organizationId}/businesses/{businessId}/assignments/{userId}`
- `POST .../assignments/{userId}/revoke`
- Existing ledger create: `POST /api/v1/organizations/{organizationId}/ledgers` with `businessId`, `displayName`, `direction`, `orgBankAccountId`, and `roleAccounts`. New ledgers use a distinct ledger id; `businessId` is the relationship.
- **Idempotency (Flyway V19 `app.admin_write_idempotency`):** `POST` business, ledger, and invitation require `Idempotency-Key` (8–200 characters). The key is unique across organizations. The same key, operation, and canonical request returns the original resource. A different body, operation, or organization returns `409`. Ledger create does not use the financial ambiguous-write slot; durable server idempotency covers a lost success response when the same key is retried.
- **Invitation replay secret (Flyway V20 `app.invitation_idempotency_replay`):** a keyed invitation create stores the token in a separate AES-256-GCM ciphertext. Additional authenticated data is `invitation-replay-v1:{organizationId}:{invitationId}:{idempotencyKey}`. Encryption uses the invitation delivery key ring (`key_id` on the row). The delivery ciphertext is still deleted after a successful send, accept, revoke, or terminal outbox cancellation. The replay secret remains until the invitation is accepted, revoked, superseded, or expired, and is not returned by list or status APIs, logs, or outbox JSON. A matching retry while the invitation is usable returns the same id and token. After it is no longer usable, the same key returns `409` and the replay secret is removed.
- **Browser retry:** each pending business, ledger, and invitation create stores its idempotency key and canonical request body in `sessionStorage`, scoped to the active BFF session id, operation, and organization. Invitation tokens are not stored. A refresh or return to the page restores that attempt and asks for a retry or an explicit discard. The key rotates only after confirmed success or discard. A network failure (`0`, `502`, `503`, `504`) or `409` keeps the attempt.
- Existing invitation create/list/revoke. List and delivery status omit tokens, ciphertext, and outbox payloads. The raw token is returned only on create for the inviter to copy a fragment link (`/invite/accept#t=`).

Audit rows for access changes record actor, target, action, and reason through the existing audit writer.

## BFF

Same-origin routes under `/api/bff/admin/*` require an active session. Writes require exact Origin and CSRF. Ledger create requires `Idempotency-Key`. Responses use `Cache-Control: no-store`. The BFF forwards only the documented JSON fields to the fixed Spring base URL.

## Web UI

`/admin` (`AdminWorkspace`) tabs:

- Businesses — list, create (org admin), rename, archive confirmation.
- Team access — role per person and business; assign one member to one or more businesses; change role; revoke with confirmation.
- Invitations — organization MEMBER or ORG_ADMIN invite, delivery status, revoke, one-time link held only in component state.
- Ledger setup — business, display name, direction, bank GL account, and role-account mappings.

After mutations the page reloads admin data and refreshes the shell so revoked businesses disappear from access context.

## Tests

- `BusinessAdministrationIntegrationTest` — create business + ledger binding, business-admin limits, cross-organization denial, revocation drops the business from access context.
- `bff-admin.test.ts` — capability gates used by the BFF.

## Operations

No new Flyway migration is required for Phase 6 administration. Business and assignment tables already exist (including V14 business assignments). Do not edit applied migrations.
