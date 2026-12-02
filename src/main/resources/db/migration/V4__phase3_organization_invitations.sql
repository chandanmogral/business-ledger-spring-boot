-- Phase 3: organization invitations and notification outbox.

CREATE TABLE app.organization_invitation (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id      UUID        NOT NULL REFERENCES app.organization (id),
    invitee_email        TEXT        NOT NULL,
    invitee_display_name TEXT        NOT NULL,
    proposed_org_role    TEXT        NOT NULL CONSTRAINT org_invitation_role_chk
                         CHECK (proposed_org_role IN ('ORG_ADMIN', 'MEMBER')),
    inviter_user_id      UUID        NOT NULL REFERENCES app.app_user (id),
    token_hash           BYTEA       NOT NULL,
    status               TEXT        NOT NULL CONSTRAINT org_invitation_status_chk
                         CHECK (status IN ('PENDING', 'ACCEPTED', 'REVOKED')),
    expires_at           TIMESTAMPTZ NOT NULL,
    accepted_at          TIMESTAMPTZ,
    accepted_user_id     UUID        REFERENCES app.app_user (id),
    revoked_at           TIMESTAMPTZ,
    revoked_by_user_id   UUID        REFERENCES app.app_user (id),
    created_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT organization_invitation_token_hash_unique UNIQUE (token_hash)
);

CREATE UNIQUE INDEX organization_invitation_pending_org_email_idx
    ON app.organization_invitation (organization_id, lower(invitee_email))
    WHERE status = 'PENDING';

CREATE INDEX organization_invitation_org_status_idx
    ON app.organization_invitation (organization_id, status);

ALTER TABLE app.webauthn_challenge DROP CONSTRAINT webauthn_challenge_type_chk;

ALTER TABLE app.webauthn_challenge
    ADD CONSTRAINT webauthn_challenge_type_chk
        CHECK (ceremony_type IN ('AUTHENTICATION', 'REGISTRATION', 'INVITATION_REGISTRATION'));

ALTER TABLE app.webauthn_challenge
    ADD COLUMN invitation_id UUID REFERENCES app.organization_invitation (id);

CREATE INDEX webauthn_challenge_invitation_idx
    ON app.webauthn_challenge (invitation_id)
    WHERE invitation_id IS NOT NULL;

CREATE TABLE app.notification_outbox (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    message_type     TEXT        NOT NULL,
    payload          JSONB       NOT NULL,
    status           TEXT        NOT NULL CONSTRAINT notification_outbox_status_chk
                     CHECK (status IN ('PENDING', 'PROCESSING', 'SENT', 'FAILED')),
    attempt_count    INT         NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_error       TEXT,
    idempotency_key  TEXT        NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    processed_at     TIMESTAMPTZ,
    CONSTRAINT notification_outbox_idempotency_unique UNIQUE (idempotency_key)
);

CREATE INDEX notification_outbox_pending_idx
    ON app.notification_outbox (status, next_attempt_at)
    WHERE status IN ('PENDING', 'FAILED');