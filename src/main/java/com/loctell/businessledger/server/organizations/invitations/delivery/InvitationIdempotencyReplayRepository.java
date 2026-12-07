package com.loctell.businessledger.server.organizations.invitations.delivery;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class InvitationIdempotencyReplayRepository {

    private final JdbcClient jdbc;

    public InvitationIdempotencyReplayRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(
            UUID invitationId, UUID organizationId, String idempotencyKey, String keyId, byte[] ciphertext) {
        jdbc.sql(
                        """
                        INSERT INTO app.invitation_idempotency_replay
                            (invitation_id, organization_id, idempotency_key, key_id, ciphertext)
                        VALUES (:invitationId, :organizationId, :idempotencyKey, :keyId, :ciphertext)
                        """)
                .param("invitationId", invitationId)
                .param("organizationId", organizationId)
                .param("idempotencyKey", idempotencyKey)
                .param("keyId", keyId)
                .param("ciphertext", ciphertext)
                .update();
    }

    public Optional<ReplayRow> findByInvitationId(UUID invitationId) {
        return jdbc.sql(
                        """
                        SELECT invitation_id, organization_id, idempotency_key, key_id, ciphertext
                        FROM app.invitation_idempotency_replay
                        WHERE invitation_id = :id
                        """)
                .param("id", invitationId)
                .query(
                        (rs, rowNum) ->
                                new ReplayRow(
                                        rs.getObject("invitation_id", UUID.class),
                                        rs.getObject("organization_id", UUID.class),
                                        rs.getString("idempotency_key"),
                                        rs.getString("key_id"),
                                        rs.getBytes("ciphertext")))
                .optional();
    }

    public int deleteByInvitationId(UUID invitationId) {
        return jdbc.sql("DELETE FROM app.invitation_idempotency_replay WHERE invitation_id = :id")
                .param("id", invitationId)
                .update();
    }

    public int countByKeyId(String keyId) {
        Integer count =
                jdbc.sql(
                                """
                                SELECT COUNT(*) FROM app.invitation_idempotency_replay WHERE key_id = :keyId
                                """)
                        .param("keyId", keyId)
                        .query(Integer.class)
                        .single();
        return count == null ? 0 : count;
    }

    public record ReplayRow(
            UUID invitationId, UUID organizationId, String idempotencyKey, String keyId, byte[] ciphertext) {}
}
