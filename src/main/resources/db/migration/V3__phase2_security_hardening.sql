-- Phase 2 hardening: local one-time passkey enrollment token (local profile only at runtime).

CREATE TABLE app.local_bootstrap_enrollment_token (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID        NOT NULL UNIQUE REFERENCES app.app_user (id),
    token_hash      BYTEA       NOT NULL UNIQUE,
    expires_at      TIMESTAMPTZ NOT NULL,
    consumed_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX local_bootstrap_enrollment_token_active_idx
    ON app.local_bootstrap_enrollment_token (user_id)
    WHERE consumed_at IS NULL;