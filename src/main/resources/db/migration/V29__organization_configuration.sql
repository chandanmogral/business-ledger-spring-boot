-- Organization-level configuration managed by organization admins on the Settings page. One row per organization,
-- created on first save; a missing row means every setting is at its default. Forward-only.
--
-- ledger_logger_entry_approval_required: when true, entries posted by LEDGER_LOGGER users will need approval from a
-- business admin of that business or an organization admin. Stored now; enforcement in the posting path follows in a
-- later release, so the flag changes no posting behaviour yet.

CREATE TABLE app.organization_configuration (
    organization_id                        UUID        PRIMARY KEY REFERENCES app.organization (id),
    ledger_logger_entry_approval_required  BOOLEAN     NOT NULL DEFAULT FALSE,
    updated_at                             TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_by_user_id                     UUID        REFERENCES app.app_user (id)
);
