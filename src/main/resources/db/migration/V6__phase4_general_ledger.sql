-- Phase 4: organization-scoped chart of accounts and double-entry journal.

CREATE TABLE app.gl_account (
    id               UUID        NOT NULL DEFAULT gen_random_uuid(),
    organization_id  UUID        NOT NULL REFERENCES app.organization (id),
    code             TEXT        NOT NULL,
    name             TEXT        NOT NULL,
    account_type     TEXT        NOT NULL CONSTRAINT gl_account_type_chk
        CHECK (account_type IN ('ASSET', 'LIABILITY', 'EQUITY', 'REVENUE', 'EXPENSE')),
    normal_balance   TEXT        NOT NULL CONSTRAINT gl_account_normal_balance_chk
        CHECK (normal_balance IN ('DEBIT', 'CREDIT')),
    parent_account_id UUID,
    status           TEXT        NOT NULL CONSTRAINT gl_account_status_chk
        CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (id),
    CONSTRAINT gl_account_org_code_unique UNIQUE (organization_id, code),
    CONSTRAINT gl_account_org_composite UNIQUE (organization_id, id),
    CONSTRAINT gl_account_parent_fk
        FOREIGN KEY (organization_id, parent_account_id)
        REFERENCES app.gl_account (organization_id, id)
);

CREATE INDEX gl_account_org_status_idx ON app.gl_account (organization_id, status);
CREATE INDEX gl_account_org_parent_idx ON app.gl_account (organization_id, parent_account_id);

CREATE TABLE app.journal_entry (
    id                   UUID        NOT NULL DEFAULT gen_random_uuid(),
    organization_id      UUID        NOT NULL REFERENCES app.organization (id),
    status               TEXT        NOT NULL CONSTRAINT journal_entry_status_chk
        CHECK (status IN ('DRAFT', 'POSTED')),
    entry_date           DATE        NOT NULL,
    description          TEXT        NOT NULL,
    reference            TEXT,
    idempotency_key      TEXT,
    created_by_user_id   UUID        NOT NULL REFERENCES app.app_user (id),
    posted_at            TIMESTAMPTZ,
    posted_by_user_id    UUID        REFERENCES app.app_user (id),
    reverses_entry_id    UUID,
    reversed_by_entry_id UUID,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (id),
    CONSTRAINT journal_entry_org_composite UNIQUE (organization_id, id),
    CONSTRAINT journal_entry_reverses_fk
        FOREIGN KEY (organization_id, reverses_entry_id)
        REFERENCES app.journal_entry (organization_id, id),
    CONSTRAINT journal_entry_reversed_by_fk
        FOREIGN KEY (organization_id, reversed_by_entry_id)
        REFERENCES app.journal_entry (organization_id, id),
    CONSTRAINT journal_entry_posted_metadata_chk
        CHECK (
            (status = 'DRAFT' AND posted_at IS NULL AND posted_by_user_id IS NULL)
            OR (status = 'POSTED' AND posted_at IS NOT NULL AND posted_by_user_id IS NOT NULL)
        )
);

CREATE UNIQUE INDEX journal_entry_org_idempotency_uidx
    ON app.journal_entry (organization_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE UNIQUE INDEX journal_entry_one_reversal_per_original_uidx
    ON app.journal_entry (organization_id, reverses_entry_id)
    WHERE reverses_entry_id IS NOT NULL;

CREATE UNIQUE INDEX journal_entry_one_reversed_by_uidx
    ON app.journal_entry (organization_id, reversed_by_entry_id)
    WHERE reversed_by_entry_id IS NOT NULL;

CREATE INDEX journal_entry_org_status_date_idx
    ON app.journal_entry (organization_id, status, entry_date DESC, id DESC);

CREATE TABLE app.journal_entry_line (
    id               UUID           NOT NULL DEFAULT gen_random_uuid(),
    organization_id  UUID           NOT NULL,
    journal_entry_id UUID           NOT NULL,
    line_number      INT            NOT NULL,
    account_id       UUID           NOT NULL,
    debit_amount     NUMERIC(19, 2) NOT NULL DEFAULT 0,
    credit_amount    NUMERIC(19, 2) NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    PRIMARY KEY (id),
    CONSTRAINT journal_entry_line_entry_fk
        FOREIGN KEY (organization_id, journal_entry_id)
        REFERENCES app.journal_entry (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT journal_entry_line_account_fk
        FOREIGN KEY (organization_id, account_id)
        REFERENCES app.gl_account (organization_id, id),
    CONSTRAINT journal_entry_line_number_unique UNIQUE (journal_entry_id, line_number),
    CONSTRAINT journal_entry_line_xor_amount_chk
        CHECK (
            (debit_amount > 0 AND credit_amount = 0)
            OR (credit_amount > 0 AND debit_amount = 0)
        ),
    CONSTRAINT journal_entry_line_debit_nonneg_chk CHECK (debit_amount >= 0),
    CONSTRAINT journal_entry_line_credit_nonneg_chk CHECK (credit_amount >= 0)
);

CREATE INDEX journal_entry_line_entry_idx ON app.journal_entry_line (journal_entry_id, line_number);
CREATE INDEX journal_entry_line_account_posted_lookup_idx
    ON app.journal_entry_line (organization_id, account_id);