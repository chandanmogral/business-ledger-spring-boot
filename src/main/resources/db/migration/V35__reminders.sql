-- Reminders: an organization admin schedules a reminder (once, or every N days, weeks, months or years at a time of
-- day). When it falls due the scheduler sends a REMINDER_DUE notification to the organization's active admins (inbox
-- and push), then moves next_run_at to the next occurrence. Forward-only.

CREATE TABLE app.reminder (
    id                 UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id    UUID        NOT NULL REFERENCES app.organization (id),
    title              TEXT        NOT NULL CHECK (char_length(title) BETWEEN 1 AND 120),
    notes              TEXT        CHECK (notes IS NULL OR char_length(notes) <= 1000),
    frequency          TEXT        NOT NULL CHECK (frequency IN ('ONCE', 'DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY')),
    interval_count     INTEGER     NOT NULL DEFAULT 1 CHECK (interval_count BETWEEN 1 AND 365),
    start_date         DATE        NOT NULL,
    remind_time        TIME        NOT NULL,
    -- The organization's timezone when the reminder was created; occurrences are computed in it.
    time_zone          TEXT        NOT NULL,
    end_date           DATE        CHECK (end_date IS NULL OR end_date >= start_date),
    active             BOOLEAN     NOT NULL DEFAULT TRUE,
    -- The next time it is due; NULL once a reminder has no occurrence left (completed).
    next_run_at        TIMESTAMPTZ,
    last_sent_at       TIMESTAMPTZ,
    sent_count         INTEGER     NOT NULL DEFAULT 0,
    created_by_user_id UUID        NOT NULL REFERENCES app.app_user (id),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX reminder_org_idx ON app.reminder (organization_id, created_at DESC);

-- The scheduler's scan: active reminders that are due.
CREATE INDEX reminder_due_idx ON app.reminder (next_run_at) WHERE active AND next_run_at IS NOT NULL;
