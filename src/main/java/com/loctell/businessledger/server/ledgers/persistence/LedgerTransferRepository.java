package com.loctell.businessledger.server.ledgers.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class LedgerTransferRepository {

    private final JdbcClient jdbc;

    public LedgerTransferRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID insert(
            UUID organizationId,
            UUID sourceLedgerId,
            UUID destinationLedgerId,
            long amountPaise,
            UUID outboundEntryId,
            UUID inboundEntryId) {
        return jdbc.sql(
                        """
                        INSERT INTO app.ledger_transfer
                        (organization_id, source_ledger_id, destination_ledger_id, amount_paise,
                         outbound_entry_id, inbound_entry_id)
                        VALUES (:orgId, :source, :dest, :amount, :outId, :inId)
                        RETURNING id
                        """)
                .param("orgId", organizationId)
                .param("source", sourceLedgerId)
                .param("dest", destinationLedgerId)
                .param("amount", amountPaise)
                .param("outId", outboundEntryId)
                .param("inId", inboundEntryId)
                .query(UUID.class)
                .single();
    }

    public Optional<TransferRow> findById(UUID organizationId, UUID transferId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, source_ledger_id, destination_ledger_id,
                               amount_paise, outbound_entry_id, inbound_entry_id
                        FROM app.ledger_transfer
                        WHERE organization_id = :orgId AND id = :id
                        """)
                .param("orgId", organizationId)
                .param("id", transferId)
                .query(
                        (rs, n) ->
                                new TransferRow(
                                        rs.getObject("id", UUID.class),
                                        rs.getObject("organization_id", UUID.class),
                                        rs.getObject("source_ledger_id", UUID.class),
                                        rs.getObject("destination_ledger_id", UUID.class),
                                        rs.getLong("amount_paise"),
                                        rs.getObject("outbound_entry_id", UUID.class),
                                        rs.getObject("inbound_entry_id", UUID.class)))
                .optional();
    }

    public record TransferRow(
            UUID id,
            UUID organizationId,
            UUID sourceLedgerId,
            UUID destinationLedgerId,
            long amountPaise,
            UUID outboundEntryId,
            UUID inboundEntryId) {}
}