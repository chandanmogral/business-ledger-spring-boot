# Web Phase 3 — App shell & access context

## Role / capability matrix (server-enforced)

| Role | Ledger read | Ledger manage (post/transfer/reverse) | Business APIs | Org admin |
|------|-------------|----------------------------------------|---------------|-----------|
| ORG_ADMIN (membership) | All org ledgers | All org ledgers | All businesses | Yes |
| BUSINESS_ADMIN (assignment) | Ledgers in business | Ledgers in business | Assigned business | No |
| LEDGER_LOGGER | Ledgers in business | Post entries only (not transfer/reversal) | Assigned business | No |
| LEDGER_VIEWER | Ledgers in business | No | Assigned business | No |

Legacy `ledger_access_grant` (VIEWER/MANAGER) remains authoritative **per ledger** when present: a VIEWER grant denies post/manage on that ledger even if the user has LEDGER_LOGGER on another business. MANAGER grants retain full write, transfer, and reversal.

Business assignments add scope without widening grants. `requireLedgerPost` covers entry posting; `requireLedgerManage` covers transfer and reversal (BUSINESS_ADMIN and legacy MANAGER only).

## Navigation scope

Each business in access-context includes its own `capabilities` from `BusinessCapabilityMatrix`. The UI unions capabilities for:

- **ORG_ADMIN:** organization-wide list (ignores business selection for navigation).
- **No businesses selected:** union of all assigned businesses in the organization.
- **One or more selected:** union of only selected businesses (narrower nav without granting access).

While scope validation is pending or forbidden, the shell shows minimal navigation (`nav.more` only).

UI `capabilities` are presentation hints only; each API call is re-authorized.

## APIs

- `GET /api/v1/access-context` — organizations, assigned businesses, roles, navigation capabilities.
- `GET /api/v1/organizations/{organizationId}/businesses` — businesses visible to the caller.
- `GET /api/v1/organizations/{organizationId}/businesses/{businessId}` — single business when readable.

## BFF

- `GET /api/bff/access-context` — safe access context (`Cache-Control: no-store`).
- `POST /api/bff/access-context/scope` — revalidates selected `organizationId` / `businessIds`.
- Invitation onboard: `POST /api/bff/auth/invitation/onboard/register/options|verify` forwards `X-Invitation-Token` only; issues opaque session cookie on verify.

## Migration V14

One business per existing ledger (`business.id = ledger.id`) to avoid label-merge widening. Active grants copied to `business_user_assignment` (`MANAGER` → `LEDGER_LOGGER`, `VIEWER` → `LEDGER_VIEWER`).

## Invitation URLs

`INVITATION_ACCEPT_BASE_URL` must point at the web route (for example `http://127.0.0.1:3000/invite/accept`). Tokens are appended in the **URL fragment** (`#t=…`), read client-side, then cleared from history.

## Scope selection

Business multi-select narrows UI context only. Changing organization clears business filters server-side via BFF scope validation. Revoked assignments fail on the next access-context or API call.

## Organization isolation

- Access-context lists only organizations with an **active membership** for the signed-in user.
- **ORG_ADMIN** in organization A does **not** grant access to organization B unless the user also has active membership in B.
- Business and ledger IDs are always validated with **`(organizationId, id)`** composite scope on the server. A business or ledger from B returns generic **403** when used under organization A’s path — no cross-tenant data in responses.
- Org-admin business lists and selectors include **ACTIVE** businesses in that organization only (archived businesses excluded).
- BFF scope validation rejects business IDs that are not in the selected organization’s access-context business list (UI cannot widen scope by ID manipulation).

Regression coverage: `OrganizationIsolationIntegrationTest` (Spring) and `organization-isolation.test.ts` (BFF scope validator).