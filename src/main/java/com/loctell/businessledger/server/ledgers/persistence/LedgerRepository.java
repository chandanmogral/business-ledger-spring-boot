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
        return jdbc.sql(
                        """
                        INSERT INTO app.ledger (organization_id, status, display_name, business_label, direction)
                        VALUES (:organizationId, 'ACTIVE', :displayName, :businessLabel, :direction)
                        RETURNING id
                        """)
                .param("organizationId", organizationId)
                .param("displayName", displayName)
                .param("businessLabel", businessLabel)
                .param("direction", direction.name())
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
                        SELECT id, organization_id, status, display_name, business_label, direction
                        FROM app.ledger
                        WHERE organization_id = :organizationId AND id = :ledgerId
                        """)
                .param("organizationId", organizationId)
                .param("ledgerId", ledgerId)
                .query((rs, rowNum) -> new LedgerRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("organization_id", UUID.class),
                        rs.getString("status"),
                        rs.getString("display_name"),
                        rs.getString("business_label"),
                        rs.getString("direction") == null
                                ? null
                                : LedgerDirection.valueOf(rs.getString("direction"))))
                .optional();
    }

    public List<LedgerRow> listForOrganization(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, status, display_name, business_label, direction
                        FROM app.ledger
                        WHERE organization_id = :organizationId AND status = 'ACTIVE'
                        ORDER BY display_name ASC, id ASC
                        """)
                .param("organizationId", organizationId)
                .query((rs, rowNum) -> new LedgerRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("organization_id", UUID.class),
                        rs.getString("status"),
                        rs.getString("display_name"),
                        rs.getString("business_label"),
                        rs.getString("direction") == null
                                ? null
                                : LedgerDirection.valueOf(rs.getString("direction"))))
                .list();
    }

    public List<LedgerRow> listVisibleToUser(UUID organizationId, UUID userId, boolean orgAdmin) {
        if (orgAdmin) {
            return listForOrganization(organizationId);
        }
        return jdbc.sql(
                        """
                        SELECT l.id, l.organization_id, l.status, l.display_name, l.business_label, l.direction
                        FROM app.ledger l
                        JOIN app.ledger_access_grant g
                          ON g.organization_id = l.organization_id AND g.ledger_id = l.id
                        WHERE l.organization_id = :orgId AND g.user_id = :userId AND l.status = 'ACTIVE'
                        ORDER BY l.display_name ASC, l.id ASC
                        """)
                .param("orgId", organizationId)
                .param("userId", userId)
                .query((rs, rowNum) -> new LedgerRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("organization_id", UUID.class),
                        rs.getString("status"),
                        rs.getString("display_name"),
                        rs.getString("business_label"),
                        rs.getString("direction") == null
                                ? null
                                : LedgerDirection.valueOf(rs.getString("direction"))))
                .list();
    }

    public record LedgerRow(
            UUID id,
            UUID organizationId,
            String status,
            String displayName,
            String businessLabel,
            LedgerDirection direction) {}
}