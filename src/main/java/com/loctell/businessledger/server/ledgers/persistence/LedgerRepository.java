package com.loctell.businessledger.server.ledgers.persistence;

import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class LedgerRepository {

    private final JdbcClient jdbc;

    public LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID insert(UUID organizationId, String displayName, String businessLabel, LedgerDirection direction) {
        return insert(organizationId, null, displayName, businessLabel, direction);
    }

    public UUID insert(
            UUID organizationId,
            UUID existingBusinessId,
            String displayName,
            String businessLabel,
            LedgerDirection direction) {
        UUID ledgerId = UUID.randomUUID();
        UUID businessId;
        if (existingBusinessId != null) {
            businessId = existingBusinessId;
        } else {
            String businessName =
                    businessLabel != null && !businessLabel.isBlank() ? businessLabel.trim() : displayName.trim();
            businessId = ledgerId;
            jdbc.sql(
                            """
                            INSERT INTO app.business (id, organization_id, name, status)
                            VALUES (:id, :organizationId, :name, 'ACTIVE')
                            """)
                    .param("id", ledgerId)
                    .param("organizationId", organizationId)
                    .param("name", businessName)
                    .update();
        }
        return jdbc.sql(
                        """
                        INSERT INTO app.ledger (id, organization_id, status, display_name, business_label, direction, business_id)
                        VALUES (:id, :organizationId, 'ACTIVE', :displayName, :businessLabel, :direction, :businessId)
                        RETURNING id
                        """)
                .param("id", ledgerId)
                .param("organizationId", organizationId)
                .param("displayName", displayName)
                .param("businessLabel", businessLabel)
                .param("direction", direction.name())
                .param("businessId", businessId)
                .query(UUID.class)
                .single();
    }

    /** Legacy minimal insert for tests without V8 metadata. */
    public UUID insert(UUID organizationId) {
        String name = "Ledger " + organizationId.toString().substring(0, 8);
        return insert(organizationId, name, null, LedgerDirection.RECEIVABLE);
    }

    public Optional<LedgerRow> findByOrganizationAndId(UUID organizationId, UUID ledgerId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, status, display_name, business_label, direction, business_id
                        FROM app.ledger
                        WHERE organization_id = :organizationId AND id = :ledgerId
                        """)
                .param("organizationId", organizationId)
                .param("ledgerId", ledgerId)
                .query((rs, rowNum) -> mapRow(rs))
                .optional();
    }

    public List<LedgerRow> listForOrganization(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, status, display_name, business_label, direction, business_id
                        FROM app.ledger
                        WHERE organization_id = :organizationId AND status = 'ACTIVE'
                        ORDER BY display_name ASC, id ASC
                        """)
                .param("organizationId", organizationId)
                .query((rs, rowNum) -> mapRow(rs))
                .list();
    }

    public List<LedgerRow> listVisibleToUser(UUID organizationId, UUID userId, boolean orgAdmin) {
        if (orgAdmin) {
            return listForOrganization(organizationId);
        }
        return jdbc.sql(
                        """
                        SELECT DISTINCT l.id, l.organization_id, l.status, l.display_name, l.business_label,
                               l.direction, l.business_id
                        FROM app.ledger l
                        LEFT JOIN app.ledger_access_grant g
                          ON g.organization_id = l.organization_id
                         AND g.ledger_id = l.id
                         AND g.user_id = :userId
                         AND g.revoked_at IS NULL
                        LEFT JOIN app.business_user_assignment a
                          ON a.organization_id = l.organization_id
                         AND a.business_id = l.business_id
                         AND a.user_id = :userId
                         AND a.status = 'ACTIVE'
                         AND a.revoked_at IS NULL
                        WHERE l.organization_id = :orgId
                          AND l.status = 'ACTIVE'
                          AND (
                            (a.id IS NOT NULL AND a.ledger_scope = 'ALL')
                            OR (
                              a.id IS NOT NULL
                              AND a.ledger_scope = 'SELECTED'
                              AND EXISTS (
                                SELECT 1
                                FROM app.business_assignment_ledger s
                                WHERE s.organization_id = l.organization_id
                                  AND s.business_id = l.business_id
                                  AND s.user_id = :userId
                                  AND s.ledger_id = l.id
                              )
                            )
                            OR (
                              g.id IS NOT NULL
                              AND NOT EXISTS (
                                SELECT 1
                                FROM app.business_user_assignment sel
                                WHERE sel.organization_id = l.organization_id
                                  AND sel.business_id = l.business_id
                                  AND sel.user_id = :userId
                                  AND sel.status = 'ACTIVE'
                                  AND sel.revoked_at IS NULL
                                  AND sel.ledger_scope = 'SELECTED'
                              )
                            )
                          )
                        ORDER BY l.display_name ASC, l.id ASC
                        """)
                .param("orgId", organizationId)
                .param("userId", userId)
                .query((rs, rowNum) -> mapRow(rs))
                .list();
    }

    private static LedgerRow mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new LedgerRow(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getString("status"),
                rs.getString("display_name"),
                rs.getString("business_label"),
                rs.getString("direction") == null ? null : LedgerDirection.valueOf(rs.getString("direction")),
                rs.getObject("business_id", UUID.class));
    }

    public record LedgerRow(
            UUID id,
            UUID organizationId,
            String status,
            String displayName,
            String businessLabel,
            LedgerDirection direction,
            UUID businessId) {}
}