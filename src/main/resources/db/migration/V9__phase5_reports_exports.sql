-- Phase 5: organization timezone, report export jobs, search-oriented indexes.

ALTER TABLE app.organization
    ADD COLUMN timezone TEXT NOT NULL DEFAULT 'Asia/Kolkata';

CREATE TABLE app.report_export_job (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id      UUID        NOT NULL REFERENCES app.organization (id),
    requested_by_user_id UUID        NOT NULL REFERENCES app.app_user (id),
    report_type          TEXT        NOT NULL CONSTRAINT report_export_report_type_chk
                         CHECK (report_type IN ('OVERVIEW', 'LEDGER_ACTIVITY', 'ORG_ACTIVITY', 'ENTRY_SEARCH')),
    export_format        TEXT        NOT NULL CONSTRAINT report_export_format_chk
                         CHECK (export_format IN ('CSV', 'PDF')),
    parameters           JSONB       NOT NULL DEFAULT '{}'::jsonb,
    status               TEXT        NOT NULL CONSTRAINT report_export_status_chk
                         CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED', 'EXPIRED')),
    attempt_count        INT         NOT NULL DEFAULT 0,
    next_attempt_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    processing_claimed_at TIMESTAMPTZ,
    last_error           TEXT,
    artifact_storage_key TEXT,
    content_type         TEXT,
    row_count            BIGINT,
    file_size_bytes      BIGINT,
    idempotency_key      TEXT,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at         TIMESTAMPTZ,
    expires_at           TIMESTAMPTZ,
    CONSTRAINT report_export_idempotency_unique UNIQUE (organization_id, idempotency_key)
);

CREATE INDEX report_export_pending_idx
    ON app.report_export_job (status, next_attempt_at)
    WHERE status IN ('PENDING', 'FAILED');

CREATE INDEX report_export_org_requester_idx
    ON app.report_export_job (organization_id, requested_by_user_id, created_at DESC);

CREATE INDEX journal_entry_org_ledger_posted_date_idx
    ON app.journal_entry (organization_id, ledger_id, entry_date DESC, id DESC)
    WHERE status = 'POSTED' AND ledger_id IS NOT NULL;