-- Cap refresh-token families at 24 hours from first issue (passkey authentication).
-- Rotation may not extend activity beyond family_absolute_expires_at.
ALTER TABLE app.refresh_session
    ADD COLUMN family_absolute_expires_at TIMESTAMPTZ;

UPDATE app.refresh_session
SET family_absolute_expires_at = issued_at + INTERVAL '24 hours'
WHERE family_absolute_expires_at IS NULL;

ALTER TABLE app.refresh_session
    ALTER COLUMN family_absolute_expires_at SET NOT NULL;

-- Durable Next.js BFF session store (encrypted Spring credentials; not financial data).
CREATE TABLE app.web_bff_session (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    token_hash             BYTEA NOT NULL UNIQUE,
    user_id                UUID NOT NULL REFERENCES app.app_user (id) ON DELETE CASCADE,
    backend_refresh_family_id UUID NOT NULL,
    credential_ciphertext  BYTEA NOT NULL,
    credential_key_id      VARCHAR(32) NOT NULL,
    csrf_token_hash        BYTEA NOT NULL,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    absolute_expires_at    TIMESTAMPTZ NOT NULL,
    idle_expires_at        TIMESTAMPTZ NOT NULL,
    last_activity_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at             TIMESTAMPTZ,
    refresh_locked_until   TIMESTAMPTZ
);

CREATE INDEX web_bff_session_active_token_idx
    ON app.web_bff_session (token_hash)
    WHERE revoked_at IS NULL;

CREATE INDEX web_bff_session_cleanup_idx
    ON app.web_bff_session (idle_expires_at)
    WHERE revoked_at IS NULL;