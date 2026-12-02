-- Ledger-scoped journal: metadata, role account mappings, transfers, event fields.

ALTER TABLE app.ledger
    ADD COLUMN display_name   TEXT,
    ADD COLUMN business_label TEXT,
    ADD COLUMN direction      TEXT CONSTRAINT ledger_direction_chk
        CHECK (direction IS NULL OR direction IN ('RECEIVABLE', 'PAYABLE'));

UPDATE app.ledger SET display_name = 'Ledger ' || left(id::text, 8) WHERE display_name IS NULL;

ALTER TABLE app.ledger ALTER COLUMN display_name SET NOT NULL;

CREATE TABLE app.org_bank_account (
    organization_id UUID PRIMARY KEY REFERENCES app.organization (id),
    account_id      UUID NOT NULL,
    CONSTRAINT org_bank_account_fk
        FOREIGN KEY (organization_id, account_id)
        REFERENCES app.gl_account (organization_id, id)
);

CREATE TABLE app.ledger_account_role (
    organization_id UUID NOT NULL REFERENCES app.organization (id),
    ledger_id       UUID NOT NULL,
    role            TEXT NOT NULL CONSTRAINT ledger_account_role_chk
        CHECK (role IN (
            'PRIMARY', 'SALES', 'RETURNS', 'EXPENSE', 'OPENING_BALANCE', 'CLEARING'
        )),
    account_id      UUID NOT NULL,
    PRIMARY KEY (organization_id, ledger_id, role),
    CONSTRAINT ledger_account_role_ledger_fk
        FOREIGN KEY (organization_id, ledger_id)
        REFERENCES app.ledger (organization_id, id),
    CONSTRAINT ledger_account_role_account_fk
        FOREIGN KEY (organization_id, account_id)
        REFERENCES app.gl_account (organization_id, id)
);

CREATE TABLE app.ledger_transfer (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     UUID NOT NULL REFERENCES app.organization (id),
    source_ledger_id    UUID NOT NULL,
    destination_ledger_id UUID NOT NULL,
    amount_paise        BIGINT NOT NULL CHECK (amount_paise > 0),
    outbound_entry_id   UUID NOT NULL,
    inbound_entry_id    UUID NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ledger_transfer_source_fk
        FOREIGN KEY (organization_id, source_ledger_id)
        REFERENCES app.ledger (organization_id, id),
    CONSTRAINT ledger_transfer_dest_fk
        FOREIGN KEY (organization_id, destination_ledger_id)
        REFERENCES app.ledger (organization_id, id),
    CONSTRAINT ledger_transfer_out_fk
        FOREIGN KEY (organization_id, outbound_entry_id)
        REFERENCES app.journal_entry (organization_id, id),
    CONSTRAINT ledger_transfer_in_fk
        FOREIGN KEY (organization_id, inbound_entry_id)
        REFERENCES app.journal_entry (organization_id, id),
    CONSTRAINT ledger_transfer_distinct_ledgers_chk CHECK (source_ledger_id <> destination_ledger_id)
);

CREATE UNIQUE INDEX ledger_transfer_outbound_uidx ON app.ledger_transfer (organization_id, outbound_entry_id);
CREATE UNIQUE INDEX ledger_transfer_inbound_uidx ON app.ledger_transfer (organization_id, inbound_entry_id);

ALTER TABLE app.journal_entry
    ADD COLUMN entry_event   TEXT,
    ADD COLUMN transfer_id   UUID REFERENCES app.ledger_transfer (id),
    ADD COLUMN amount_paise  BIGINT CHECK (amount_paise IS NULL OR amount_paise > 0);

ALTER TABLE app.journal_write_idempotency DROP CONSTRAINT journal_write_idempotency_operation_chk;

ALTER TABLE app.journal_write_idempotency
    ADD CONSTRAINT journal_write_idempotency_operation_chk
        CHECK (operation IN ('CREATE_DRAFT', 'REVERSE', 'POST_EVENT', 'TRANSFER'));

CREATE INDEX journal_entry_ledger_posted_idx
    ON app.journal_entry (organization_id, ledger_id, status, entry_date DESC, id DESC)
    WHERE ledger_id IS NOT NULL AND status = 'POSTED';