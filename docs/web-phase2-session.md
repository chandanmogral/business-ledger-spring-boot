# Web Phase 2 — BFF passkey session

## Architecture

- Browser calls **same-origin** `/api/bff/*` routes only for authentication.
- BFF stores **opaque session cookie** (`bl_session` local / `__Host-bl_session` when `Secure`).
- Spring **access and refresh tokens** stay server-side in `web_bff.session` (AES-GCM) and are used only from the BFF process.
- Session store is **PostgreSQL** schema `web_bff`, table `session` (Flyway V12). The runtime DB role `web_bff_session` has **no access** to `app` (financial/identity) tables.

## Policy (enforced server-side)

| Limit | Value |
|-------|--------|
| Idle timeout | **30 minutes** — approved production default (see roadmap §4.1) |
| Absolute lifetime | **24 hours** from passkey sign-in — **never extended** by refresh or activity |
| Access token | Spring TTL (**900s** local default); BFF refreshes refresh token server-side before expiry |

Backend refresh families cap at **24 hours** (`family_absolute_expires_at` on `app.refresh_session`, Flyway V11). This applies to **all clients** that use refresh tokens (web BFF, future mobile, direct API refresh). Non-web clients share the same absolute family ceiling; only the BFF adds idle timeout and encrypted Postgres session rows.

### Meaningful activity

Counts toward **idle** extension only (not absolute):

- Throttled same-origin `POST /api/bff/session/activity` after **visible tab** pointer or keyboard input (60s throttle in BFF).
- Authenticated BFF routes that load session state (e.g. `GET /api/bff/session`).

Does **not** extend idle:

- `GET /api/health`, static assets, Next.js prefetch of static content.
- Activity pings when `document.visibilityState` is not `visible`.
- Server-side access-token refresh (extends stored credentials only within the absolute cap).

### At deadlines

| Event | BFF behavior |
|-------|----------------|
| Idle expiry | Revoke BFF row, clear cookie, generic unauthenticated response; backend refresh revoke attempted when credentials are still decryptable |
| Absolute expiry | Same as idle; `expiredReason: "absolute"` in session JSON when detected server-side |
| Ambiguous refresh failure | BFF session revoked; browser must not stay authenticated |
| Logout | CSRF + origin check; revoke BFF row, call Spring logout with server-held refresh token, clear cookie (fail-closed on browser session even if backend logout errors) |

## Database provisioning

| Component | Owner / runner | Purpose |
|-----------|----------------|---------|
| `web_bff` schema + `session` table | Flyway V12 (API DB user) | Durable BFF sessions |
| Role `web_bff_session` | V12 create/alter + **V13** one-time reconcile (placeholder `${web_bff_role_password}`) | Runtime web container only |
| API user (`business_ledger`) | Compose / deployment | Migrations + application data |

**Existing volumes:** V12 migrates rows from `app.web_bff_session` (V11) into `web_bff.session` and drops the old table.

### Flyway V13 (one-time per database)

Versioned migration **V13** is recorded in `flyway_schema_history` and runs **only once** per database — when that database first upgrades to V13. It sets `web_bff_session`’s login password to the Flyway placeholder value active **at that migration moment** (fixed local/test defaults or deployment `WEB_BFF_DB_PASSWORD` via the API environment post-processor).

**After V13 has been applied:**

- Changing `WEB_BFF_DB_PASSWORD` (or redeploying the API) does **not** re-run V13 and does **not** automatically change the PostgreSQL role password.
- The deployment secret and the role password in Postgres must stay **synchronized** with what the web BFF uses in `WEB_BFF_DATABASE_URL`. Updating the secret alone without updating the role (or the URL alone without updating the role) causes BFF database authentication failures.

### Local Compose

- With `SPRING_PROFILES_ACTIVE=local` only, Flyway provisions the role with fixed password `local_web_bff_only` (V12; V13 runs once on first upgrade to v13). `WEB_BFF_DB_PASSWORD` in `.env` is **ignored** for Flyway and must not be used to build the web URL.
- Compose `web` service uses hard-coded `WEB_BFF_DATABASE_URL=postgresql://web_bff_session:local_web_bff_only@db:5432/business_ledger` so the URL cannot drift from the provisioned role.
- **Existing Compose volumes** that reached V12 with a stale role password are corrected **once**, when Flyway first applies V13 on API startup — not on every later `docker compose up`.
- Local Compose does **not** use the production password rotation procedure below; the fixed local password is intentional.

**Tests:** profile `test` uses Flyway placeholder password `test_web_bff_only`.

**Password format (Flyway V12):** `WEB_BFF_DB_PASSWORD` must be 16–128 characters and use only `A–Z`, `a–z`, `0–9`, `.`, `_`, `-` so PostgreSQL role literals cannot be broken by substitution. At least one explicit Spring profile must always be active (for example `local`, `test`, or `production`). The implicit Spring Boot `default` profile alone is rejected. `local_web_bff_only` and `test_web_bff_only` defaults are allowed only when the **entire** active profile set is exactly `{local}` or `{test}`. Any other set (including `qa,local`, `metrics,local`, or no active profiles) fails in `SpringProfilePolicy` **before** Flyway runs (via `EnvironmentPostProcessor` registered in `META-INF/spring.factories`); other deployments require an explicit strong `WEB_BFF_DB_PASSWORD`. Exclusive `local`/`test` profiles always use their fixed defaults for the Flyway role password, ignoring stray `WEB_BFF_DB_PASSWORD` values in the environment.

**Session encryption key:** must be **canonical Base64** of exactly 32 bytes (round-trip validated), in every environment.

**Web session key:** `WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64` must decode to **exactly 32 bytes** in every environment (including Compose). `WEB_BFF_LOCAL_LOOPBACK=true` only relaxes the **Secure** cookie requirement when every `WEB_ALLOWED_ORIGINS` entry is HTTP loopback (`http://127.0.0.1` / `http://localhost` / `http://[::1]` with optional port).

## Production: `web_bff_session` password rotation

Phase 2 uses a **single** database role (`web_bff_session`). There is no automated dual-role or Flyway-driven re-sync after V13. Operators must rotate in a **coordinated** maintenance window so the PostgreSQL role password and the web service’s `WEB_BFF_DATABASE_URL` credential stay identical.

**Prerequisites**

- Current and new passwords stored only in a **secrets manager** (never in git, tickets, or chat).
- Database admin access as the migration owner (API DB user), not as `web_bff_session`.
- Ability to stop or drain **web BFF** traffic without taking down the Spring API (API does not use `web_bff_session` for routine traffic).

**Procedure (maintenance window)**

1. **Pause BFF traffic** — remove the web/BFF service from the load balancer, scale web replicas to zero, or equivalent so no new browser sessions hit the BFF while credentials change.
2. **Set PostgreSQL role password** — connect with the DB owner using a secure admin channel (bastion, private network). Use an interactive client prompt (for example PostgreSQL `\password web_bff_session`) or a short-lived SQL file applied from a secure workstation so the new password is **not** placed on shell command lines, process listings, or migration logs. Do not log connection strings or `ALTER ROLE` output.
3. **Update secrets** — write the **same** new password into the deployment secret store entry used for BFF database access (and any separate `WEB_BFF_DB_PASSWORD` entry kept for documentation or future migrations — note that changing it alone does not alter the live role after V13).
4. **Update web configuration** — refresh `WEB_BFF_DATABASE_URL` in the web deployment so its embedded credentials match the secret (typically via the platform’s secret reference, not a literal URL in compose files).
5. **Restart web only** — roll the BFF/web process so it picks up the new URL/secret. API restart is not required for role password rotation unless you are also changing Flyway-related deployment settings.
6. **Verify before restore** — from a web runtime context (internal health check, operator-run connectivity test using the mounted secret, or a controlled `SELECT 1` against `web_bff.session` with the app pool), confirm the BFF can authenticate. Confirm the role still **cannot** read `app` tables.
7. **Restore traffic** — return web/BFF to the load balancer or prior replica count.

**Rollback**

1. Pause BFF traffic again.
2. Restore the **previous** password on `web_bff_session` via the same secure method as step 2 (interactive `\password` or controlled SQL file — never a password on the command line).
3. Revert secrets and `WEB_BFF_DATABASE_URL` to the previous values.
4. Restart web, re-verify connectivity, restore traffic.

**What does not rotate the role**

- Changing only `WEB_BFF_DB_PASSWORD` on the API deployment.
- Redeploying the API or re-running Flyway migrations after V13 is already recorded (V13 will not execute again).

## Credential encryption key rotation

Sessions store `credential_key_id` per row. Decryption uses **only** `WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64` today (single active key).

**Safe rotation:** deploy new key id, accept that existing sessions cannot decrypt → users re-authenticate with passkey. Do not log keys. For zero-downtime dual-key decrypt, add a key ring in a later phase (not implemented in Phase 2).

## Invitation onboarding

Deferred to **Phase 3**. Tokens are not stored in the browser.

## Automated test coverage

- Java integration: refresh family absolute on issue/rotate, logout/revoke, concurrent BFF refresh lock, `web_bff_session` role isolation.
- Vitest: policy, crypto, CSRF/origin, cookie flags, session view expiry, safe JSON contract.

**Manual:** passkey ceremony in a real browser on local Compose (`http://127.0.0.1:3000`).