package com.loctell.businessledger.server.ledgers.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class LedgerRepository {

    private final JdbcClient jdbc;

    public LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID insert(UUID organizationId) {
        return jdbc.sql(
                        """
                        INSERT INTO app.ledger (organization_id, status) VALUES (:organizationId, 'ACTIVE')
                        RETURNING id
                        """)
                .param("organizationId", organizationId)
                .query(UUID.class)
                .single();
    }

    public Optional<LedgerRow> findByOrganizationAndId(UUID organizationId, UUID ledgerId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, status
                        FROM app.ledger
                        WHERE organization_id = :organizationId AND id = :ledgerId
                        """)
                .param("organizationId", organizationId)
                .param("ledgerId", ledgerId)
                .query((rs, rowNum) -> new LedgerRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("organization_id", UUID.class),
                        rs.getString("status")))
                .optional();
    }

    public record LedgerRow(UUID id, UUID organizationId, String status) {}
}