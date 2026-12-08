-- Password credentials and the reserved Loctell control-plane organization marker.
-- Applied migrations are not edited. system_reserved organizations grant no tenant membership access.

ALTER TABLE app.app_user
    ADD COLUMN login_username TEXT;

CREATE UNIQUE INDEX app_user_login_username_lower_idx
    ON app.app_user (lower(login_username))
    WHERE login_username IS NOT NULL;

CREATE TABLE app.user_password (
    user_id       UUID PRIMARY KEY REFERENCES app.app_user (id),
    password_hash TEXT        NOT NULL,
    must_change   BOOLEAN     NOT NULL DEFAULT FALSE,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

ALTER TABLE app.organization
    ADD COLUMN system_reserved BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE app.password_login_throttle (
    subject_hash      BYTEA PRIMARY KEY,
    failure_count     INTEGER     NOT NULL,
    window_started_at TIMESTAMPTZ NOT NULL,
    locked_until      TIMESTAMPTZ
);
