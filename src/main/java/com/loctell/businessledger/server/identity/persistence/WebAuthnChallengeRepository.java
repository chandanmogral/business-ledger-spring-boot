package com.loctell.businessledger.server.identity.persistence;

import com.loctell.businessledger.server.identity.domain.CeremonyType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class WebAuthnChallengeRepository {

    private final JdbcClient jdbc;

    public WebAuthnChallengeRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public WebAuthnChallengeRow insert(
            byte[] challenge,
            CeremonyType ceremonyType,
            UUID userId,
            String rpId,
            String origin,
            Instant expiresAt) {
        return insert(challenge, ceremonyType, userId, null, rpId, origin, expiresAt);
    }

    public WebAuthnChallengeRow insert(
            byte[] challenge,
            CeremonyType ceremonyType,
            UUID userId,
            UUID invitationId,
            String rpId,
            String origin,
            Instant expiresAt) {
        return jdbc.sql(
                        """
                        INSERT INTO app.webauthn_challenge
                        (challenge, ceremony_type, user_id, invitation_id, rp_id, origin, expires_at)
                        VALUES (:challenge, :type, :userId, :invitationId, :rpId, :origin, :expiresAt)
                        RETURNING id, challenge, ceremony_type, user_id, invitation_id, rp_id, origin,
                                  issued_at, expires_at, consumed_at
                        """)
                .param("challenge", challenge)
                .param("type", ceremonyType.name())
                .param("userId", userId)
                .param("invitationId", invitationId)
                .param("rpId", rpId)
                .param("origin", origin)
                .param("expiresAt", Timestamp.from(expiresAt))
                .query(WebAuthnChallengeRowMapper.INSTANCE)
                .single();
    }

    public Optional<WebAuthnChallengeRow> findOpenById(UUID id) {
        return jdbc.sql(
                        """
                        SELECT id, challenge, ceremony_type, user_id, invitation_id, rp_id, origin,
                               issued_at, expires_at, consumed_at
                        FROM app.webauthn_challenge
                        WHERE id = :id AND consumed_at IS NULL AND expires_at > NOW()
                        """)
                .param("id", id)
                .query(WebAuthnChallengeRowMapper.INSTANCE)
                .optional();
    }

    public Optional<WebAuthnChallengeRow> consumeAtomic(UUID id, CeremonyType ceremonyType) {
        return jdbc.sql(
                        """
                        UPDATE app.webauthn_challenge
                        SET consumed_at = NOW()
                        WHERE id = :id
                          AND ceremony_type = :ceremonyType
                          AND consumed_at IS NULL
                          AND expires_at > NOW()
                        RETURNING id, challenge, ceremony_type, user_id, invitation_id, rp_id, origin,
                                  issued_at, expires_at, consumed_at
                        """)
                .param("id", id)
                .param("ceremonyType", ceremonyType.name())
                .query(WebAuthnChallengeRowMapper.INSTANCE)
                .optional();
    }

    public Optional<WebAuthnChallengeRow> findById(UUID id) {
        return jdbc.sql(
                        """
                        SELECT id, challenge, ceremony_type, user_id, invitation_id, rp_id, origin,
                               issued_at, expires_at, consumed_at
                        FROM app.webauthn_challenge WHERE id = :id
                        """)
                .param("id", id)
                .query(WebAuthnChallengeRowMapper.INSTANCE)
                .optional();
    }
}