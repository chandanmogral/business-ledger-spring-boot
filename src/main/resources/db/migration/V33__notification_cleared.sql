-- Notifications (ADR-0005): a person can clear a notification from the bell. Cleared notifications stay until the
-- retention purge and are listed on the "older and cleared" page. Clearing also marks the notification read.

ALTER TABLE app.notification ADD COLUMN cleared_at TIMESTAMPTZ;

-- The bell lists only notifications that are not cleared.
CREATE INDEX notification_active_idx
    ON app.notification (recipient_user_id, organization_id, created_at DESC)
    WHERE cleared_at IS NULL;
