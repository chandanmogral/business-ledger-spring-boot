package com.loctell.businessledger.server.organizations.invitations.delivery;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class InvitationDeliverySecretRepository {

    private final JdbcClient jdbc;

    public InvitationDeliverySecretRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID invitationId, String keyId, byte[] ciphertext) {
        jdbc.sql(
                        """
                        INSERT INTO app.invitation_delivery_ciphertext (invitation_id, key_id, ciphertext)
                        VALUES (:invitationId, :keyId, :ciphertext)
                        """)
                .param("invitationId", invitationId)
                .param("keyId", keyId)
                .param("ciphertext", ciphertext)
                .update();
    }

    public Optional<DeliverySecretRow> findByInvitationId(UUID invitationId) {
        return jdbc.sql(
                        """
                        SELECT invitation_id, key_id, ciphertext
                        FROM app.invitation_delivery_ciphertext WHERE invitation_id = :id
                        """)
                .param("id", invitationId)
                .query(
                        (rs, rowNum) ->
                                new DeliverySecretRow(
                                        rs.getObject("invitation_id", UUID.class),
                                        rs.getString("key_id"),
                                        rs.getBytes("ciphertext")))
                .optional();
    }

    public int deleteByInvitationId(UUID invitationId) {
        return jdbc.sql("DELETE FROM app.invitation_delivery_ciphertext WHERE invitation_id = :id")
                .param("id", invitationId)
                .update();
    }

    public int countByKeyId(String keyId) {
        Integer count =
                jdbc.sql(
                                """
                                SELECT COUNT(*) FROM app.invitation_delivery_ciphertext WHERE key_id = :keyId
                                """)
                        .param("keyId", keyId)
                        .query(Integer.class)
                        .single();
        return count == null ? 0 : count;
    }

    public record DeliverySecretRow(UUID invitationId, String keyId, byte[] ciphertext) {}
}