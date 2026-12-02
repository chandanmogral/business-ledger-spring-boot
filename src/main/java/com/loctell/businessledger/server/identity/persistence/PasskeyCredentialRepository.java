package com.loctell.businessledger.server.identity.persistence;

import com.loctell.businessledger.server.identity.domain.PasskeyCredential;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class PasskeyCredentialRepository {

    private final JdbcClient jdbc;

    public PasskeyCredentialRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public PasskeyCredential insert(
            UUID userId,
            byte[] credentialId,
            byte[] publicKeyCose,
            long signatureCount,
            String label,
            String transports) {
        return jdbc.sql(
                        """
                        INSERT INTO app.passkey_credential
                        (user_id, credential_id, public_key_cose, signature_count, label, transports)
                        VALUES (:userId, :credentialId, :publicKeyCose, :signatureCount, :label, :transports)
                        RETURNING id, user_id, credential_id, public_key_cose, signature_count, label, transports,
                                  created_at, last_used_at, revoked_at
                        """)
                .param("userId", userId)
                .param("credentialId", credentialId)
                .param("publicKeyCose", publicKeyCose)
                .param("signatureCount", signatureCount)
                .param("label", label)
                .param("transports", transports)
                .query(PasskeyCredentialRowMapper.INSTANCE)
                .single();
    }

    public Optional<PasskeyCredential> findActiveByCredentialId(byte[] credentialId) {
        return jdbc.sql(
                        """
                        SELECT id, user_id, credential_id, public_key_cose, signature_count, label, transports,
                               created_at, last_used_at, revoked_at
                        FROM app.passkey_credential
                        WHERE credential_id = :credentialId AND revoked_at IS NULL
                        """)
                .param("credentialId", credentialId)
                .query(PasskeyCredentialRowMapper.INSTANCE)
                .optional();
    }

    public List<PasskeyCredential> findActiveByUserId(UUID userId) {
        return jdbc.sql(
                        """
                        SELECT id, user_id, credential_id, public_key_cose, signature_count, label, transports,
                               created_at, last_used_at, revoked_at
                        FROM app.passkey_credential
                        WHERE user_id = :userId AND revoked_at IS NULL
                        ORDER BY created_at
                        """)
                .param("userId", userId)
                .query(PasskeyCredentialRowMapper.INSTANCE)
                .list();
    }

    public long countActiveByUserId(UUID userId) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM app.passkey_credential
                        WHERE user_id = :userId AND revoked_at IS NULL
                        """)
                .param("userId", userId)
                .query(Long.class)
                .single();
    }

    public void updateLabel(UUID id, UUID userId, String label) {
        jdbc.sql("""
                        UPDATE app.passkey_credential SET label = :label
                        WHERE id = :id AND user_id = :userId AND revoked_at IS NULL
                        """)
                .param("label", label)
                .param("id", id)
                .param("userId", userId)
                .update();
    }

    public void revoke(UUID id, UUID userId) {
        jdbc.sql("""
                        UPDATE app.passkey_credential SET revoked_at = :revokedAt
                        WHERE id = :id AND user_id = :userId AND revoked_at IS NULL
                        """)
                .param("revokedAt", Timestamp.from(Instant.now()))
                .param("id", id)
                .param("userId", userId)
                .update();
    }

    public void updateSignatureCount(UUID id, long signatureCount, Instant lastUsedAt) {
        jdbc.sql("""
                        UPDATE app.passkey_credential
                        SET signature_count = :signatureCount, last_used_at = :lastUsedAt
                        WHERE id = :id
                        """)
                .param("signatureCount", signatureCount)
                .param("lastUsedAt", Timestamp.from(lastUsedAt))
                .param("id", id)
                .update();
    }
}