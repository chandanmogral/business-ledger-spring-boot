-- Phase 2: identity, tenant model, grants, sessions (app schema).

-- Organizations (tenants). No special default org.
CREATE TABLE app.organization (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name            TEXT        NOT NULL,
    slug            TEXT        NOT NULL,
    status          TEXT        NOT NULL CONSTRAINT organization_status_chk
                    CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT organization_slug_unique UNIQUE (slug)
);

CREATE INDEX organization_status_idx ON app.organization (status);

CREATE TABLE app.app_user (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    login_email     TEXT        NOT NULL,
    display_name    TEXT        NOT NULL,
    status          TEXT        NOT NULL CONSTRAINT app_user_status_chk
                    CHECK (status IN ('ACTIVE', 'SUSPENDED', 'LOCKED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT app_user_login_email_unique UNIQUE (login_email)
);

CREATE INDEX app_user_login_email_lower_idx ON app.app_user (lower(login_email));

CREATE TABLE app.organization_membership (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID        NOT NULL REFERENCES app.organization (id),
    user_id         UUID        NOT NULL REFERENCES app.app_user (id),
    org_role        TEXT        NOT NULL CONSTRAINT org_membership_role_chk
                    CHECK (org_role IN ('ORG_ADMIN', 'MEMBER')),
    status          TEXT        NOT NULL CONSTRAINT org_membership_status_chk
                    CHECK (status IN ('ACTIVE', 'SUSPENDED', 'REVOKED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT organization_membership_unique UNIQUE (organization_id, user_id)
);

CREATE INDEX organization_membership_user_idx ON app.organization_membership (user_id);
CREATE INDEX organization_membership_org_role_idx ON app.organization_membership (organization_id, org_role);

-- Platform authority separate from org membership.
CREATE TABLE app.platform_admin_grant (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID        NOT NULL UNIQUE REFERENCES app.app_user (id),
    enabled             BOOLEAN     NOT NULL DEFAULT TRUE,
    granted_by_user_id  UUID        REFERENCES app.app_user (id),
    granted_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at          TIMESTAMPTZ
);

-- Minimal ledger identity row for grant enforcement; extended in later phases.
CREATE TABLE app.ledger (
    id              UUID        NOT NULL DEFAULT gen_random_uuid(),
    organization_id UUID        NOT NULL REFERENCES app.organization (id),
    status          TEXT        NOT NULL CONSTRAINT ledger_status_chk
                    CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (id),
    CONSTRAINT ledger_org_composite_unique UNIQUE (organization_id, id)
);

CREATE TABLE app.ledger_access_grant (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     UUID        NOT NULL,
    user_id             UUID        NOT NULL,
    ledger_id           UUID        NOT NULL,
    access_level        TEXT        NOT NULL CONSTRAINT ledger_access_level_chk
                        CHECK (access_level IN ('VIEWER', 'MANAGER')),
    granted_by_user_id  UUID        REFERENCES app.app_user (id),
    granted_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at          TIMESTAMPTZ,
    CONSTRAINT ledger_access_grant_unique UNIQUE (organization_id, user_id, ledger_id),
    CONSTRAINT ledger_access_grant_membership_fk
        FOREIGN KEY (organization_id, user_id)
        REFERENCES app.organization_membership (organization_id, user_id),
    CONSTRAINT ledger_access_grant_ledger_fk
        FOREIGN KEY (organization_id, ledger_id)
        REFERENCES app.ledger (organization_id, id)
);

CREATE INDEX ledger_access_grant_lookup_idx
    ON app.ledger_access_grant (organization_id, user_id, ledger_id)
    WHERE revoked_at IS NULL;

CREATE TABLE app.passkey_credential (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID        NOT NULL REFERENCES app.app_user (id),
    credential_id       BYTEA       NOT NULL,
    public_key_cose     BYTEA       NOT NULL,
    signature_count     BIGINT      NOT NULL DEFAULT 0,
    label               TEXT        NOT NULL,
    transports          TEXT,
    aaguid              BYTEA,
    attestation_fmt     TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_used_at        TIMESTAMPTZ,
    revoked_at          TIMESTAMPTZ,
    CONSTRAINT passkey_credential_id_unique UNIQUE (credential_id)
);

CREATE INDEX passkey_credential_user_active_idx
    ON app.passkey_credential (user_id)
    WHERE revoked_at IS NULL;

CREATE TABLE app.webauthn_challenge (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    challenge       BYTEA       NOT NULL,
    ceremony_type   TEXT        NOT NULL CONSTRAINT webauthn_challenge_type_chk
                    CHECK (ceremony_type IN ('AUTHENTICATION', 'REGISTRATION')),
    user_id         UUID        REFERENCES app.app_user (id),
    rp_id           TEXT        NOT NULL,
    origin          TEXT        NOT NULL,
    issued_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at      TIMESTAMPTZ NOT NULL,
    consumed_at     TIMESTAMPTZ,
    CONSTRAINT webauthn_challenge_unique UNIQUE (challenge)
);

CREATE INDEX webauthn_challenge_active_idx
    ON app.webauthn_challenge (expires_at)
    WHERE consumed_at IS NULL;

CREATE TABLE app.refresh_session (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID        NOT NULL REFERENCES app.app_user (id),
    token_hash          BYTEA       NOT NULL,
    token_family_id     UUID        NOT NULL,
    issued_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at          TIMESTAMPTZ NOT NULL,
    rotated_at          TIMESTAMPTZ,
    revoked_at          TIMESTAMPTZ,
    replaced_by_id      UUID        REFERENCES app.refresh_session (id),
    last_seen_at        TIMESTAMPTZ,
    CONSTRAINT refresh_session_token_hash_unique UNIQUE (token_hash)
);

CREATE INDEX refresh_session_user_active_idx
    ON app.refresh_session (user_id)
    WHERE revoked_at IS NULL;

CREATE INDEX refresh_session_family_idx ON app.refresh_session (token_family_id);

CREATE TABLE app.audit_event (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    occurred_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    actor_user_id       UUID        REFERENCES app.app_user (id),
    organization_id     UUID        REFERENCES app.organization (id),
    action              TEXT        NOT NULL,
    target_type         TEXT        NOT NULL,
    target_id           TEXT        NOT NULL,
    correlation_id      TEXT,
    client_ip_hash      TEXT,
    metadata_json       JSONB       NOT NULL DEFAULT '{}'::JSONB
);

CREATE INDEX audit_event_occurred_idx ON app.audit_event (occurred_at DESC);
CREATE INDEX audit_event_org_idx ON app.audit_event (organization_id) WHERE organization_id IS NOT NULL;