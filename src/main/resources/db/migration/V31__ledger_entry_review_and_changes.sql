-- Ledger entry approvals, part 2 (ADR-0004 addendum): an approver can send a held entry back with a comment so the
-- submitter edits and resends it, and can mark it reviewed without deciding. Each resend is a new revision: approvals
-- and reviews count only for the revision they were given on.

ALTER TABLE app.ledger_entry_submission
    ADD COLUMN revision INT NOT NULL DEFAULT 1
        CONSTRAINT ledger_entry_submission_revision_chk CHECK (revision >= 1);

ALTER TABLE app.ledger_entry_submission DROP CONSTRAINT ledger_entry_submission_status_chk;
ALTER TABLE app.ledger_entry_submission
    ADD CONSTRAINT ledger_entry_submission_status_chk
        CHECK (status IN ('PENDING', 'CHANGES_REQUESTED', 'APPROVED', 'REJECTED', 'WITHDRAWN'));

DROP INDEX app.ledger_entry_submission_pending_idx;
CREATE INDEX ledger_entry_submission_pending_idx
    ON app.ledger_entry_submission (organization_id, business_id, submitted_at)
    WHERE status IN ('PENDING', 'CHANGES_REQUESTED');

DROP INDEX app.ledger_entry_submission_decided_idx;
CREATE INDEX ledger_entry_submission_decided_idx
    ON app.ledger_entry_submission (organization_id, decided_at DESC)
    WHERE status IN ('APPROVED', 'REJECTED', 'WITHDRAWN');

-- A person decides once per revision.
ALTER TABLE app.ledger_entry_submission_decision
    ADD COLUMN revision INT NOT NULL DEFAULT 1;
ALTER TABLE app.ledger_entry_submission_decision DROP CONSTRAINT ledger_entry_decision_unique;
ALTER TABLE app.ledger_entry_submission_decision
    ADD CONSTRAINT ledger_entry_decision_unique UNIQUE (submission_id, user_id, revision);

-- What happened to a submission, in order: sent, reviewed, sent back, resent, approved, rejected, withdrawn.
-- A resend keeps a plain-language summary of what the submitter changed.
CREATE TABLE app.ledger_entry_submission_activity (
    id              UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    submission_id   UUID        NOT NULL REFERENCES app.ledger_entry_submission (id),
    organization_id UUID        NOT NULL REFERENCES app.organization (id),
    revision        INT         NOT NULL,
    user_id         UUID        NOT NULL REFERENCES app.app_user (id),
    kind            TEXT        NOT NULL CONSTRAINT ledger_entry_activity_kind_chk
                    CHECK (kind IN ('SUBMITTED', 'REVIEWED', 'CHANGES_REQUESTED', 'RESUBMITTED',
                                    'APPROVED', 'REJECTED', 'WITHDRAWN')),
    note            TEXT,
    change_summary  TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX ledger_entry_submission_activity_idx
    ON app.ledger_entry_submission_activity (submission_id, created_at, id);

-- One review per person per revision.
CREATE UNIQUE INDEX ledger_entry_submission_review_unique
    ON app.ledger_entry_submission_activity (submission_id, user_id, revision)
    WHERE kind = 'REVIEWED';

-- Timeline for submissions made before this migration.
INSERT INTO app.ledger_entry_submission_activity (submission_id, organization_id, revision, user_id, kind, created_at)
SELECT id, organization_id, 1, submitted_by_user_id, 'SUBMITTED', submitted_at
FROM app.ledger_entry_submission;

INSERT INTO app.ledger_entry_submission_activity
    (submission_id, organization_id, revision, user_id, kind, note, created_at)
SELECT submission_id, organization_id, 1, user_id, decision, note, decided_at
FROM app.ledger_entry_submission_decision;

INSERT INTO app.ledger_entry_submission_activity
    (submission_id, organization_id, revision, user_id, kind, created_at)
SELECT id, organization_id, 1, submitted_by_user_id, 'WITHDRAWN', decided_at
FROM app.ledger_entry_submission
WHERE status = 'WITHDRAWN';
