# Operations notes (Phase 1)

## Health and readiness

| Path | Purpose |
|------|---------|
| `GET /api/v1/health` | Lightweight liveness JSON (`{"status":"UP"}`) for clients |
| `GET /actuator/health/liveness` | Kubernetes-style liveness probe |
| `GET /actuator/health/readiness` | Readiness (includes DB when configured) |

Actuator exposes **no detailed health components** to unauthenticated callers (`show-details: never`).
Sensitive actuator endpoints (env, beans, heap dump, `metrics`, `info`, etc.) are disabled or not web-exposed.
Only `health` is included in `management.endpoints.web.exposure.include`.

## Required environment variables (runtime)

| Variable | Description |
|----------|-------------|
| `DATABASE_URL` | JDBC URL for PostgreSQL |
| `DATABASE_USERNAME` | Database user |
| `DATABASE_PASSWORD` | Database password |
| `SERVER_PORT` | HTTP port (default `8080`) |
| `SPRING_PROFILES_ACTIVE` | e.g. `local` for developer defaults |

## Logging

Structured ISO-8601 timestamps on stdout. Do **not** log authorization headers, cookies,
passwords, SQL bind parameters, or financial amounts until redaction policies exist in later phases.

## Metrics

JVM/HTTP metrics are **not** exposed on the public application port in Phase 1. Enable scraping later via an
internal network path or after authentication/access-control is in place.

## Local Compose networking

Docker Compose binds published ports to **`127.0.0.1`** (API and PostgreSQL). This limits exposure to the developer
machine; it is not a substitute for production network policy.

## Phase 2 local identity setup

1. Copy `.env.example` → `.env`; set `SPRING_PROFILES_ACTIVE=local`.
2. Place a dev JWT PEM at **`file:.local/jwt-dev-combined.pem`** (gitignored; not packaged in the JAR).
3. Set `WEBAUTHN_ALLOWED_ORIGINS` to exact browser origins, including the **web UI** (e.g. `http://127.0.0.1:3000,http://localhost:3000` plus any API origins you still use directly) and matching `WEBAUTHN_RP_ID` (`localhost` is typical for local web sign-in).
4. For **web BFF** sessions in Compose: set `WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64` in root `.env` and ensure `WEB_ALLOWED_ORIGINS` matches the browser origin you use (same hosts as step 3 for `:3000`). Do **not** set `WEB_BFF_DB_PASSWORD` for local Compose — the API provisions role `web_bff_session` with fixed `local_web_bff_only` (Flyway V12; **V13 runs once** when the database first reaches that version) and the web container URL uses the same literal. Local Compose does not use production password rotation. **Production:** set a strong `WEB_BFF_DB_PASSWORD` (16+ chars `[A-Za-z0-9._-]` only — see `WebBffRolePasswordPolicy`) and keep it **stable** after V13 unless you follow the coordinated rotation runbook in [web-phase2-session.md](web-phase2-session.md) (changing the env var alone does not update the PostgreSQL role). Compose sets `WEB_BFF_LOCAL_LOOPBACK=true` so the production Next standalone image may use non-`Secure` cookies only when every `WEB_ALLOWED_ORIGINS` value is HTTP loopback **and** `WEB_SESSION_COOKIE_SECURE=false`. Encryption keys are still required (32 decoded bytes). Do not use that flag in real production deploys.
5. Optional bootstrap user: enable `LOCAL_ONLY_BOOTSTRAP_*`, set a high-entropy `LOCAL_ONLY_BOOTSTRAP_ENROLLMENT_TOKEN`, then use `/api/v1/auth/passkey/local-bootstrap/register/*` once for that user’s first passkey.
6. Optional platform admin, local profile only: set `PLATFORM_BOOTSTRAP_ENABLED=true` and `PLATFORM_BOOTSTRAP_PASSWORD=admin123`. Startup creates the reserved `loctell` organization, a password hash, and a platform-admin grant. It does not add customer membership. The first password login must change that password. Leave the flag false in shared environments. Any non-local profile rejects the flag and a configured platform username or password at startup.

Auth IP rate limits are **per JVM process**. Password-login lockout is shared through `app.password_login_throttle` (5 failures / 15 minutes, then a 15-minute lock) and still sits behind that process-local IP limit. There is no email password-reset worker.

## Local Compose prerequisites

1. Copy `.env.example` → `.env` (optional if you rely on Compose defaults; recommended for clarity).
2. Place `jwt-dev-combined.pem` at **`.local/jwt-dev-combined.pem`** (mounted read-only into the API container at `/app/.local`).

Integration test notes: [testing.md](testing.md).

## Invitations

- Default TTL: `INVITATION_DEFAULT_TTL_HOURS` (default 168).
- Set `INVITATION_DELIVERY_ENCRYPTION_KEY` (openssl rand -base64 32), optional `INVITATION_DELIVERY_ACTIVE_KEY_ID`, optional retired keys (`INVITATION_DELIVERY_ENCRYPTION_KEY_V1`, …), and `INVITATION_ACCEPT_BASE_URL` before creating invitations.
- **Rotation:** add the new active key, keep prior keys in the ring until both `app.invitation_delivery_ciphertext` and `app.invitation_idempotency_replay` have zero rows for that `key_id`, then remove the old key from configuration. The replay table holds the create-retry token after delivery ciphertext is deleted.
- Outbox: `PENDING`/`FAILED` → worker claims `PROCESSING` → `SENT` only after provider confirms delivery. Stale `PROCESSING` rows revert to `FAILED` after lease expiry.
- Without a configured provider, messages stay `FAILED` with `email delivery unavailable` — not `SENT`.
- Retry: re-run the outbox worker (post-commit listener is wake-up only).
- Local: `GET /api/v1/dev/notification-outbox` is redacted; `RecordingEmailDeliveryGateway` records delivery metadata in tests only.

## Report exports (Phase 5)

- **Storage type:** `REPORT_EXPORT_STORAGE_TYPE` = `local` (default) or `s3`. Compose forwards this and the `REPORT_EXPORT_S3_*` variables. Production S3 configuration is unchanged.
- **Local/dev on the host:** `REPORT_EXPORT_STORAGE_PATH` (default `./data/report-exports`, relative to the process working directory). Artifacts under `{base}/{organizationId}/{jobId}_{claimToken}.csv`.
- **Local Compose:** the API process is UID/GID **10001** and `/app` is root-owned, so a relative `./data/report-exports` is not writable. Compose sets `REPORT_EXPORT_STORAGE_PATH=/var/lib/business-ledger/report-exports` and does not apply a relative path from `.env`. The named volume `business_ledger_report_exports` is mounted there. A new volume is root-owned and hides the image directory, so `docker/api-entrypoint.sh` creates the path and `chown`s it to 10001:10001 before starting Java as that user. Recreating the API container keeps completed exports. Leave the volume in place (`docker compose down` without `-v`). `scripts/check-report-export-writable.sh` writes a probe file there as UID/GID 10001 and removes it.
- **S3-compatible:** set `REPORT_EXPORT_S3_BUCKET`, `REPORT_EXPORT_S3_REGION`, and optionally `REPORT_EXPORT_S3_ENDPOINT` (MinIO/LocalStack). Use `REPORT_EXPORT_S3_ACCESS_KEY_ID` / `REPORT_EXPORT_S3_SECRET_ACCESS_KEY` from environment or IAM role (omit static keys on AWS when using instance/task role). Object keys: `{organizationId}/{jobId}_{claimToken}.csv` (private bucket; no public ACLs). Never log secret values. The local volume stays mounted and is unused while `storage-type` is `s3`.
- **Authority:** DB job rows remain the source for authorization, expiry, and artifact key references regardless of storage backend. `ReportExportMaintenance` deletes expired artifacts via the configured adapter.
- **Worker:** scheduled maintenance (`REPORT_EXPORT_MAINTENANCE_MS`, default 60s) recovers stale `PROCESSING` leases (`REPORT_EXPORT_LEASE_SECONDS`), marks expired `COMPLETED` jobs as `EXPIRED`, deletes artifacts, and drains one pending job per tick. Post-commit listener also wakes the worker after job create when `auto-dispatch-after-commit` is true.
- **Artifacts:** each claim assigns `processing_claim_token`; workers write `{jobId}_{claimToken}.csv.part`, publish to `{jobId}_{claimToken}.csv` only on success, and delete only that attempt’s paths on failure, stale completion, or retry. Completion updates require matching `processing_claimed_at` and `processing_claim_token` (stale workers cannot publish or delete another attempt’s artifact).
- **ENTRY_SEARCH access:** the worker resolves ledger scope once per attempt, uses that fixed list for every keyset page (no per-page visibility refresh), re-validates member ledger grants before each page (fail-closed on mid-flight revocation), and atomically persists `report_export_job_ledger_scope` with `COMPLETED` under the active claim token. Status and download re-check read access to every scoped ledger (org admin bypass).
- **Idempotency:** `Idempotency-Key` is scoped per organization. Identical requester + report type + format + canonical parameters return the existing job; mismatches return HTTP 409.
- **Retention:** `REPORT_EXPORT_TTL_HOURS` (default 72). After expiry, status becomes `EXPIRED` and local files are removed when maintenance runs.
- **Limits:** `REPORT_EXPORT_MAX_ROWS` (default 100000) per CSV; page size for live search capped at 100.
- **Logs:** do not log export parameters containing user text or CSV body content.