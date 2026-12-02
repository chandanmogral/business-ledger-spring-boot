-- Durable journal write idempotency (operation + request digest per org/key).
CREATE TABLE app.journal_write_idempotency (
    organization_id   UUID        NOT NULL REFERENCES app.organization (id),
    idempotency_key   TEXT        NOT NULL,
    operation         TEXT        NOT NULL CONSTRAINT journal_write_idempotency_operation_chk
        CHECK (operation IN ('CREATE_DRAFT', 'REVERSE')),
    request_digest    BYTEA       NOT NULL,
    journal_entry_id  UUID        NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (organization_id, idempotency_key),
    CONSTRAINT journal_write_idempotency_entry_fk
        FOREIGN KEY (organization_id, journal_entry_id)
        REFERENCES app.journal_entry (organization_id, id)
);

ALTER TABLE app.journal_entry
    ADD COLUMN ledger_id UUID,
    ADD COLUMN reversal_reason TEXT;

ALTER TABLE app.journal_entry
    ADD CONSTRAINT journal_entry_ledger_fk
        FOREIGN KEY (organization_id, ledger_id)
        REFERENCES app.ledger (organization_id, id);

DROP INDEX IF EXISTS app.journal_entry_org_idempotency_uidx;

CREATE INDEX journal_entry_org_ledger_date_idx
    ON app.journal_entry (organization_id, ledger_id, entry_date DESC)
    WHERE ledger_id IS NOT NULL;

ALTER TABLE app.journal_entry_line
    ADD COLUMN debit_paise  BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN credit_paise BIGINT NOT NULL DEFAULT 0;

ALTER TABLE app.journal_entry_line
    ADD CONSTRAINT journal_entry_line_debit_paise_nonneg_chk CHECK (debit_paise >= 0),
    ADD CONSTRAINT journal_entry_line_credit_paise_nonneg_chk CHECK (credit_paise >= 0);

UPDATE app.journal_entry_line
SET debit_paise = ROUND(debit_amount * 100)::BIGINT,
    credit_paise = ROUND(credit_amount * 100)::BIGINT;