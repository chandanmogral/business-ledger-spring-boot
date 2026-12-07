-- Durable idempotency for organization administration creates (business, ledger, invitation).
CREATE TABLE app.admin_write_idempotency (
    idempotency_key   TEXT        PRIMARY KEY,
    organization_id   UUID        NOT NULL REFERENCES app.organization (id),
    operation         TEXT        NOT NULL CONSTRAINT admin_write_idempotency_operation_chk
        CHECK (operation IN ('CREATE_BUSINESS', 'CREATE_LEDGER', 'CREATE_INVITATION')),
    request_digest    BYTEA       NOT NULL,
    result_id         UUID        NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX admin_write_idempotency_org_idx
    ON app.admin_write_idempotency (organization_id);
