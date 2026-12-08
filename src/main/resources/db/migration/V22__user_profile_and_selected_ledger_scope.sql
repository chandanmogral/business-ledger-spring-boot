-- Provisioned users keep a profile and a password hash (app.user_password).
-- Existing business assignments stay ledger_scope ALL (every ledger in that business).
-- SELECTED assignments are limited to business_assignment_ledger rows. An empty selection is not ALL.

CREATE TABLE app.user_profile (
    user_id           UUID PRIMARY KEY REFERENCES app.app_user (id),
    first_name        TEXT        NOT NULL,
    last_name         TEXT        NOT NULL,
    phone_primary     TEXT        NOT NULL,
    phone_secondary   TEXT,
    address_line1     TEXT        NOT NULL,
    address_line2     TEXT,
    city              TEXT        NOT NULL,
    state_region      TEXT        NOT NULL,
    postal_code       TEXT        NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

ALTER TABLE app.business_user_assignment
    ADD COLUMN ledger_scope TEXT NOT NULL DEFAULT 'ALL'
        CONSTRAINT business_assignment_ledger_scope_chk
        CHECK (ledger_scope IN ('ALL', 'SELECTED'));

CREATE TABLE app.business_assignment_ledger (
    organization_id UUID NOT NULL,
    business_id     UUID NOT NULL,
    user_id         UUID NOT NULL,
    ledger_id       UUID NOT NULL,
    PRIMARY KEY (organization_id, business_id, user_id, ledger_id),
    CONSTRAINT business_assignment_ledger_assignment_fk
        FOREIGN KEY (organization_id, business_id, user_id)
        REFERENCES app.business_user_assignment (organization_id, business_id, user_id),
    CONSTRAINT business_assignment_ledger_ledger_fk
        FOREIGN KEY (organization_id, ledger_id)
        REFERENCES app.ledger (organization_id, id)
);

CREATE INDEX business_assignment_ledger_user_idx
    ON app.business_assignment_ledger (organization_id, user_id);

ALTER TABLE app.admin_write_idempotency
    DROP CONSTRAINT admin_write_idempotency_operation_chk;

ALTER TABLE app.admin_write_idempotency
    ADD CONSTRAINT admin_write_idempotency_operation_chk
        CHECK (operation IN ('CREATE_BUSINESS', 'CREATE_LEDGER', 'CREATE_INVITATION', 'PROVISION_USER'));
