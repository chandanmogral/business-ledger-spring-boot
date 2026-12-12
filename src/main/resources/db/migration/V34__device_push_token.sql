-- Push notifications (ADR-0005, phase 3): the devices a person's notifications are pushed to through Firebase Cloud
-- Messaging. One row per FCM registration token. A token belongs to one person at a time: when someone else signs in
-- on the same phone and registers it, the row moves to them. Forward-only.

CREATE TABLE app.device_push_token (
    id             UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id        UUID        NOT NULL REFERENCES app.app_user (id),
    token          TEXT        NOT NULL,
    platform       TEXT        NOT NULL CONSTRAINT device_push_token_platform_chk
                   CHECK (platform IN ('ANDROID', 'IOS', 'WEB')),
    app_version    TEXT,
    device_label   TEXT,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_seen_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- Set on sign-out, on removal, or when FCM reports the token is no longer valid. Revoked tokens are never pushed to.
    revoked_at     TIMESTAMPTZ,
    revoked_reason TEXT,
    CONSTRAINT device_push_token_token_unique UNIQUE (token)
);

CREATE INDEX device_push_token_user_idx ON app.device_push_token (user_id) WHERE revoked_at IS NULL;

-- Which device already got which notification, so a retried push never reaches the same phone twice. Rows go with
-- their notification when the retention job purges it.
CREATE TABLE app.notification_push_delivery (
    notification_id UUID        NOT NULL REFERENCES app.notification (id) ON DELETE CASCADE,
    device_id       UUID        NOT NULL REFERENCES app.device_push_token (id) ON DELETE CASCADE,
    outcome         TEXT        NOT NULL CONSTRAINT notification_push_delivery_outcome_chk
                    CHECK (outcome IN ('DELIVERED', 'INVALID_TOKEN', 'REJECTED')),
    attempted_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (notification_id, device_id)
);
