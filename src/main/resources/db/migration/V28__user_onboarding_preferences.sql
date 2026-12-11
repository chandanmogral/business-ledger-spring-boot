-- Per-user onboarding choices that must survive sign-out: the first-login walkthrough, and "don't remind me again"
-- for the change-password and passkey-setup reminders. A missing row means nothing was chosen yet.
-- Muting the password reminder does not clear password_change_required; it only stops the prompt.

CREATE TABLE app.user_onboarding_preference (
    user_id                    UUID        PRIMARY KEY REFERENCES app.app_user (id) ON DELETE CASCADE,
    tour_completed_at          TIMESTAMPTZ,
    password_reminder_muted_at TIMESTAMPTZ,
    passkey_reminder_muted_at  TIMESTAMPTZ,
    updated_at                 TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
