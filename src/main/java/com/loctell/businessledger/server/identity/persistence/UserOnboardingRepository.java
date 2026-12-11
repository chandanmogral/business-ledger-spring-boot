package com.loctell.businessledger.server.identity.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/** Stores a user's onboarding choices: walkthrough finished, and reminders they asked not to see again. */
@Repository
public class UserOnboardingRepository {

    public record Preferences(boolean tourCompleted, boolean passwordReminderMuted, boolean passkeyReminderMuted) {
        public static final Preferences NONE = new Preferences(false, false, false);
    }

    private final JdbcClient jdbc;

    public UserOnboardingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Preferences find(UUID userId) {
        return jdbc.sql(
                        """
                        SELECT tour_completed_at IS NOT NULL AS tour,
                               password_reminder_muted_at IS NOT NULL AS password,
                               passkey_reminder_muted_at IS NOT NULL AS passkey
                        FROM app.user_onboarding_preference
                        WHERE user_id = :userId
                        """)
                .param("userId", userId)
                .query((rs, n) -> new Preferences(rs.getBoolean("tour"), rs.getBoolean("password"), rs.getBoolean("passkey")))
                .optional()
                .orElse(Preferences.NONE);
    }

    /**
     * Applies only the flags given (null leaves a flag as it is). Setting a flag keeps its first timestamp;
     * clearing it removes the timestamp.
     */
    public Preferences update(UUID userId, Boolean tourCompleted, Boolean passwordReminderMuted, Boolean passkeyReminderMuted) {
        jdbc.sql(
                        """
                        INSERT INTO app.user_onboarding_preference (user_id) VALUES (:userId)
                        ON CONFLICT (user_id) DO NOTHING
                        """)
                .param("userId", userId)
                .update();
        jdbc.sql(
                        """
                        UPDATE app.user_onboarding_preference
                        SET tour_completed_at = CASE
                                WHEN CAST(:tour AS BOOLEAN) IS NULL THEN tour_completed_at
                                WHEN CAST(:tour AS BOOLEAN) THEN COALESCE(tour_completed_at, NOW())
                                ELSE NULL END,
                            password_reminder_muted_at = CASE
                                WHEN CAST(:password AS BOOLEAN) IS NULL THEN password_reminder_muted_at
                                WHEN CAST(:password AS BOOLEAN) THEN COALESCE(password_reminder_muted_at, NOW())
                                ELSE NULL END,
                            passkey_reminder_muted_at = CASE
                                WHEN CAST(:passkey AS BOOLEAN) IS NULL THEN passkey_reminder_muted_at
                                WHEN CAST(:passkey AS BOOLEAN) THEN COALESCE(passkey_reminder_muted_at, NOW())
                                ELSE NULL END,
                            updated_at = NOW()
                        WHERE user_id = :userId
                        """)
                .param("userId", userId)
                .param("tour", tourCompleted, java.sql.Types.BOOLEAN)
                .param("password", passwordReminderMuted, java.sql.Types.BOOLEAN)
                .param("passkey", passkeyReminderMuted, java.sql.Types.BOOLEAN)
                .update();
        return find(userId);
    }
}
