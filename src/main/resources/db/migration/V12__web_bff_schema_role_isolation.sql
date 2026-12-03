-- Isolate Next.js BFF session storage: dedicated schema + least-privilege runtime role.
-- Flyway runs as the application DB owner; web_bff_session is runtime-only.

CREATE SCHEMA IF NOT EXISTS web_bff;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'web_bff_session') THEN
        CREATE ROLE web_bff_session LOGIN PASSWORD '${web_bff_role_password}';
    ELSE
        ALTER ROLE web_bff_session WITH LOGIN PASSWORD '${web_bff_role_password}';
    END IF;
END
$$;

CREATE TABLE IF NOT EXISTS web_bff.session (
    id                        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    token_hash                BYTEA NOT NULL UNIQUE,
    user_id                   UUID NOT NULL,
    backend_refresh_family_id UUID NOT NULL,
    credential_ciphertext     BYTEA NOT NULL,
    credential_key_id         VARCHAR(32) NOT NULL,
    csrf_token_hash           BYTEA NOT NULL,
    created_at                TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    absolute_expires_at       TIMESTAMPTZ NOT NULL,
    idle_expires_at           TIMESTAMPTZ NOT NULL,
    last_activity_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at                TIMESTAMPTZ,
    refresh_locked_until      TIMESTAMPTZ
);

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM information_schema.tables
        WHERE table_schema = 'app'
          AND table_name = 'web_bff_session'
    ) THEN
        INSERT INTO web_bff.session (
            id,
            token_hash,
            user_id,
            backend_refresh_family_id,
            credential_ciphertext,
            credential_key_id,
            csrf_token_hash,
            created_at,
            absolute_expires_at,
            idle_expires_at,
            last_activity_at,
            revoked_at,
            refresh_locked_until
        )
        SELECT
            id,
            token_hash,
            user_id,
            backend_refresh_family_id,
            credential_ciphertext,
            credential_key_id,
            csrf_token_hash,
            created_at,
            absolute_expires_at,
            idle_expires_at,
            last_activity_at,
            revoked_at,
            refresh_locked_until
        FROM app.web_bff_session
        ON CONFLICT (id) DO NOTHING;

        DROP TABLE app.web_bff_session;
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS web_bff_session_active_token_idx
    ON web_bff.session (token_hash)
    WHERE revoked_at IS NULL;

CREATE INDEX IF NOT EXISTS web_bff_session_cleanup_idx
    ON web_bff.session (idle_expires_at)
    WHERE revoked_at IS NULL;

REVOKE ALL ON SCHEMA app FROM web_bff_session;
REVOKE ALL ON ALL TABLES IN SCHEMA app FROM web_bff_session;
REVOKE ALL ON ALL SEQUENCES IN SCHEMA app FROM web_bff_session;

GRANT USAGE ON SCHEMA web_bff TO web_bff_session;
GRANT SELECT, INSERT, UPDATE ON web_bff.session TO web_bff_session;

DO $$
BEGIN
    EXECUTE format('GRANT CONNECT ON DATABASE %I TO web_bff_session', current_database());
END
$$;

ALTER DEFAULT PRIVILEGES IN SCHEMA web_bff
    REVOKE ALL ON TABLES FROM web_bff_session;
ALTER DEFAULT PRIVILEGES IN SCHEMA web_bff
    GRANT SELECT, INSERT, UPDATE ON TABLES TO web_bff_session;