package com.loctell.businessledger.server.ledgers.persistence;

import com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class LedgerAccessGrantRepository {

    private final JdbcClient jdbc;

    public LedgerAccessGrantRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<LedgerAccessLevel> findActiveGrant(UUID organizationId, UUID userId, UUID ledgerId) {
        return jdbc.sql(
                        """
                        SELECT access_level
                        FROM app.ledger_access_grant
                        WHERE organization_id = :organizationId
                          AND user_id = :userId
                          AND ledger_id = :ledgerId
                          AND revoked_at IS NULL
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .param("ledgerId", ledgerId)
                .query(String.class)
                .optional()
                .map(LedgerAccessLevel::valueOf);
    }

    public void grant(
            UUID organizationId, UUID userId, UUID ledgerId, LedgerAccessLevel accessLevel, UUID grantedByUserId) {
        jdbc.sql(
                        """
                        INSERT INTO app.ledger_access_grant
                        (organization_id, user_id, ledger_id, access_level, granted_by_user_id)
                        VALUES (:organizationId, :userId, :ledgerId, :accessLevel, :grantedBy)
                        ON CONFLICT (organization_id, user_id, ledger_id) DO UPDATE
                        SET access_level = EXCLUDED.access_level,
                            revoked_at = NULL,
                            granted_by_user_id = EXCLUDED.granted_by_user_id,
                            granted_at = NOW()
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .param("ledgerId", ledgerId)
                .param("accessLevel", accessLevel.name())
                .param("grantedBy", grantedByUserId)
                .update();
    }
}