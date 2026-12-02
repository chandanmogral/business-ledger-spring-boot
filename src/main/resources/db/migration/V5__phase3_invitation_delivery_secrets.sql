-- Encrypted one-time invitation delivery secret (AES-GCM ciphertext only; key external).
CREATE TABLE app.invitation_delivery_ciphertext (
    invitation_id  UUID PRIMARY KEY REFERENCES app.organization_invitation (id) ON DELETE CASCADE,
    key_id         TEXT        NOT NULL,
    ciphertext     BYTEA       NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

ALTER TABLE app.notification_outbox
    ADD COLUMN processing_claimed_at TIMESTAMPTZ;

ALTER TABLE app.notification_outbox DROP CONSTRAINT notification_outbox_status_chk;

ALTER TABLE app.notification_outbox
    ADD CONSTRAINT notification_outbox_status_chk
        CHECK (status IN ('PENDING', 'PROCESSING', 'SENT', 'FAILED', 'CANCELLED'));