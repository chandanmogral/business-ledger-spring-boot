# React Web UI Development Plan

## 1. Purpose

Build a production-ready browser interface for Business Ledger using React and TypeScript with Next.js. The web project lives in this repository under `web/`; the Flutter client remains in its own repository.

The web application is a client of the versioned Spring API. Spring remains authoritative for identity, organization and business scope, authorization, accounting rules, financial history, reports, and export access. The Next.js BFF handles the browser session boundary and forwards authorized requests; it must not become a second accounting backend.

This plan is the web implementation roadmap and identifies server work required to support it. It does not resume the paused backend Phase 5 work except where a web prerequisite requires a focused API/security change.

## 2. Product and UX goals

The web experience should feel consistent with the Flutter demo: smooth, convenient, helpful, and easy to understand. Reuse its visual language (colors, typography, spacing, labels, INR conventions, and interaction patterns) where appropriate, while adapting navigation and layouts to desktop and mobile browsers.

Core areas:

- **Overview** — balances, business summaries, recent activity, and attention items within the user's permitted scope.
- **Businesses and ledgers** — assigned-business selector, ledger list, balances, history, and details.
- **New entry** — guided business/ledger/event flow, clear preview, and confirmation.
- **Activity and reports** — search, filters, details, date-range reports, and exports.
- **Administration** — business and access management available to the user's role.
- **More / settings** — organization or business settings and passkey/session management as supported.

Keep the active organization and business scope visible. A business selector narrows the view; it never grants access. Provide responsive layouts, keyboard operation, accessible form labels, clear loading/empty/error states, and confirmations for financial writes.

## 3. Target architecture and repository layout

Use one repository for the Spring API and Next.js web application, with separate directories and independent runtime images:

```text
business-ledger-server/
├── pom.xml
├── mvnw
├── src/                         # Spring Boot API
├── web/
│   ├── package.json
│   ├── next.config.ts
│   ├── src/ or app/
│   ├── Dockerfile
│   └── tests/
├── compose.yaml                 # Local API + database + web stack
├── docs/
└── .github/workflows/
```

Keep the existing Spring Maven project at the repository root. Do not put React code under `src/main`, package a running Next server inside the Spring JAR, or launch Node as a child process from the JVM.

Next.js request-time BFF routes require a Node-capable runtime; static export does not support the dynamic route, cookie, and request behavior needed for the BFF. Build the web service as its own Docker image. Docker Compose provides one-command local stack startup, while CI builds and tests the Java and web applications independently. Production deploys the API and web/BFF as separately scalable services from the same repository revision.

The BFF must call a fixed, server-configured Spring API origin. It must not construct arbitrary outbound destinations from browser input. The browser should call same-origin BFF routes for authenticated API operations. Spring continues to validate bearer identity and resource-level authorization on every API request.

## 4. Browser session and token policy

### 4.1 Required behavior

A user who is actively working should remain signed in while their session is within its absolute lifetime. Inactivity ends the session. Regardless of activity, a session must expire no later than 24 hours after successful passkey authentication; the user then signs in again with a passkey.

Approved initial settings (configurable by environment, enforced server-side in Phase 2):

- **Access JWT:** short-lived (local default **15 minutes** / 900s).
- **Idle timeout:** **30 minutes** since the last meaningful authenticated activity.
- **Absolute session lifetime:** **24 hours** from successful passkey verification. Refresh and activity must never move this deadline.
- **Expiry notice (UX):** show a warning shortly before idle expiry and allow the user to continue if still within the absolute limit (timers are UX-only; BFF enforces expiry).

### 4.2 Recommended BFF token handling

The browser receives only a cryptographically random opaque session identifier in a cookie such as `__Host-bl_session`. The cookie is `HttpOnly`, `Secure`, `SameSite=Lax` (or stricter if the invite/passkey flow permits), `Path=/`, and has no `Domain` attribute. The browser must never receive or persist a refresh token in localStorage, sessionStorage, IndexedDB, or JavaScript state.

The BFF stores session data in a shared durable store so any web replica can serve any request. A session record contains a hash of the opaque ID, the user/session reference, encrypted Spring refresh credential, short-lived access credential or its expiry, creation time, last activity, idle expiry, absolute expiry, and revocation state. Encrypt secrets at rest, use managed keys, and redact credentials from logs. Do not use process memory as the session store.

The BFF coordinates refresh-token rotation so parallel tabs or simultaneous requests cannot race and accidentally trigger refresh-token reuse revocation. Use a per-session lock/lease or equivalent atomic refresh transition. Refresh only when required, update the stored credential atomically, and revoke the Spring refresh session when the user logs out or the BFF session expires. Spring must also enforce the maximum session lifetime; the BFF is not the sole enforcement point.

### 4.3 Activity and security behavior

- Count authenticated API activity and a throttled, same-origin activity signal from a visible, actively used UI as activity. Do not write to the session store on every mouse movement; throttle updates.
- Do not extend sessions from background polling, hidden tabs, or automated health requests.
- The BFF checks idle and absolute expiry on every authenticated request. Client timers are for UX only.
- At idle or absolute expiry, invalidate the BFF session, revoke the underlying refresh session where possible, clear the cookie, and return an unauthenticated response.
- On explicit logout, revoke server-side state before clearing the cookie.
- Protect cookie-authenticated state-changing requests against CSRF with anti-CSRF tokens and strict Origin/Referer validation. SameSite is defense in depth, not the only CSRF control.
- Do not log tokens, passkey assertions, invitation tokens, or unnecessary financial details.
- BFF session authorization is not a replacement for Spring authorization. Spring must re-evaluate active membership, business assignments, ledger grants, and object scope.

## 5. Role and business-scope model

The requested UI roles are business-scoped. Current server contracts primarily expose organization membership and ledger VIEWER/MANAGER grants; business CRUD, business assignments, and a business-to-ledger foreign-key relationship are not present in the currently reviewed HTTP surface. Implement the server contract before presenting these roles as functional UI controls.

Recommended model:

- A user can have a different role in each business assigned to them.
- Enforce at most one effective business role per user/business pair to avoid ambiguous permissions.
- Organization admin is organization-wide and can see all businesses and ledgers.
- Business admin can administer only assigned businesses and their users/ledgers, but cannot change organization-wide settings or access another business.
- Ledger logger can read permitted ledgers/reports and create/post permitted entries. A transfer is allowed only when the user can manage both source and destination ledgers. Do not grant reversal unless the server policy explicitly permits it.
- Ledger viewer is read-only within assigned businesses and permitted ledgers; read-only exports follow the same server scope.
- A user may be assigned to multiple businesses, potentially with different roles in each. Selecting one or several assigned businesses narrows dashboard/report results.
- Any requested business or ledger outside the server-resolved assignment is rejected with the existing generic forbidden behavior. Do not silently widen scope or trust IDs sent by the UI.

“Adding support” for ledger logger is interpreted here as adding/posting ledger entries. If it means attaching files/documents to entries, treat that as a separate API and storage requirement with its own authorization, size, malware-scanning, retention, and export decisions.

## 6. Server contract work required for web

Before implementing dependent UI flows, reconcile and update OpenAPI against actual controllers and add the required server capabilities. Do not make frontend-only role checks authoritative.

1. **Business model and APIs**
   - Add organization-scoped business CRUD and status behavior.
   - Relate ledgers to stable business IDs (not only display labels); define migration/backfill behavior for existing ledgers.
   - Define whether business deletion is blocked, archived, or otherwise retained when ledgers/history exist.

2. **Business assignments and authorization**
   - Add business role assignments for BUSINESS_ADMIN, LEDGER_LOGGER, and LEDGER_VIEWER.
   - Add APIs for organization admins and authorized business admins to assign/revoke users within their allowed scope.
   - Add a server-provided access-context response (or expand `/api/v1/me`) with organization memberships, business assignments, roles, and capabilities needed to render navigation. Treat it as UI context only; authorize each operation from current server state.
   - Enforce business scope in ledger list/detail/history/entry detail/event/transfer/reversal, report/search/activity, export creation/status/download, and any future business operation.
   - Invalidate or immediately re-check cached assignments after revocation, role change, or business suspension.

3. **Browser authentication integration**
   - Define the BFF session store ownership, schema/service interface, encryption-key rotation, and cleanup/expiry behavior.
   - Ensure login exchanges verified passkey results for tokens only on the server and the browser receives only the opaque cookie.
   - Preserve Spring refresh rotation/reuse detection and logout/revocation semantics.
   - Add bounded idle expiry and absolute 24-hour lifetime enforcement in both web session and Spring refresh session policy.
   - Configure the exact production WebAuthn RP ID and origin, HTTPS, trusted proxy behavior, and CSRF/origin validation.
   - Document local development origins and any secure-context/passkey emulator limitations.

4. **Existing API contract cleanup**
   - Complete OpenAPI request/response/error documentation for the routes used by web.
   - Document pagination, filters, paise integer semantics, idempotency, stable error codes, role requirements, and export behavior.
   - Add a generated or centrally maintained TypeScript API client after the contract is accurate.

## 7. Phased delivery

### Phase 0 — Product, access, session, and API contract

**Work**

- Approve the four role definitions and the business-to-ledger scope model.
- Confirm if business admins can invite/assign users and configure ledger mappings inside their businesses.
- Confirm logger transfer/reversal permissions and whether “support” includes attachments.
- Approve 30-minute idle timeout or set another value; confirm 24-hour absolute cap.
- Design BFF session storage and refresh rotation concurrency behavior.
- Reconcile OpenAPI to current server code; define missing business/assignment/auth endpoints and migration plan.
- Define the first release features and supported browser/device matrix.

**Exit criteria**

- Signed-off role/capability matrix and session policy.
- Reviewed API contracts and server work backlog; each planned screen maps to a real endpoint.
- Migration/backfill approach for existing org ledgers and any existing data.
- No tenant/business authorization based solely on client state.

### Phase 1 — Monorepo web foundation

**Work**

- Add `web/` as an independent Next.js + TypeScript application in this repository.
- Establish feature-oriented folders, route conventions, shared UI primitives, theme tokens derived from Flutter, and API/BFF boundaries.
- Add web lint, typecheck, unit/component test, and production build commands.
- Add a separate web Dockerfile and extend local Compose to run web, API, and PostgreSQL as separate services.
- Add CI paths and build/test jobs for both Java and web; keep each independently runnable.
- Add environments for local, preview, staging, and production without secrets in browser bundles.

**Exit criteria**

- One documented root command starts the local stack.
- Java and web services can be built and tested independently.
- Web image starts with production server mode and health checks; it does not depend on the Java process spawning Node.
- The Flutter repository remains untouched by this monorepo change.

### Phase 2 — BFF and passkey/session flow

**Work**

- Implement BFF routes for passkey options/verification, session inspection, activity, refresh, logout, and allow-listed API forwarding.
- Convert browser WebAuthn request/response payloads correctly; preserve server challenge IDs and exact origin binding.
- Implement opaque-cookie issuance, shared durable session storage, encryption, rotation locking, expiry, CSRF, and safe cookie clearing.
- Add expiry warning, idle sign-out, absolute expiry, and passkey re-login UX.
- Add server-side role-neutral session lookup; don’t infer business authorization from the session cookie.

**Exit criteria**

- Tokens never appear in browser storage, HTML, client logs, or telemetry.
- Active authenticated work survives access-token refresh until idle expiry or the absolute limit.
- Idle expiry and the 24-hour hard stop are enforced server-side.
- Logout, refresh reuse, revoked user/session, multiple tabs, and concurrent refresh scenarios are covered by automated tests.

### Phase 3 — App shell and access-aware navigation

**Work**

- Build sign-in/invitation routes, protected application shell, organization selector, multi-business selector, user menu, and role-aware navigation.
- Load business assignments and capabilities from the server.
- Keep selected business scope in URL/query state where useful for shareable navigation, but revalidate it with the server on every request.
- Create standard unauthorized, forbidden, expired-session, offline, and API-error states.

**Exit criteria**

- Unknown or unassigned business IDs never reveal data.
- Org admin, business admin, logger, and viewer see the correct navigation and scope.
- Direct URL entry and page refresh preserve safe navigation without trusting stale permission state.

### Phase 4 — Read-only financial workspace

**Status: implemented** (see [web-phase4-workspace.md](web-phase4-workspace.md)).

**Work**

- [x] Implement overview dashboard and totals.
- [x] Implement business and ledger lists/details, balances, paginated history, entry detail, activity, and search.
- [x] Use server values for balances and reports; no client-side aggregation over incomplete pages.
- [x] Use integer paise in API contracts and deterministic decimal formatting for INR; never use binary floating point for accounting amounts.
- [x] Use organization timezone and inclusive entry-date semantics from the API.
- [x] Provide clear filter, pagination, empty-state, and no-access experiences.

**Exit criteria**

- [x] Dashboard/report totals match server endpoints.
- [x] Business selection filters only the selected assigned businesses.
- [x] Pagination/filter transitions are stable, and data does not leak across tenants or business scopes.
- [x] Viewer routes and views are read-only.

### Phase 5 — Entry creation, transfers, and reversal

**Status: implemented** (see [web-phase5-writes.md](web-phase5-writes.md); gaps noted there).

**Work**

- [x] Implement guided event posting with business → ledger → valid event → amount/date/reference/description.
- [x] Convert exact user-entered rupee values to integer paise using decimal parsing, and reject excess precision or invalid/overflow values.
- [x] Preview the event in plain language, submit only the event type and approved fields, and let Spring generate balanced journal lines.
- [x] Implement paired transfer with clear source/destination labeling and server idempotency key.
- [x] Implement reversal with reason only for roles permitted by server policy; make the original/reversal relationship clear.
- [x] Refresh ledger and dashboard data after success; handle 409/idempotency conflicts without duplicate writes.

**Exit criteria**

- [x] No UI path can submit arbitrary posting lines for server-generated event operations.
- [x] Double submit, timeout retry, and network retry do not duplicate postings (same idempotency key; pending guard).
- [x] Server rejects unauthorized and cross-business operations regardless of UI visibility.
- [x] Confirmation text explains the financial effect before irreversible posting/reversal.

### Phase 6 — Business and organization administration

**Status: implemented** (see [web-phase6-admin.md](web-phase6-admin.md)).

**Work**

- [x] Implement business list/create/update/archive flows.
- [x] Implement user assignment across multiple businesses and scoped role changes.
- [x] Implement ledger setup, mappings, and bank-account selection where supported.
- [x] Implement org invitations and onboarding administration; show delivery status without exposing secrets.
- [x] Keep org-wide settings/actions distinct from business-scoped controls.
- [x] Provide confirmation, audit context, and safe empty states for access changes.
- [x] Organization Users workspace provisions a password account with selected-ledger scope. See [web-phase6-admin.md](web-phase6-admin.md).

**Exit criteria**

- [x] Admin cannot assign access outside their permitted scope.
- [x] Revoked assignments stop granting access immediately on the API, including report/export access.
- [x] User access summaries match the server and are refreshed after changes.
- [x] Audit-sensitive operations carry actor, target, timestamp, and reason where required.

### Phase 7 — Reports and exports

**Work**

- [x] Implement report filters for permitted business(es), ledger, dates, and event types. See [web-phase7-reports.md](web-phase7-reports.md).
- [x] Implement asynchronous export create/status/download with progress, retryable failure, expiry, and protected download behavior.
- [x] Poll with backoff and stop polling on terminal states.
- [x] Protect downloads and avoid buffering large files in browser memory where possible.
- [x] Keep PDF unavailable until a product layout and acceptance criteria are approved.

**Exit criteria**

- [x] Status and download authorization are checked server-side against current grants/business assignments. The BFF does not bypass Spring 403 responses.
- [ ] Revoking a business or ledger assignment denies access to completed scoped export artifacts. Server tests cover business-assignment revocation for a business-scoped overview and ledger-grant revocation for entry search. An authenticated browser session was not available, so this was not re-exercised in Compose.
- [ ] CSV output opens safely in spreadsheet software and reflects the selected report scope. Server tests assert a selected-business overview and entry-search CSV contain only that business’s rows. A signed-in Compose download for an organization with no businesses or ledgers returned `ledger_id,display_name,balance_paise` and a `TOTAL` of 0. Spreadsheet software was not used.
- [x] Large result sets remain bounded in the browser. Entry search pages at most 100 rows. CSV generation stays on the server.

### Phase 8 — Quality, security, accessibility, and production readiness

**Work**

- Unit/component tests for money formatting, forms, filters, permissions presentation, and session UI.
- Contract tests against the reviewed OpenAPI and integration tests against the server.
- Browser end-to-end tests for passkey login, invitation acceptance, business selection, each role, entry posting, transfer, reversal, report, export, inactivity, and absolute expiry.
- Keyboard and screen-reader testing, responsive checks, supported-browser testing, and real-device passkey checks.
- Security review of BFF proxy allow-list, CSRF/origin checks, cookies, CSP, XSS defenses, cache headers, secrets, file downloads, and logs.
- Add frontend/API error monitoring and latency metrics with user/financial payloads redacted.
- Validate dependency and container scanning, pinned runtime images, and repeatable CI builds.

**Exit criteria**

- Automated suites pass in CI against ephemeral/test services.
- Manual passkey/device matrix and accessibility review have no release-blocking findings.
- Sensitive responses are not cached publicly and session/token data is absent from client storage/logs.
- Staging can be deployed, monitored, rolled back, and smoke-tested.

### Phase 9 — Pilot and production launch

**Work**

- Deploy separate web/BFF and Spring API containers behind managed ingress/reverse proxy and TLS.
- Configure production secrets, exact WebAuthn domain/origin, allowed API origins, session-store encryption keys, CSRF protections, database/object-storage access, backups, alerts, and deployment rollback.
- Run staging load tests for web/BFF and API, including report/search/export workloads and session refresh under concurrent traffic.
- Pilot with one or more organizations; reconcile key balances/reports to server output and collect usability feedback.
- Roll out gradually and document support, incident response, and access review.

**Exit criteria**

- Production deployment is repeatable and observable; web and API can scale independently.
- Session expiry, role revocation, and tenant/business isolation are verified in staging.
- Pilot accounting/report reconciliations and business workflows are signed off.
- Support, rollback, security incident, and restore runbooks are available.

## 8. Test strategy

Use layered tests throughout, not only at final release:

- **Unit:** role-to-capability display, input parsing/paise conversion, date handling, session timer behavior.
- **Component:** accessible forms, selectors, tables, dialogs, empty/error/loading states.
- **Contract:** request/response shapes, stable errors, pagination, idempotency headers, export lifecycle.
- **Integration:** BFF against test API, token refresh and revocation, CSRF behavior, business scope enforcement.
- **End-to-end:** passkey ceremony, invitation onboarding, all roles, multiple business allocations, financial operations, reports/exports, idle and absolute session expiry.
- **Security:** manipulated organization/business/ledger IDs, direct URL access, unauthorized BFF route use, CSRF, session fixation/rotation, stale role state, cache leakage.
- **Operational:** container startup, health checks, environment validation, rolling deployment, and independent service scaling.

## 9. Deployment and scaling guardrails

- Run Next.js BFF and Spring API as distinct services/containers; scale them independently.
- Use a reverse proxy/managed ingress for TLS, request limits, trusted forwarding headers, and routing.
- Keep BFF session state in a shared durable store; no local in-process session authority.
- Keep financial data in Spring/PostgreSQL; Next.js must not connect directly to the financial schema.
- Do not cache authenticated reports, balances, ledger histories, or exports in a shared CDN cache.
- Bound query ranges and page sizes; use existing asynchronous export jobs instead of loading whole reports in the UI.
- Add caching or additional infrastructure only after measured need; preserve server authorization when caching is introduced.
- Keep mobile and web as separate clients of the same API. Avoid web-specific business rules inside the journal domain.

## 10. Known dependencies and decisions

- Business CRUD, business-to-ledger linkage, business role assignment, and business-scoped report/export enforcement need server implementation before their corresponding UI phases.
- Current server roles (ORG_ADMIN and MEMBER with ledger VIEWER/MANAGER grants) do not yet equal the requested business-admin/logger/viewer model.
- Current passkey APIs return token responses and refresh accepts a JSON token; browser-safe BFF session handling must be designed and implemented.
- Production WebAuthn RP ID and origin require a selected web domain and HTTPS deployment.
- Current OpenAPI documents do not fully cover every controller/request/response and must be reconciled before typed client generation.
- No attachment workflow is included unless “adding support” explicitly means uploading supporting documents.
- PDF remains deferred pending a report layout and acceptance criteria.
- Staging S3 export validation and production p95 evidence remain server Phase 5/6 handoff items; this plan does not mark them complete.

## 11. Definition of done for the web product

The web UI is ready for production only when:

1. All four roles have server-enforced, tested business scope.
2. Passkey login and invitations work on the production WebAuthn origin.
3. Idle expiry and the absolute 24-hour limit are enforced server-side; active sessions refresh safely.
4. The browser receives no refresh credential and stores no bearer token persistently.
5. Core read and write workflows reconcile with Spring reports and ledger history.
6. Reports and exports honor current access at creation, status, and download.
7. The application passes CI, contract, end-to-end, security, accessibility, and supported-browser checks.
8. Staging operation, monitoring, recovery, rollback, and pilot sign-off are complete.

