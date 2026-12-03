package com.loctell.businessledger.server.identity.session;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RefreshSessionRepository {

    private final JdbcClient jdbc;

    public RefreshSessionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public RefreshSessionRow insert(
            UUID userId, byte[] tokenHash, UUID familyId, Instant expiresAt, Instant familyAbsoluteExpiresAt) {
        return jdbc.sql(
                        """
                        INSERT INTO app.refresh_session
                            (user_id, token_hash, token_family_id, expires_at, family_absolute_expires_at)
                        VALUES (:userId, :tokenHash, :familyId, :expiresAt, :familyAbsoluteExpiresAt)
                        RETURNING id, user_id, token_hash, token_family_id, issued_at, expires_at,
                                  family_absolute_expires_at, rotated_at, revoked_at, replaced_by_id
                        """)
                .param("userId", userId)
                .param("tokenHash", tokenHash)
                .param("familyId", familyId)
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("familyAbsoluteExpiresAt", Timestamp.from(familyAbsoluteExpiresAt))
                .query(RefreshSessionRowMapper.INSTANCE)
                .single();
    }

    public Optional<RefreshSessionRow> findByTokenHash(byte[] tokenHash) {
        return jdbc.sql(
                        """
                        SELECT id, user_id, token_hash, token_family_id, issued_at, expires_at,
                               family_absolute_expires_at, rotated_at, revoked_at, replaced_by_id
                        FROM app.refresh_session WHERE token_hash = :tokenHash
                        """)
                .param("tokenHash", tokenHash)
                .query(RefreshSessionRowMapper.INSTANCE)
                .optional();
    }

    public Optional<RefreshSessionRow> findByTokenHashForUpdate(byte[] tokenHash) {
        return jdbc.sql(
                        """
                        SELECT id, user_id, token_hash, token_family_id, issued_at, expires_at,
                               family_absolute_expires_at, rotated_at, revoked_at, replaced_by_id
                        FROM app.refresh_session
                        WHERE token_hash = :tokenHash
                        FOR UPDATE
                        """)
                .param("tokenHash", tokenHash)
                .query(RefreshSessionRowMapper.INSTANCE)
                .optional();
    }

    public Optional<RefreshSessionRow> findActiveByTokenHash(byte[] tokenHash) {
        return jdbc.sql(
                        """
                        SELECT id, user_id, token_hash, token_family_id, issued_at, expires_at,
                               family_absolute_expires_at, rotated_at, revoked_at, replaced_by_id
                        FROM app.refresh_session
                        WHERE token_hash = :tokenHash
                          AND revoked_at IS NULL
                          AND expires_at > NOW()
                          AND family_absolute_expires_at > NOW()
                        """)
                .param("tokenHash", tokenHash)
                .query(RefreshSessionRowMapper.INSTANCE)
                .optional();
    }

    public int markRotatedIfActive(UUID sessionId, UUID replacedById, Instant rotatedAt) {
        return jdbc.sql(
                        """
                        UPDATE app.refresh_session
                        SET rotated_at = :rotatedAt, replaced_by_id = :replacedById
                        WHERE id = :id
                          AND rotated_at IS NULL
                          AND revoked_at IS NULL
                          AND expires_at > NOW()
                          AND family_absolute_expires_at > NOW()
                        """)
                .param("rotatedAt", Timestamp.from(rotatedAt))
                .param("replacedById", replacedById)
                .param("id", sessionId)
                .update();
    }

    public boolean isFamilyFullyRevoked(UUID familyId) {
        Long active = jdbc.sql(
                        """
                        SELECT COUNT(*) FROM app.refresh_session
                        WHERE token_family_id = :familyId
                          AND revoked_at IS NULL
                          AND expires_at > NOW()
                          AND family_absolute_expires_at > NOW()
                        """)
                .param("familyId", familyId)
                .query(Long.class)
                .single();
        return active == null || active == 0;
    }

    public void revoke(UUID sessionId, Instant revokedAt) {
        jdbc.sql("UPDATE app.refresh_session SET revoked_at = :revokedAt WHERE id = :id")
                .param("revokedAt", Timestamp.from(revokedAt))
                .param("id", sessionId)
                .update();
    }

    public int revokeFamily(UUID familyId, Instant revokedAt) {
        return jdbc.sql(
                        """
                        UPDATE app.refresh_session SET revoked_at = :revokedAt
                        WHERE token_family_id = :familyId AND revoked_at IS NULL
                        """)
                .param("revokedAt", Timestamp.from(revokedAt))
                .param("familyId", familyId)
                .update();
    }

    public int revokeAllForUser(UUID userId, Instant revokedAt) {
        return jdbc.sql(
                        """
                        UPDATE app.refresh_session SET revoked_at = :revokedAt
                        WHERE user_id = :userId AND revoked_at IS NULL
                        """)
                .param("revokedAt", Timestamp.from(revokedAt))
                .param("userId", userId)
                .update();
    }

    public long countActiveForUser(UUID userId) {
        Long count =
                jdbc.sql(
                                """
                                SELECT COUNT(*) FROM app.refresh_session
                                WHERE user_id = :userId
                                  AND revoked_at IS NULL
                                  AND expires_at > NOW()
                                  AND family_absolute_expires_at > NOW()
                                """)
                        .param("userId", userId)
                        .query(Long.class)
                        .single();
        return count == null ? 0 : count;
    }
}