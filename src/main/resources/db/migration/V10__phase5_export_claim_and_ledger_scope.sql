-- Phase 5: per-attempt export claim tokens and persisted entry-search ledger scope.

ALTER TABLE app.report_export_job
    ADD COLUMN processing_claim_token UUID;

CREATE TABLE app.report_export_job_ledger_scope (
    export_job_id   UUID NOT NULL REFERENCES app.report_export_job (id) ON DELETE CASCADE,
    organization_id UUID NOT NULL REFERENCES app.organization (id),
    ledger_id       UUID NOT NULL,
    PRIMARY KEY (export_job_id, ledger_id),
    CONSTRAINT report_export_scope_ledger_org_fk
        FOREIGN KEY (organization_id, ledger_id)
        REFERENCES app.ledger (organization_id, id)
);

CREATE INDEX report_export_job_ledger_scope_org_idx
    ON app.report_export_job_ledger_scope (organization_id, export_job_id);