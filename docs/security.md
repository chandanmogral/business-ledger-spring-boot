# Security model (Phase 2)

See [ADR-0001](decisions/ADR-0001-identity-and-passkeys.md) for identity technology choices.

## Default deny

| Public | Protected |
|--------|-----------|
| `GET /api/v1/health` | All other `/api/v1/**` routes |
| `GET /actuator/health/**` (health only) | Passkey registration & credential management (Bearer access token) |
| `POST /api/v1/auth/passkey/authenticate/**` | `GET /api/v1/me`, refresh, logout |
| `POST /api/v1/auth/password/login` | `POST /api/v1/auth/password/change` and `/api/v1/platform/**` |
| `POST /api/v1/auth/token/refresh` | Future org/ledger APIs |

Actuator exposes **health only** — not `metrics`, `env`, or `info`.

## Roles and grants

- **Platform admin** — separate `platform_admin_grant` row; does **not** imply ledger data access.
- **Organization admin** — `ORG_ADMIN` membership; full access to all ledgers in that organization.
- **Member** — requires per-ledger `VIEWER` or `MANAGER` grant rows.
- No default organization; multi-org users see only **active** memberships in `/api/v1/me`.

Tenant consistency is enforced in PostgreSQL via composite foreign keys on `(organization_id, user_id)` and `(organization_id, ledger_id)`.

## Test profile

Integration tests run with the Spring `test` profile and `application-test.yml` (Testcontainers PostgreSQL,
classpath test JWT key, non-production WebAuthn RP ID). Test infrastructure is described in [testing.md](testing.md).
`ProductionSecurityValidator` is **not** loaded for `test` or `local`; production-like profiles still fail startup on
localhost RP IDs, wildcard origins, `.local` JWT paths, and local bootstrap settings.

## Transaction boundaries (Phase 2 fix)

- Refresh **reuse** revokes the token family in a separate committed transaction (`REQUIRES_NEW`) before the API returns a generic authentication failure.
- Refresh **rotation** locks the session row (`SELECT … FOR UPDATE`) inside one transaction, commits (releasing the lock), then runs family/user revocations in `REQUIRES_NEW` when reuse or inactive-user paths apply. Compare-and-set marks the old token rotated in the success path.
- WebAuthn **challenge consumption** commits in `REQUIRES_NEW` before cryptographic verification, so failed assertions cannot replay the challenge.

## Sign-in options (anti-enumeration)

Authentication options are **usernameless**: no `allowCredentials`, no account lookup for option shaping. The user is resolved only after a verified assertion against a stored credential. New passkeys require **discoverable** credentials (`residentKey: required`).

Password sign-in is a second option. It takes a username or email, an organization slug, and a password. Success still requires an active user and an active membership in that organization. The slug `loctell` is the platform realm and requires an active `platform_admin_grant` instead of a customer membership. Failures, including a locked subject, use the same authentication-failed response. Password hashes are BCrypt cost 12. The plaintext password is not stored or written to logs.

A password subject is locked after 5 failures in 15 minutes for 15 minutes. That counter is in PostgreSQL (`app.password_login_throttle`) and is shared by API instances. The existing auth IP limit remains process-local and is not a cluster-wide control.

There is no email password reset. A change requires the current password, or a passkey assertion for the same user when the credential is not marked for a mandatory change. The local platform bootstrap password must be changed before other use. If both the current password and any passkey are unavailable, recovery is not implemented.

An organization admin can provision a member with a BCrypt hash and `must_change`. The web reminder can be skipped for the current BFF session only. Skip does not clear `must_change`. The next sign-in shows the reminder again. A password change clears it. Provisioned business access is `SELECTED` ledger scope and does not grant transfer or reversal. Existing `ALL` assignments keep their previous business-wide access. Contract: [openapi-organization-users.yaml](openapi-organization-users.yaml).

## Platform control plane

`requirePlatformAdmin()` protects `/api/v1/platform/**` only. A platform grant does not create organization membership and does not authorize businesses, ledgers, reports, exports, or financial writes. Customer organization listing returns platform metadata only: identity, status, address and a billing summary (never ledgers, members or invitations). Address and billing fields are platform metadata and are not exposed through tenant APIs or reports.

Registration (`POST /api/v1/platform/organizations`) provisions the first administrator directly — user, profile, BCrypt password credential marked must-change, and `ORG_ADMIN` membership — in the same transaction as the organization; any failure rolls back all of it. No invitation or invitation secret is created. The submitted password is never logged, stored in plaintext or returned, and the browser-only password confirmation is rejected by the BFF allowlist if it is ever sent.

Organization status is `ACTIVE`, `SUSPENDED` (reversible through `PATCH`) or `PERMANENTLY_BLOCKED` (one-way, through `POST …/permanent-block` with the slug repeated as confirmation; never at registration). Every tenant access check requires `ACTIVE`, so a block immediately denies password sign-in, membership-scoped APIs, invitation creation and acceptance. Blocking also revokes pending invitations and the refresh sessions of the organization's members (a member of several organizations must sign in again for the others). The service refuses any change to a blocked organization, there is no unblock endpoint, and the V25 trigger `organization_permanent_block_guard` rejects any database UPDATE that would change the blocked status or its recorded time, actor or reason. The block is audited as `PLATFORM_ORGANIZATION_PERMANENTLY_BLOCKED` with the actor, organization, time and reason. The reserved `loctell` organization row, when present, is `system_reserved` and is excluded from membership and access-context results. After registration, the organization name, slug and the primary administrator's username are fixed; `PUT /api/v1/platform/organizations/{id}` edits only address, billing and the administrator's name, phone and email (V26 `primary_admin_user_id` records who that administrator is), audited as `PLATFORM_ORGANIZATION_DETAILS_UPDATED` and `PLATFORM_PRIMARY_ADMIN_CONTACT_UPDATED`. Usernames are unique per sign-in scope, not globally (V27): within one organization (its non-revoked members) or within the platform realm (active platform admins). Password sign-in always names the scope by slug and resolves the username only inside it, so the same username in two organizations never collides; database triggers reject a duplicate inside one scope (`organization_username_unique`). Login email stays globally unique. Contract: [openapi-password-platform.yaml](openapi-password-platform.yaml).

## Origins

Ceremonies bind to the request **`Origin`** header when it matches the configured exact allowlist (no “first origin” selection). Unlisted origins are rejected before a challenge is issued.

## Organization invitations (Phase 3)

- Org **admins** create invitations via `/api/v1/organizations/{organizationId}/invitations`.
- Only a **SHA-256 hash** of the invitation token is stored; the raw token is returned once to the inviter.
- Onboarding uses ceremony `INVITATION_REGISTRATION`, bound to `invitation_id`, Origin, and RP ID.
- Acceptance is atomic: user (create if needed), passkey, membership, invitation `ACCEPTED`, then session issuance.
- Delivery token: SHA-256 hash in `organization_invitation`; AES-GCM ciphertext in `invitation_delivery_ciphertext` for async email only (deleted after send/accept/revoke). Multi-key ring: encrypt with active id; decrypt by row `key_id` only (no fallback).
- Outbox marks `SENT` only when `EmailDeliveryGateway` returns `DELIVERED`.

## Local bootstrap enrollment (local profile only)

1. Enable `LOCAL_ONLY_BOOTSTRAP_*` to create a disposable user/org (no passkey).
2. Set `LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN` to a high-entropy secret (hash stored only).
3. Call `POST /api/v1/auth/passkey/local-bootstrap/register/options` and `.../verify` with header `X-Local-Only-Bootstrap-Token` and `Origin` for the **bootstrap user’s first passkey only**.
4. After consumption, further registration requires an authenticated session.

JWT signing for local dev uses **`file:.local/jwt-dev-combined.pem`** (gitignored), not a key inside the application JAR.

## Rate limits

Auth rate limits are **in-memory per process** only; they do not protect horizontally scaled deployments until a shared limiter is introduced.

## Tokens

- **Access** — short-lived signed JWT (`sub`, `iss`, `aud`, `iat`, `exp`, `jti` only).
- **Refresh** — opaque token, stored as SHA-256 hash only; rotates on use; reuse revokes the family.
- Suspended users cannot refresh; suspending a user revokes sessions when enforced at auth time.
- **Refresh family absolute cap (web-aligned):** `family_absolute_expires_at` enforces a **24-hour** ceiling from first issuance; rotation cannot extend it (Flyway V11).
- **Web BFF:** browsers receive only an opaque session cookie. Access and refresh credentials are encrypted server-side in `web_bff.session` (AES-GCM), accessed only by DB role `web_bff_session` (no `app` schema access). Token responses include `refreshTokenFamilyId` for BFF correlation without reading refresh rows. BFF routes validate exact `Origin`, CSRF on state-changing calls, and never return backend tokens in JSON. Idle (**30 minutes** throttled activity) and absolute (**24 hours** from passkey sign-in) limits are enforced on the BFF; Spring remains authoritative on API authorization. Flyway **V13** sets the role password **once** per database; afterward the deployment secret, PostgreSQL role password, and `WEB_BFF_DATABASE_URL` must stay aligned — see the production rotation runbook in [web-phase2-session.md](web-phase2-session.md). Local Compose uses a fixed local role password and does not follow that runbook.

## WebAuthn configuration

| Variable | Purpose |
|----------|---------|
| `WEBAUTHN_RP_ID` | Relying party ID |
| `WEBAUTHN_ALLOWED_ORIGINS` | Exact origins (comma-separated, no `*`) |
| `JWT_SIGNING_KEY_LOCATION` | RSA PEM (private + public blocks) |
| `JWT_ISSUER`, `JWT_AUDIENCE`, `JWT_SIGNING_KEY_ID` | Access token validation |

Production profiles **fail startup** if passkey/JWT settings are missing, wildcarded, or use local-only keys.

## Local bootstrap

`LOCAL_ONLY_BOOTSTRAP_ENABLED=true` (local profile only) can create a disposable user + organization **without** a passkey. No production seeding.

## Recovery

Backup passkeys, Phase 3 org provisioning, or audited platform support — no password/email fallback in Phase 2.

## Native app passkeys (Phase 3A)

Browser origins are unchanged: `WEBAUTHN_ALLOWED_ORIGINS` is an exact allowlist. Native apps are configured separately, and every setting is empty by default, so no app origin is accepted until it is configured.

| Variable | Purpose |
|----------|---------|
| `WEBAUTHN_ANDROID_PACKAGE_NAME` | Android application id (for example `com.example.app`); required when a fingerprint is set |
| `WEBAUTHN_ANDROID_CERT_SHA256` | Comma-separated SHA-256 fingerprints of the app **signing** certificates (hex, colons optional; from `keytool -list -v` or `gradlew signingReport`). Use the Play App Signing key for Play builds, and the upload/debug key only in the environments that run those builds. |
| `WEBAUTHN_IOS_APP_IDS` | Comma-separated `TEAMID.bundle.id` values. Leave empty until the real domain exists. |

**Android.** Credential Manager sends the client data origin `android:apk-key-hash:<base64url(SHA-256 of signing cert)>`. The server derives that exact string from each configured fingerprint and accepts only an exact match. There are no wildcards or prefix matches. A malformed fingerprint or package name stops startup. The app sends its origin in the `X-Passkey-App-Origin` header on the options calls (`/auth/passkey/authenticate/options`, registration options, invitation onboarding). The origin is stored with the challenge, and the assertion's client data origin must equal it. A browser challenge therefore cannot be completed with an app assertion, and the reverse is also rejected. The RP ID stays `WEBAUTHN_RP_ID`, which must be a domain the app is associated with through Digital Asset Links. Publish this at `https://<WEBAUTHN_RP_ID>/.well-known/assetlinks.json`:

```json
[{
  "relation": ["delegate_permission/common.handle_all_urls", "delegate_permission/common.get_login_creds"],
  "target": {
    "namespace": "android_app",
    "package_name": "<WEBAUTHN_ANDROID_PACKAGE_NAME>",
    "sha256_cert_fingerprints": ["<AA:BB:...>"]
  }
}]
```

The fingerprints must match `WEBAUTHN_ANDROID_CERT_SHA256`. The app also needs an `asset_statements` resource that points at the domain. Without a real, published domain, Android passkeys cannot work. `localhost` and the test RP ID are not valid for this.

**iOS (fail-closed).** iOS passkeys report the web origin `https://<WEBAUTHN_RP_ID>`; there is no separate app origin. When `WEBAUTHN_IOS_APP_IDS` is set, startup fails unless `WEBAUTHN_RP_ID` is a real domain (not `localhost`) and `https://<WEBAUTHN_RP_ID>` is in `WEBAUTHN_ALLOWED_ORIGINS`. No domain is assumed. Publish `https://<WEBAUTHN_RP_ID>/.well-known/apple-app-site-association` with `Content-Type: application/json` and no redirects:

```json
{ "webcredentials": { "apps": ["<TEAMID>.<bundle id>"] } }
```

The app needs the Associated Domains entitlement `webcredentials:<WEBAUTHN_RP_ID>`.

The Flutter passkey button stays gated until a real domain is configured and these files are published (external prerequisite).

## Deferred

Organization provisioning API (Phase 3), ledger CRUD, accounting, reports, hosted deployment hardening.
## Settings

Every signed-in user (tenant or platform) manages only their own account on the Settings page: name, phones and postal address through `GET`/`PUT /api/v1/me/profile` (audited as `ACCOUNT_PROFILE_UPDATED`); sign-in email and username are read-only there because they decide how the account signs in. Passkeys are listed, renamed and removed through `/api/v1/auth/passkeys`; removal needs a fresh assertion from the passkey being removed, and the last passkey cannot be removed. Password changes accept the current password or a fresh passkey assertion and revoke the account's other sessions. Reminder preferences are account-level only.

Organization configuration (`GET`/`PATCH /api/v1/organizations/{id}/settings/configuration`, V29 `organization_configuration`) is organization-admin only at the BFF and the API; members never receive it. It holds the organization timezone and `ledgerLoggerEntryApprovalRequired`. Each change is audited (`ORGANIZATION_TIMEZONE_UPDATED`, `ORGANIZATION_ENTRY_APPROVAL_UPDATED`). The approval flag is stored but not yet enforced by the posting path; the response reports `entryApprovalEnforced: false` until it is. The BFF forwards only allowlisted fields for every settings write and rejects anything else.
