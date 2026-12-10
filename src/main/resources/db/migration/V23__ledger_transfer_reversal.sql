-- Phase 3B: atomic transfer reversal.
-- A transfer reversal posts one reversal entry on each side of the original transfer in a single
-- transaction and records the pair here. Posted history is never edited except for the existing
-- reversed_by_entry_id link on each original entry. Forward-only and additive.

ALTER TABLE app.ledger_transfer
    ADD CONSTRAINT ledger_transfer_org_composite UNIQUE (organization_id, id);

CREATE TABLE app.ledger_transfer_reversal (
    id                          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id             UUID        NOT NULL REFERENCES app.organization (id),
    transfer_id                 UUID        NOT NULL,
    outbound_reversal_entry_id  UUID        NOT NULL,
    inbound_reversal_entry_id   UUID        NOT NULL,
    reason                      TEXT        NOT NULL
        CONSTRAINT ledger_transfer_reversal_reason_chk CHECK (length(btrim(reason)) > 0),
    reversed_by_user_id         UUID        NOT NULL REFERENCES app.app_user (id),
    created_at                  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ledger_transfer_reversal_org_composite UNIQUE (organization_id, id),
    CONSTRAINT ledger_transfer_reversal_one_per_transfer UNIQUE (organization_id, transfer_id),
    CONSTRAINT ledger_transfer_reversal_outbound_uidx UNIQUE (organization_id, outbound_reversal_entry_id),
    CONSTRAINT ledger_transfer_reversal_inbound_uidx UNIQUE (organization_id, inbound_reversal_entry_id),
    CONSTRAINT ledger_transfer_reversal_transfer_fk
        FOREIGN KEY (organization_id, transfer_id)
        REFERENCES app.ledger_transfer (organization_id, id),
    CONSTRAINT ledger_transfer_reversal_out_fk
        FOREIGN KEY (organization_id, outbound_reversal_entry_id)
        REFERENCES app.journal_entry (organization_id, id),
    CONSTRAINT ledger_transfer_reversal_in_fk
        FOREIGN KEY (organization_id, inbound_reversal_entry_id)
        REFERENCES app.journal_entry (organization_id, id),
    CONSTRAINT ledger_transfer_reversal_distinct_entries_chk
        CHECK (outbound_reversal_entry_id <> inbound_reversal_entry_id)
);

ALTER TABLE app.journal_write_idempotency DROP CONSTRAINT journal_write_idempotency_operation_chk;

ALTER TABLE app.journal_write_idempotency
    ADD CONSTRAINT journal_write_idempotency_operation_chk
        CHECK (operation IN ('CREATE_DRAFT', 'REVERSE', 'POST_EVENT', 'TRANSFER', 'REVERSE_TRANSFER'));
