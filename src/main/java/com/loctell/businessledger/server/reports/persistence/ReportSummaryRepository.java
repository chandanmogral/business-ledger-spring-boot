package com.loctell.businessledger.server.reports.persistence;

import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.persistence.JournalEntryRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Report aggregates computed in PostgreSQL over an explicit, already-authorized ledger id set.
 * Every query is also scoped to one organization. Amounts are integer paise.
 *
 * <p>Activity rule (mirrors the app's demo {@code countsAsActivity}): only POSTED ledger entries;
 * OPENING entries, reversed originals and reversal entries are excluded; amounts are gross
 * {@code amount_paise}. Per-business event totals additionally exclude transfers.
 */
@Repository
public class ReportSummaryRepository {

    private static final String ACTIVITY_FILTER =
            """
             AND je.status = 'POSTED'
             AND je.entry_event <> 'OPENING'
             AND je.reverses_entry_id IS NULL
             AND je.reversed_by_entry_id IS NULL
            """;

    private final JdbcClient jdbc;

    public ReportSummaryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Current outstanding balance summed by ledger direction (same rule as ledger balancePaise). */
    public DirectionTotals outstandingByDirection(UUID organizationId, List<UUID> ledgerIds) {
        if (ledgerIds.isEmpty()) {
            return new DirectionTotals(0L, 0L);
        }
        var rows =
                jdbc.sql(
                                """
                                SELECT l.direction,
                                       COALESCE(SUM(
                                """
                                        + JournalEntryRepository.OUTSTANDING_EFFECT_SQL
                                        + """
                                       ), 0) AS total
                                FROM app.journal_entry je
                                JOIN app.ledger l ON l.organization_id = je.organization_id AND l.id = je.ledger_id
                                WHERE je.organization_id = :orgId
                                  AND je.ledger_id IN (:ledgerIds)
                                  AND je.status = 'POSTED'
                                  AND l.direction IS NOT NULL
                                GROUP BY l.direction
                                """)
                        .param("orgId", organizationId)
                        .param("ledgerIds", ledgerIds)
                        .query((rs, n) -> new DirectionRow(rs.getString("direction"), exact(rs.getBigDecimal("total"))))
                        .list();
        long receivable = 0L;
        long payable = 0L;
        for (DirectionRow row : rows) {
            if ("RECEIVABLE".equals(row.direction())) {
                receivable = row.total();
            } else if ("PAYABLE".equals(row.direction())) {
                payable = row.total();
            }
        }
        return new DirectionTotals(receivable, payable);
    }

    /** Gross activity per calendar month of entry_date and ledger direction, inclusive range. */
    public List<MonthRow> monthlyActivity(UUID organizationId, List<UUID> ledgerIds, LocalDate from, LocalDate to) {
        if (ledgerIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(
                        """
                        SELECT date_trunc('month', je.entry_date)::date AS month,
                               l.direction,
                               COALESCE(SUM(je.amount_paise), 0) AS total
                        FROM app.journal_entry je
                        JOIN app.ledger l ON l.organization_id = je.organization_id AND l.id = je.ledger_id
                        WHERE je.organization_id = :orgId
                          AND je.ledger_id IN (:ledgerIds)
                          AND je.entry_date >= :fromDate AND je.entry_date <= :toDate
                          AND l.direction IS NOT NULL
                        """
                                + ACTIVITY_FILTER
                                + " GROUP BY 1, 2")
                .param("orgId", organizationId)
                .param("ledgerIds", ledgerIds)
                .param("fromDate", from)
                .param("toDate", to)
                .query(
                        (rs, n) ->
                                new MonthRow(
                                        rs.getObject("month", LocalDate.class),
                                        rs.getString("direction"),
                                        exact(rs.getBigDecimal("total"))))
                .list();
    }

    /**
     * Event totals and entry count per business for the visible ledgers, inclusive date range.
     * Businesses of visible ledgers with no activity are returned with zeros. Ledgers without a
     * business are grouped under a null business id.
     */
    public List<BusinessRow> businessTotals(UUID organizationId, List<UUID> ledgerIds, LocalDate from, LocalDate to) {
        if (ledgerIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(
                        """
                        SELECT l.business_id,
                               b.name AS business_name,
                               COUNT(je.id) AS entry_count,
                               COALESCE(SUM(je.amount_paise) FILTER (WHERE je.entry_event = 'INVOICE'), 0) AS invoice,
                               COALESCE(SUM(je.amount_paise) FILTER (WHERE je.entry_event = 'RECEIPT'), 0) AS receipt,
                               COALESCE(SUM(je.amount_paise) FILTER (WHERE je.entry_event = 'CREDIT_NOTE'), 0) AS credit_note,
                               COALESCE(SUM(je.amount_paise) FILTER (WHERE je.entry_event = 'BILL'), 0) AS bill,
                               COALESCE(SUM(je.amount_paise) FILTER (WHERE je.entry_event = 'PAYMENT'), 0) AS payment,
                               COALESCE(SUM(je.amount_paise) FILTER (WHERE je.entry_event = 'DEBIT_NOTE'), 0) AS debit_note
                        FROM app.ledger l
                        LEFT JOIN app.business b ON b.organization_id = l.organization_id AND b.id = l.business_id
                        LEFT JOIN app.journal_entry je
                          ON je.organization_id = l.organization_id
                         AND je.ledger_id = l.id
                         AND je.entry_date >= :fromDate AND je.entry_date <= :toDate
                         AND je.entry_event NOT IN ('TRANSFER_IN', 'TRANSFER_OUT')
                        """
                                + ACTIVITY_FILTER
                                + """
                        WHERE l.organization_id = :orgId
                          AND l.id IN (:ledgerIds)
                        GROUP BY l.business_id, b.name
                        ORDER BY b.name NULLS LAST, l.business_id
                        """)
                .param("orgId", organizationId)
                .param("ledgerIds", ledgerIds)
                .param("fromDate", from)
                .param("toDate", to)
                .query(
                        (rs, n) ->
                                new BusinessRow(
                                        rs.getObject("business_id", UUID.class),
                                        rs.getString("business_name"),
                                        rs.getInt("entry_count"),
                                        exact(rs.getBigDecimal("invoice")),
                                        exact(rs.getBigDecimal("receipt")),
                                        exact(rs.getBigDecimal("credit_note")),
                                        exact(rs.getBigDecimal("bill")),
                                        exact(rs.getBigDecimal("payment")),
                                        exact(rs.getBigDecimal("debit_note"))))
                .list();
    }

    private static long exact(BigDecimal value) {
        if (value == null) {
            return 0L;
        }
        try {
            return value.longValueExact();
        } catch (ArithmeticException ex) {
            throw LedgerValidationException.badRequest("Report total exceeds supported signed 64-bit aggregate range");
        }
    }

    private record DirectionRow(String direction, long total) {}

    public record DirectionTotals(long receivablePaise, long payablePaise) {}

    public record MonthRow(LocalDate month, String direction, long totalPaise) {}

    public record BusinessRow(
            UUID businessId,
            String businessName,
            int entryCount,
            long invoicePaise,
            long receiptPaise,
            long creditNotePaise,
            long billPaise,
            long paymentPaise,
            long debitNotePaise) {}
}
