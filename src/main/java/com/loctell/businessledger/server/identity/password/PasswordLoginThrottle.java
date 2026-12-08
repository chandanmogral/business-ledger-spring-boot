package com.loctell.businessledger.server.identity.password;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;

/**
 * Shared database throttle for password login. Five failures in a 15-minute window lock that
 * subject for 15 minutes. The subject key is a hash, not the username or slug. Each API instance
 * shares this table. The existing per-IP auth filter still applies and is process-local.
 */
@Component
public class PasswordLoginThrottle {

    public static final int MAX_FAILURES = 5;
    public static final Duration WINDOW = Duration.ofMinutes(15);
    public static final Duration LOCK = Duration.ofMinutes(15);

    private final JdbcClient jdbc;

    public PasswordLoginThrottle(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public byte[] subjectHash(String identifier, String organizationSlug) {
        String material =
                "password-login\n"
                        + identifier.trim().toLowerCase()
                        + "\n"
                        + organizationSlug.trim().toLowerCase();
        try {
            return MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public boolean isLocked(byte[] subjectHash) {
        Instant now = Instant.now();
        return Boolean.TRUE.equals(
                jdbc.sql(
                                """
                                SELECT locked_until IS NOT NULL AND locked_until > :now
                                FROM app.password_login_throttle
                                WHERE subject_hash = :subjectHash
                                """)
                        .param("now", java.sql.Timestamp.from(now))
                        .param("subjectHash", subjectHash)
                        .query(Boolean.class)
                        .optional()
                        .orElse(false));
    }

    public void recordFailure(byte[] subjectHash) {
        Instant now = Instant.now();
        var existing =
                jdbc.sql(
                                """
                                SELECT failure_count, window_started_at
                                FROM app.password_login_throttle
                                WHERE subject_hash = :subjectHash
                                """)
                        .param("subjectHash", subjectHash)
                        .query(
                                (rs, rowNum) ->
                                        new Window(
                                                rs.getInt("failure_count"),
                                                rs.getTimestamp("window_started_at").toInstant()))
                        .optional();
        int failures = 1;
        Instant windowStart = now;
        if (existing.isPresent() && existing.get().windowStartedAt().isAfter(now.minus(WINDOW))) {
            failures = existing.get().failureCount() + 1;
            windowStart = existing.get().windowStartedAt();
        }
        Instant lockedUntil = failures >= MAX_FAILURES ? now.plus(LOCK) : null;
        jdbc.sql(
                        """
                        INSERT INTO app.password_login_throttle (subject_hash, failure_count, window_started_at, locked_until)
                        VALUES (:subjectHash, :failures, :windowStart, :lockedUntil)
                        ON CONFLICT (subject_hash) DO UPDATE
                        SET failure_count = EXCLUDED.failure_count,
                            window_started_at = EXCLUDED.window_started_at,
                            locked_until = EXCLUDED.locked_until
                        """)
                .param("subjectHash", subjectHash)
                .param("failures", failures)
                .param("windowStart", java.sql.Timestamp.from(windowStart))
                .param("lockedUntil", lockedUntil == null ? null : java.sql.Timestamp.from(lockedUntil))
                .update();
    }

    public void clear(byte[] subjectHash) {
        jdbc.sql("DELETE FROM app.password_login_throttle WHERE subject_hash = :subjectHash")
                .param("subjectHash", subjectHash)
                .update();
    }

    private record Window(int failureCount, Instant windowStartedAt) {}
}
