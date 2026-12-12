-- Notifications (ADR-0005): an in-app inbox, one row per recipient, written in the same transaction as the action
-- that caused it. Organization admins switch notifications on for the organization and per type. Forward-only.

-- Master switch, off by default: nothing is written until an organization admin turns it on.
ALTER TABLE app.organization_configuration
    ADD COLUMN notifications_enabled BOOLEAN NOT NULL DEFAULT FALSE;

-- One row per type an organization admin has changed; a missing row means the type's default (on).
CREATE TABLE app.organization_notification_setting (
    organization_id    UUID        NOT NULL REFERENCES app.organization (id),
    notification_type  TEXT        NOT NULL,
    enabled            BOOLEAN     NOT NULL,
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_by_user_id UUID        REFERENCES app.app_user (id),
    PRIMARY KEY (organization_id, notification_type)
);

CREATE TABLE app.notification (
    id                UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id   UUID        NOT NULL REFERENCES app.organization (id),
    recipient_user_id UUID        NOT NULL REFERENCES app.app_user (id),
    notification_type TEXT        NOT NULL,
    title             TEXT        NOT NULL,
    body              TEXT,
    link              TEXT,
    business_id       UUID        REFERENCES app.business (id),
    subject_id        UUID,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    read_at           TIMESTAMPTZ
);

-- Latest first for one person in one organization (the bell and the app list).
CREATE INDEX notification_recipient_idx
    ON app.notification (recipient_user_id, organization_id, created_at DESC);

CREATE INDEX notification_unread_idx
    ON app.notification (recipient_user_id, organization_id)
    WHERE read_at IS NULL;

-- Retention purge.
CREATE INDEX notification_created_idx ON app.notification (created_at);
