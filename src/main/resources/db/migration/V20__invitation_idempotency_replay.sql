-- Encrypted invitation-create replay secret. Separate from delivery ciphertext, which is deleted after send.
-- AES-256-GCM via the invitation delivery key ring. key_id supports the same rotation rule:
-- keep a retired key until both invitation_delivery_ciphertext and invitation_idempotency_replay
-- have zero rows for that id.
CREATE TABLE app.invitation_idempotency_replay (
    invitation_id    UUID        PRIMARY KEY REFERENCES app.organization_invitation (id) ON DELETE CASCADE,
    organization_id  UUID        NOT NULL REFERENCES app.organization (id),
    idempotency_key  TEXT        NOT NULL,
    key_id           TEXT        NOT NULL,
    ciphertext       BYTEA       NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX invitation_idempotency_replay_key_id_idx
    ON app.invitation_idempotency_replay (key_id);
