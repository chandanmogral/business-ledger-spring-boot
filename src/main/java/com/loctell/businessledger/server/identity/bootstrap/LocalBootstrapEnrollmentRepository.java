package com.loctell.businessledger.server.identity.bootstrap;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class LocalBootstrapEnrollmentRepository {

    private final JdbcClient jdbc;

    public LocalBootstrapEnrollmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void upsert(UUID userId, byte[] tokenHash, Instant expiresAt) {
        jdbc.sql(
                        """
                        INSERT INTO app.local_bootstrap_enrollment_token (user_id, token_hash, expires_at)
                        VALUES (:userId, :tokenHash, :expiresAt)
                        ON CONFLICT (user_id) DO UPDATE
                        SET token_hash = EXCLUDED.token_hash,
                            expires_at = EXCLUDED.expires_at,
                            consumed_at = NULL,
                            created_at = NOW()
                        """)
                .param("userId", userId)
                .param("tokenHash", tokenHash)
                .param("expiresAt", Timestamp.from(expiresAt))
                .update();
    }

    public Optional<EnrollmentRow> findActiveByUserId(UUID userId) {
        return jdbc.sql(
                        """
                        SELECT id, user_id, token_hash, expires_at, consumed_at
                        FROM app.local_bootstrap_enrollment_token
                        WHERE user_id = :userId
                          AND consumed_at IS NULL
                          AND expires_at > NOW()
                        """)
                .param("userId", userId)
                .query(
                        (rs, rowNum) -> new EnrollmentRow(
                                rs.getObject("id", UUID.class),
                                rs.getObject("user_id", UUID.class),
                                rs.getBytes("token_hash"),
                                rs.getTimestamp("expires_at").toInstant(),
                                rs.getTimestamp("consumed_at") != null
                                        ? rs.getTimestamp("consumed_at").toInstant()
                                        : null))
                .optional();
    }

    public boolean consumeIfTokenMatches(UUID userId, byte[] tokenHash) {
        return jdbc.sql(
                        """
                        UPDATE app.local_bootstrap_enrollment_token
                        SET consumed_at = NOW()
                        WHERE user_id = :userId
                          AND token_hash = :tokenHash
                          AND consumed_at IS NULL
                          AND expires_at > NOW()
                        """)
                .param("userId", userId)
                .param("tokenHash", tokenHash)
                .update() == 1;
    }

    public record EnrollmentRow(UUID id, UUID userId, byte[] tokenHash, Instant expiresAt, Instant consumedAt) {}
}