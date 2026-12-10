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

    /** Locks the transfer row for the rest of the transaction so two reversals cannot interleave. */
    public Optional<TransferRow> lockById(UUID organizationId, UUID transferId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, source_ledger_id, destination_ledger_id,
                               amount_paise, outbound_entry_id, inbound_entry_id
                        FROM app.ledger_transfer
                        WHERE organization_id = :orgId AND id = :id
                        FOR UPDATE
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

    public UUID insertReversal(
            UUID organizationId,
            UUID transferId,
            UUID outboundReversalEntryId,
            UUID inboundReversalEntryId,
            String reason,
            UUID reversedByUserId) {
        return jdbc.sql(
                        """
                        INSERT INTO app.ledger_transfer_reversal
                        (organization_id, transfer_id, outbound_reversal_entry_id, inbound_reversal_entry_id,
                         reason, reversed_by_user_id)
                        VALUES (:orgId, :transferId, :outId, :inId, :reason, :userId)
                        RETURNING id
                        """)
                .param("orgId", organizationId)
                .param("transferId", transferId)
                .param("outId", outboundReversalEntryId)
                .param("inId", inboundReversalEntryId)
                .param("reason", reason)
                .param("userId", reversedByUserId)
                .query(UUID.class)
                .single();
    }

    public Optional<TransferReversalRow> findReversalByTransfer(UUID organizationId, UUID transferId) {
        return findReversal(organizationId, "transfer_id", transferId);
    }

    public Optional<TransferReversalRow> findReversalByOutboundEntry(UUID organizationId, UUID outboundReversalEntryId) {
        return findReversal(organizationId, "outbound_reversal_entry_id", outboundReversalEntryId);
    }

    private Optional<TransferReversalRow> findReversal(UUID organizationId, String column, UUID value) {
        // column is one of two fixed identifiers chosen above, never caller input.
        return jdbc.sql(
                        """
                        SELECT id, organization_id, transfer_id, outbound_reversal_entry_id,
                               inbound_reversal_entry_id, reason, reversed_by_user_id, created_at
                        FROM app.ledger_transfer_reversal
                        WHERE organization_id = :orgId AND %s = :value
                        """
                                .formatted(column))
                .param("orgId", organizationId)
                .param("value", value)
                .query(
                        (rs, n) ->
                                new TransferReversalRow(
                                        rs.getObject("id", UUID.class),
                                        rs.getObject("organization_id", UUID.class),
                                        rs.getObject("transfer_id", UUID.class),
                                        rs.getObject("outbound_reversal_entry_id", UUID.class),
                                        rs.getObject("inbound_reversal_entry_id", UUID.class),
                                        rs.getString("reason"),
                                        rs.getObject("reversed_by_user_id", UUID.class),
                                        rs.getTimestamp("created_at").toInstant()))
                .optional();
    }

    public record TransferReversalRow(
            UUID id,
            UUID organizationId,
            UUID transferId,
            UUID outboundReversalEntryId,
            UUID inboundReversalEntryId,
            String reason,
            UUID reversedByUserId,
            java.time.Instant createdAt) {}

    public record TransferRow(
            UUID id,
            UUID organizationId,
            UUID sourceLedgerId,
            UUID destinationLedgerId,
            long amountPaise,
            UUID outboundEntryId,
            UUID inboundEntryId) {}
}