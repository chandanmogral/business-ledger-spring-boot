# Phase 6 — Business and organization administration

Spring remains authoritative. The web UI hides controls using access-context capabilities (`admin.organization`, `admin.business`, `admin.invitations`). A hidden control is not a security boundary.

## Authorization

| Actor | Businesses | Assignments | Invitations | Accounts | Ledger setup | Users |
|-------|------------|-------------|-------------|----------|--------------|-------|
| ORG_ADMIN | Create, rename, archive in the selected organization | Any business role on businesses in that organization | Create, list, revoke | Create and list the organization chart of accounts | Create ledgers bound to a business | List every member and provision a password user |
| BUSINESS_ADMIN | Rename assigned businesses only | LEDGER_LOGGER and LEDGER_VIEWER on assigned businesses | No | No | Create ledgers for assigned businesses | List users only for businesses they administer |
| LEDGER_LOGGER / LEDGER_VIEWER | No administration workspace | No | No | No | No | No |

Business selection only narrows the current view. It does not grant access. Cross-organization identifiers are rejected by organization-scoped lookups.

Per-ledger VIEWER/MANAGER grants still take precedence over a broader **ALL** business role. Business admins cannot grant `BUSINESS_ADMIN` or `ORG_ADMIN`.

Provisioned users (Flyway **V22**) are different. `business_user_assignment.ledger_scope` is `ALL` for existing assignments, which keeps every ledger in that business. A provisioned assignment is `SELECTED` and is limited to rows in `business_assignment_ledger`. An empty selection is not treated as all ledgers. A legacy `ledger_access_grant` cannot add a ledger or a stronger action on top of a `SELECTED` assignment. `LEDGER_VIEWER` stays read-only. `LEDGER_LOGGER` can post only on the selected ledgers and cannot transfer or reverse.

The Users create form does not send invitations and does not grant organization admin, business admin, transfer, or reversal. Confirm password stays in the browser. The account is an active `MEMBER` of only the selected organization, with `passwordChangeRequired`. The first sign-in shows a password change page. **Skip for now** dismisses that page for the current BFF session only and does not clear the database flag. The reminder returns on the next sign-in. A successful password change clears the flag. There is no email reset.

Archiving a business sets status `ARCHIVED` and keeps journal history. It does not delete accounting rows.

## APIs (Spring)

Organization-scoped:

- `GET/POST /api/v1/organizations/{organizationId}/businesses`
- `GET /api/v1/organizations/{organizationId}/businesses/managed`
- `GET/PATCH /api/v1/organizations/{organizationId}/businesses/{businessId}` (`name`, or `archive` + `archiveReason`)
- `GET /api/v1/organizations/{organizationId}/users` — organization admin sees every member; business admin sees only users and assignment details for businesses they administer.
- `POST /api/v1/organizations/{organizationId}/users` — organization admin only. Requires `Idempotency-Key`. The request digest is an HMAC that covers the password so a retry matches without storing a guessable password hash. The response returns username, organization slug, and `passwordChangeRequired`, never the password.
- `GET /api/v1/organizations/{organizationId}/members`
- `GET /api/v1/organizations/{organizationId}/business-assignments`
- `GET/POST /api/v1/organizations/{organizationId}/businesses/{businessId}/assignments`
- `PATCH /api/v1/organizations/{organizationId}/businesses/{businessId}/assignments/{userId}`
- `POST .../assignments/{userId}/revoke`
- Existing account create: `POST /api/v1/organizations/{organizationId}/accounts` with `code`, `name`, `accountType` (`ASSET`, `LIABILITY`, `EQUITY`, `REVENUE`, `EXPENSE`), `normalBalance` (`DEBIT` or `CREDIT`), and optional `parentAccountId`. ASSET and EXPENSE use DEBIT. LIABILITY, EQUITY, and REVENUE use CREDIT. There is no automatic chart seed; each organization creates the accounts it uses.
- Existing ledger create: `POST /api/v1/organizations/{organizationId}/ledgers` with `businessId`, `displayName`, `direction`, `orgBankAccountId`, and `roleAccounts`. New ledgers use a distinct ledger id; `businessId` is the relationship. `orgBankAccountId` maps an existing GL account as the organization bank account.
- **Idempotency (Flyway V19 `app.admin_write_idempotency`):** `POST` business, ledger, and invitation require `Idempotency-Key` (8–200 characters). The key is unique across organizations. The same key, operation, and canonical request returns the original resource. A different body, operation, or organization returns `409`. Ledger create does not use the financial ambiguous-write slot; durable server idempotency covers a lost success response when the same key is retried.
- **Invitation replay secret (Flyway V20 `app.invitation_idempotency_replay`):** a keyed invitation create stores the token in a separate AES-256-GCM ciphertext. Additional authenticated data is `invitation-replay-v1:{organizationId}:{invitationId}:{idempotencyKey}`. Encryption uses the invitation delivery key ring (`key_id` on the row). The delivery ciphertext is still deleted after a successful send, accept, revoke, or terminal outbox cancellation. The replay secret remains until the invitation is accepted, revoked, superseded, or expired, and is not returned by list or status APIs, logs, or outbox JSON. A matching retry while the invitation is usable returns the same id and token. After it is no longer usable, the same key returns `409` and the replay secret is removed.
- **Browser retry:** each pending business, ledger, and invitation create stores its idempotency key and canonical request body in `sessionStorage`, scoped to the active BFF session id, operation, and organization. Invitation tokens are not stored. A refresh or return to the page restores that attempt and asks for a retry or an explicit discard. The key rotates only after confirmed success or discard. A network failure (`0`, `502`, `503`, `504`) or `409` keeps the attempt.
- Existing invitation create/list/revoke. List and delivery status omit tokens, ciphertext, and outbox payloads. The raw token is returned only on create for the inviter to copy a fragment link (`/invite/accept#t=`).

Audit rows for access changes record actor, target, action, and reason through the existing audit writer.

## BFF

Same-origin routes under `/api/bff/admin/*` require an active session. Writes require exact Origin and CSRF. Account create also requires organization-admin capability and forwards only `code`, `name`, `accountType`, `normalBalance`, and optional `parentAccountId` to `POST /api/v1/organizations/{organizationId}/accounts`. Ledger create requires `Idempotency-Key`. Responses use `Cache-Control: no-store`. Errors stay generic. The BFF forwards only the documented JSON fields to the fixed Spring base URL.

## Web UI

`/admin` (`AdminWorkspace`) tabs:

- Businesses — list, create (org admin), rename, archive confirmation.
- Team access — role per person and business; assign one member to one or more businesses; change role; revoke with confirmation.
- Invitations — organization MEMBER or ORG_ADMIN invite, delivery status, revoke, one-time link held only in component state.
- Accounts — organization admin lists active GL accounts and creates a code, name, type, normal balance, and optional parent. Create the chart before a business ledger. A successful create refreshes the list and the Ledger setup selectors.
- Ledger setup — business, display name, direction, bank GL account, and role-account mappings. The bank selector maps an existing GL account as the organization bank account.
- Users — organization admin provisions a password user (name, contact, address, username, initial password, businesses, ledgers, and `LEDGER_VIEWER` or `LEDGER_LOGGER`). Business admin sees the filtered list and no create form. Passwords are not stored in `sessionStorage`.

Setup order for a new organization: create GL accounts, then create a business, then create a ledger that references those accounts. The server does not seed a shared chart.

After mutations the page reloads admin data and refreshes the shell so revoked businesses disappear from access context.

## Tests

- `BusinessAdministrationIntegrationTest` — create business + ledger binding, business-admin limits, cross-organization denial, revocation drops the business from access context.
- `bff-admin.test.ts` — capability gates used by the BFF.

## Operations

No new Flyway migration is required for Phase 6 administration. Business and assignment tables already exist (including V14 business assignments). Do not edit applied migrations.
