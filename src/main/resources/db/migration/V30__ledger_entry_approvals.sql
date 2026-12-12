-- Ledger entry approvals (ADR-0004). Forward-only.
--
-- When organization_configuration.ledger_logger_entry_approval_required is on, a ledger event posted by someone who
-- is neither an organization admin nor a business admin of that business is stored as a submission and posts to the
-- journal only after the approval rule is met. Submissions never affect balances or reports until posted.

-- Organization default policy and the organization-wide "an org admin's approval is final" switch.
ALTER TABLE app.organization_configuration
    ADD COLUMN approval_approver_source TEXT NOT NULL DEFAULT 'BUSINESS_ADMINS'
        CONSTRAINT org_config_approval_source_chk CHECK (approval_approver_source IN ('BUSINESS_ADMINS', 'NONE')),
    ADD COLUMN approval_quorum TEXT NOT NULL DEFAULT 'ANY'
        CONSTRAINT org_config_approval_quorum_chk CHECK (approval_quorum IN ('ANY', 'ALL')),
    ADD COLUMN approval_org_admin_required BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN approval_org_admin_override BOOLEAN NOT NULL DEFAULT TRUE,
    ADD CONSTRAINT org_config_approval_someone_chk
        CHECK (approval_approver_source <> 'NONE' OR approval_org_admin_required);

-- Per-business override of the organization default. CUSTOM names the approvers in business_approval_approver.
CREATE TABLE app.business_approval_policy (
    organization_id     UUID        NOT NULL,
    business_id         UUID        NOT NULL,
    approver_source     TEXT        NOT NULL CONSTRAINT business_approval_source_chk
                        CHECK (approver_source IN ('BUSINESS_ADMINS', 'CUSTOM', 'NONE')),
    quorum              TEXT        NOT NULL CONSTRAINT business_approval_quorum_chk
                        CHECK (quorum IN ('ANY', 'ALL')),
    org_admin_required  BOOLEAN     NOT NULL,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_by_user_id  UUID        REFERENCES app.app_user (id),
    PRIMARY KEY (organization_id, business_id),
    CONSTRAINT business_approval_business_fk
        FOREIGN KEY (organization_id, business_id) REFERENCES app.business (organization_id, id),
    CONSTRAINT business_approval_someone_chk CHECK (approver_source <> 'NONE' OR org_admin_required)
);

CREATE TABLE app.business_approval_approver (
    organization_id UUID NOT NULL,
    business_id     UUID NOT NULL,
    user_id         UUID NOT NULL,
    PRIMARY KEY (organization_id, business_id, user_id),
    CONSTRAINT business_approval_approver_policy_fk
        FOREIGN KEY (organization_id, business_id)
        REFERENCES app.business_approval_policy (organization_id, business_id) ON DELETE CASCADE,
    CONSTRAINT business_approval_approver_member_fk
        FOREIGN KEY (organization_id, user_id) REFERENCES app.organization_membership (organization_id, user_id)
);

CREATE INDEX business_approval_approver_user_idx ON app.business_approval_approver (organization_id, user_id);

-- A ledger event waiting for approval. The policy in force at submission is frozen on the row.
CREATE TABLE app.ledger_entry_submission (
    id                    UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id       UUID        NOT NULL REFERENCES app.organization (id),
    business_id           UUID        NOT NULL,
    ledger_id             UUID        NOT NULL REFERENCES app.ledger (id),
    submitted_by_user_id  UUID        NOT NULL REFERENCES app.app_user (id),
    entry_event           TEXT        NOT NULL,
    amount_paise          BIGINT      NOT NULL CONSTRAINT ledger_entry_submission_amount_chk CHECK (amount_paise > 0),
    entry_date            DATE        NOT NULL,
    description           TEXT        NOT NULL,
    reference             TEXT,
    status                TEXT        NOT NULL CONSTRAINT ledger_entry_submission_status_chk
                          CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    approver_source       TEXT        NOT NULL CONSTRAINT ledger_entry_submission_source_chk
                          CHECK (approver_source IN ('BUSINESS_ADMINS', 'CUSTOM', 'NONE')),
    quorum                TEXT        NOT NULL CONSTRAINT ledger_entry_submission_quorum_chk
                          CHECK (quorum IN ('ANY', 'ALL')),
    org_admin_required    BOOLEAN     NOT NULL,
    org_admin_override    BOOLEAN     NOT NULL,
    idempotency_key       TEXT,
    request_digest        BYTEA,
    journal_entry_id      UUID        REFERENCES app.journal_entry (id),
    submitted_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    decided_at            TIMESTAMPTZ,
    decided_by_user_id    UUID        REFERENCES app.app_user (id),
    decision_note         TEXT,
    CONSTRAINT ledger_entry_submission_business_fk
        FOREIGN KEY (organization_id, business_id) REFERENCES app.business (organization_id, id),
    CONSTRAINT ledger_entry_submission_idempotency_unique UNIQUE (organization_id, idempotency_key),
    CONSTRAINT ledger_entry_submission_posted_chk CHECK ((status = 'APPROVED') = (journal_entry_id IS NOT NULL))
);

CREATE INDEX ledger_entry_submission_pending_idx
    ON app.ledger_entry_submission (organization_id, business_id, submitted_at)
    WHERE status = 'PENDING';
CREATE INDEX ledger_entry_submission_ledger_idx
    ON app.ledger_entry_submission (organization_id, ledger_id, submitted_at DESC);
CREATE INDEX ledger_entry_submission_decided_idx
    ON app.ledger_entry_submission (organization_id, decided_at DESC)
    WHERE status <> 'PENDING';

-- The business-level approver pool frozen at submission (business admins or the named approvers, minus the submitter).
CREATE TABLE app.ledger_entry_submission_approver (
    submission_id UUID NOT NULL REFERENCES app.ledger_entry_submission (id),
    user_id       UUID NOT NULL REFERENCES app.app_user (id),
    PRIMARY KEY (submission_id, user_id)
);

-- One decision per person per submission, with the capacities it counted in.
CREATE TABLE app.ledger_entry_submission_decision (
    id                   UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    submission_id        UUID        NOT NULL REFERENCES app.ledger_entry_submission (id),
    organization_id      UUID        NOT NULL REFERENCES app.organization (id),
    user_id              UUID        NOT NULL REFERENCES app.app_user (id),
    decision             TEXT        NOT NULL CONSTRAINT ledger_entry_decision_chk
                         CHECK (decision IN ('APPROVED', 'REJECTED')),
    as_business_approver BOOLEAN     NOT NULL,
    as_org_admin         BOOLEAN     NOT NULL,
    note                 TEXT,
    decided_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ledger_entry_decision_unique UNIQUE (submission_id, user_id)
);

CREATE INDEX ledger_entry_submission_decision_user_idx
    ON app.ledger_entry_submission_decision (organization_id, user_id);
