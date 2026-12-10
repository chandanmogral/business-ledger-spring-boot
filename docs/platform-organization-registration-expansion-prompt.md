# Implementation prompt: expand platform organization registration

Implement the organization registration and platform organization controls described below in the existing Business Ledger application. Work across the Next.js web app, Spring Boot API, database migrations, and OpenAPI documentation as needed. Preserve current unrelated work in the repository.

## Existing behavior to understand first

- Platform organization management is under `/platform` in `web/src/app/(app)/platform/`.
- The BFF route is `web/src/app/api/bff/platform/organizations/route.ts` and the Spring endpoint is `POST /api/v1/platform/organizations`.
- The current backend creates an organization and a first-admin invitation atomically. The invitation acceptance flow is already established.
- Organization status currently supports `ACTIVE` and `SUSPENDED`. The platform page can suspend and reactivate organizations through the same update endpoint.
- Password credentials use the existing password hasher, credential repository, login policy, and `mustChange` behavior. Follow those existing conventions; do not store plaintext passwords.
- Inspect migrations, repository state, existing tests, API contracts, and current UI tokens before changing anything. Avoid overwriting unrelated working-tree changes.

## Product goal

Upgrade the platform organization registration form so a platform admin can enter organization address and billing metadata, set up the first organization administrator directly, and optionally permanently block the organization. Make the platform organization list clearly show each organization’s status and billing summary.

Keep the existing suspend/reactivate action and behavior. Suspension is reversible. Permanent block is a separate, irreversible restriction and must never be silently undone by editing organization details or changing suspension status.

## Registration form

Organize the form into visually distinct, clearly labeled sections with a simple professional layout:

1. **Organization**: name and slug.
2. **Address**: address line 1, address line 2, city, state/province, postal code, and country.
3. **Billing**: bill date, billing email, paid-through date, billing amount, pending amount, currency, and manager name.
4. **First administrator**: first name, last name, phone, email, username, password, and confirm password.
5. **Access status**: optional permanent-block checkbox with plain-language explanation that it cannot be reversed.

Use appropriate date, email, phone, numeric/currency, password, and text controls. Validate required values, formats, date relationships, nonnegative amounts, and matching passwords before submission. Confirm password is client-side only and must never reach the API, logs, database, or analytics. Do not expose the password again after successful submission. Use the project’s established password policy and apply the existing forced-password-change behavior for a newly provisioned admin if that is the established convention.

Treat address and billing fields as organization metadata, not ledger data. Keep them out of financial reports and ordinary tenant responses unless an existing authorized settings contract specifically requires them.

## First administrator provisioning

The requested flow supplies a username and password, so the platform create operation must provision the first admin account and organization membership rather than requiring the platform admin to copy an invitation link as the only setup path. Reuse existing identity/password/member services wherever possible. Create the organization, first-admin user/credential, and `ORG_ADMIN` membership atomically; a failure must roll back the complete registration. Preserve password hashing, uniqueness rules, authorization boundaries, and forced password change policy. Never return the submitted password or its hash.

Before replacing the current invitation-only creation path, inspect invitation and onboarding behavior and implement a coherent migration of the API contract. Do not leave an invitation or delivery-secret side effect that is inconsistent with the direct password setup flow. If the project requires retaining invitations for compatibility, keep that as a separate explicit flow rather than silently mixing both mechanisms.

## Suspension and permanent block

- Preserve current `ACTIVE`/`SUSPENDED` behavior and the existing suspend/reactivate control.
- Add a separate `PERMANENTLY_BLOCKED` state or an equivalent durable one-way flag. Choose the model that best fits current status and authorization patterns, and update schema constraints and all relevant authorization checks.
- A permanently blocked organization must be denied tenant access consistently, including authentication, refresh, membership access, invitations, and protected API operations. Do not allow a state update, edit form, or API request to return it to active or suspended.
- Permanent block must be available during registration as requested and as a distinct action for an existing organization, with a clear irreversible confirmation step. Require explicit confirmation in the UI and enforce irreversibility on the server, not only in the browser.
- Record an audit event for permanent block with actor, organization, timestamp, and reason if the existing audit model supports it. Do not add a reversible “unblock” control or endpoint.
- Keep ordinary suspension/reactivation auditable if current conventions already record it.

## Data model and API

- Add a forward-only Flyway migration for address, billing, manager, first-admin contact metadata as appropriate, and permanent-block persistence. Use the project’s naming, constraints, timestamps, and migration style.
- Determine whether billing amounts use the application’s existing currency convention. If none exists, persist explicit currency and use fixed-precision decimal types; do not use floating point. Clarify whether billing/pending values are independently entered or derived. Unless an existing rule establishes otherwise, keep both requested values as explicit fields and do not silently calculate one from the other.
- Keep username/email uniqueness consistent with current identity rules. Normalize email and username in the same way as existing account provisioning.
- Update request/response DTOs, validation, BFF allowlists, frontend types, OpenAPI contracts, and relevant documentation together.
- Return only the minimum created-organization/admin metadata the UI needs. Never return password data, hashes, session tokens, or invitation secrets accidentally.
- Keep all create and block operations restricted to platform admins and maintain CSRF protections on BFF writes.

## Page design and accessibility

- Make the page simple, attractive, visually distinctive, professional, and easy to scan. Use the existing design tokens and components.
- Use section headings, concise helper text, aligned field spacing, sensible grouping, responsive layout, and clear primary/secondary actions. Avoid presenting every field as one long undifferentiated column; an accessible two-column layout on wide screens is fine, collapsing to one column on narrow screens.
- Clearly distinguish reversible suspension from irreversible permanent block using text and visual treatment, not color alone.
- Use accessible labels, keyboard-operable controls, visible focus states, field-level validation, an error summary or clear inline feedback, and an in-progress/disabled submit state to prevent duplicate creation.
- After creation, show a concise success state and refresh the organization list. Do not clear fields or imply success when the server rejects the request.
- In the organization list, make status and useful billing metadata readable without overwhelming the page. Keep suspend/reactivate separate from permanent block.

## Failure handling and security

- Map validation, duplicate organization slug, duplicate username/email, password-policy, authorization, and conflict failures to appropriate API responses and actionable UI messages. Do not turn every upstream error into an indistinguishable “Bad Gateway”.
- Do not log submitted passwords or confirmation values. Ensure API and server logs contain no secret-bearing request body.
- Preserve transaction boundaries and idempotency behavior if applicable. Prevent accidental duplicate organizations/admins from double-clicks or retries.
- Do not weaken tenant isolation, platform-admin authorization, or blocked-organization protections.

## Completion criteria

- A platform admin can create an organization with the requested address, billing, manager, and first-admin details.
- Password confirmation stays in the browser; the stored password is hashed, and the first-admin account follows established first-login password policy.
- Organization plus first-admin identity, credential, and membership are atomic.
- The existing suspend/reactivate action still works.
- Permanent block can be set at creation or later, immediately prevents tenant access, is auditable, and cannot be reversed through UI or API.
- The page is responsive, accessible, visually polished, and provides understandable success and failure feedback.
- Migrations, OpenAPI, docs, and tests cover the new contract and irreversible state.

## Verification

Run the relevant backend integration tests and frontend tests/typecheck/lint for the changed areas. Add targeted coverage for atomic first-admin provisioning, password secrecy/hash behavior, validation, duplicate identities, current suspend/reactivate behavior, permanent-block irreversibility, and blocked access across authentication and tenant endpoints. Report the files changed, migration implications, and commands/results.
