package com.loctell.businessledger.server.ledger.persistence;

import com.loctell.businessledger.server.ledger.domain.JournalEntry;
import com.loctell.businessledger.server.ledger.domain.JournalEntryLine;
import com.loctell.businessledger.server.ledger.domain.JournalEntryStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JournalEntryRepository {

    /** Columns loaded by {@link #mapEntry} for posted-entry search/list queries. */
    private static final String JOURNAL_ENTRY_MAP_SELECT_COLUMNS =
            """
            id, organization_id, status, entry_date, description, reference, idempotency_key,
                   created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                   reversed_by_entry_id, created_at, updated_at,
                   ledger_id, entry_event, transfer_id, amount_paise
            """;

    private final JdbcClient jdbc;

    public JournalEntryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public JournalEntry insertDraft(
            UUID organizationId,
            LocalDate entryDate,
            String description,
            String reference,
            UUID createdBy,
            UUID reversesEntryId) {
        return jdbc.sql(
                        """
                        INSERT INTO app.journal_entry
                        (organization_id, status, entry_date, description, reference,
                         created_by_user_id, reverses_entry_id)
                        VALUES (:orgId, 'DRAFT', :entryDate, :description, :reference, :createdBy, :reverses)
                        RETURNING id, organization_id, status, entry_date, description, reference, idempotency_key,
                                  created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                                  reversed_by_entry_id, created_at, updated_at,
                                  ledger_id, entry_event, transfer_id, amount_paise
                        """)
                .param("orgId", organizationId)
                .param("entryDate", entryDate)
                .param("description", description)
                .param("reference", reference)
                .param("createdBy", createdBy)
                .param("reverses", reversesEntryId)
                .query(this::mapEntry)
                .single();
    }

    public JournalEntry insertLedgerPosted(
            UUID organizationId,
            UUID ledgerId,
            String entryEvent,
            Long amountPaise,
            UUID transferId,
            LocalDate entryDate,
            String description,
            String reference,
            UUID createdBy,
            UUID postedBy,
            Instant postedAt) {
        return jdbc.sql(
                        """
                        INSERT INTO app.journal_entry
                        (organization_id, status, entry_date, description, reference,
                         created_by_user_id, posted_at, posted_by_user_id,
                         ledger_id, entry_event, amount_paise, transfer_id)
                        VALUES (:orgId, 'POSTED', :entryDate, :description, :reference, :createdBy,
                                :postedAt, :postedBy, :ledgerId, :event, :amountPaise, :transferId)
                        RETURNING id, organization_id, status, entry_date, description, reference, idempotency_key,
                                  created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                                  reversed_by_entry_id, created_at, updated_at,
                                  ledger_id, entry_event, transfer_id, amount_paise
                        """)
                .param("orgId", organizationId)
                .param("entryDate", entryDate)
                .param("description", description)
                .param("reference", reference)
                .param("createdBy", createdBy)
                .param("postedAt", Timestamp.from(postedAt))
                .param("postedBy", postedBy)
                .param("ledgerId", ledgerId)
                .param("event", entryEvent)
                .param("amountPaise", amountPaise)
                .param("transferId", transferId)
                .query(this::mapEntry)
                .single();
    }

    public void updateTransferId(UUID organizationId, UUID entryId, UUID transferId) {
        jdbc.sql(
                        """
                        UPDATE app.journal_entry SET transfer_id = :transferId, updated_at = NOW()
                        WHERE organization_id = :orgId AND id = :id
                        """)
                .param("transferId", transferId)
                .param("orgId", organizationId)
                .param("id", entryId)
                .update();
    }

    public List<JournalEntry> listPostedByLedger(UUID organizationId, UUID ledgerId, int limit, int offset) {
        return listPostedByLedger(organizationId, ledgerId, null, null, null, limit, offset);
    }

    public List<JournalEntry> listPostedByLedger(
            UUID organizationId,
            UUID ledgerId,
            LocalDate fromDate,
            LocalDate toDate,
            String entryEvent,
            int limit,
            int offset) {
        var sql =
                new StringBuilder(
                        """
                        SELECT id, organization_id, status, entry_date, description, reference, idempotency_key,
                               created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                               reversed_by_entry_id, created_at, updated_at,
                               ledger_id, entry_event, transfer_id, amount_paise
                        FROM app.journal_entry
                        WHERE organization_id = :orgId AND ledger_id = :ledgerId AND status = 'POSTED'
                        """);
        if (fromDate != null) {
            sql.append(" AND entry_date >= :fromDate");
        }
        if (toDate != null) {
            sql.append(" AND entry_date <= :toDate");
        }
        if (entryEvent != null && !entryEvent.isBlank()) {
            sql.append(" AND entry_event = :entryEvent");
        }
        sql.append(" ORDER BY entry_date DESC, created_at DESC, id DESC LIMIT :limit OFFSET :offset");
        var query = jdbc.sql(sql.toString()).param("orgId", organizationId).param("ledgerId", ledgerId);
        if (fromDate != null) {
            query = query.param("fromDate", fromDate);
        }
        if (toDate != null) {
            query = query.param("toDate", toDate);
        }
        if (entryEvent != null && !entryEvent.isBlank()) {
            query = query.param("entryEvent", entryEvent.trim());
        }
        return query.param("limit", limit).param("offset", offset).query(this::mapEntry).list();
    }

    public Optional<JournalEntry> findPostedByLedgerAndId(UUID organizationId, UUID ledgerId, UUID entryId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, status, entry_date, description, reference, idempotency_key,
                               created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                               reversed_by_entry_id, created_at, updated_at,
                               ledger_id, entry_event, transfer_id, amount_paise
                        FROM app.journal_entry
                        WHERE organization_id = :orgId AND ledger_id = :ledgerId AND id = :entryId AND status = 'POSTED'
                        """)
                .param("orgId", organizationId)
                .param("ledgerId", ledgerId)
                .param("entryId", entryId)
                .query(this::mapEntry)
                .optional();
    }

    public JournalEntry insertLedgerReversalPosted(
            UUID organizationId,
            UUID ledgerId,
            Long amountPaise,
            String entryEvent,
            LocalDate entryDate,
            String description,
            String reference,
            String reversalReason,
            UUID createdBy,
            UUID postedBy,
            UUID reversesEntryId,
            Instant postedAt) {
        return jdbc.sql(
                        """
                        INSERT INTO app.journal_entry
                        (organization_id, status, entry_date, description, reference, reversal_reason,
                         created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                         ledger_id, entry_event, amount_paise)
                        VALUES (:orgId, 'POSTED', :entryDate, :description, :reference, :reversalReason, :createdBy,
                                :postedAt, :postedBy, :reverses, :ledgerId, :event, :amountPaise)
                        RETURNING id, organization_id, status, entry_date, description, reference, idempotency_key,
                                  created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                                  reversed_by_entry_id, created_at, updated_at,
                                  ledger_id, entry_event, transfer_id, amount_paise
                        """)
                .param("orgId", organizationId)
                .param("entryDate", entryDate)
                .param("description", description)
                .param("reference", reference)
                .param("reversalReason", reversalReason)
                .param("createdBy", createdBy)
                .param("postedAt", Timestamp.from(postedAt))
                .param("postedBy", postedBy)
                .param("reverses", reversesEntryId)
                .param("ledgerId", ledgerId)
                .param("event", entryEvent)
                .param("amountPaise", amountPaise)
                .query(this::mapEntry)
                .single();
    }

    public int countPostedByLedgerInRange(
            UUID organizationId,
            UUID ledgerId,
            LocalDate fromDate,
            LocalDate toDate,
            String entryEvent) {
        var sql =
                new StringBuilder(
                        """
                        SELECT COUNT(*) FROM app.journal_entry
                        WHERE organization_id = :orgId AND ledger_id = :ledgerId AND status = 'POSTED'
                          AND entry_date >= :fromDate AND entry_date <= :toDate
                        """);
        if (entryEvent != null) {
            sql.append(" AND entry_event = :event");
        }
        var query =
                jdbc.sql(sql.toString())
                        .param("orgId", organizationId)
                        .param("ledgerId", ledgerId)
                        .param("fromDate", fromDate)
                        .param("toDate", toDate);
        if (entryEvent != null) {
            query = query.param("event", entryEvent);
        }
        Integer count = query.query(Integer.class).single();
        return count == null ? 0 : count;
    }

    public List<JournalEntry> searchPostedInLedgers(
            UUID organizationId,
            List<UUID> ledgerIds,
            LocalDate fromDate,
            LocalDate toDate,
            UUID ledgerFilter,
            String entryEvent,
            String textPattern,
            int limit,
            int offset) {
        if (ledgerIds.isEmpty()) {
            return List.of();
        }
        var sql = new StringBuilder();
        appendSearchPostedInLedgersQueryPrefix(sql, false);
        appendSearchPostedPredicates(sql, fromDate, toDate, ledgerFilter, entryEvent, textPattern);
        sql.append(" ORDER BY entry_date DESC, created_at DESC, id DESC LIMIT :limit OFFSET :offset");
        return bindSearchPostedParams(
                        jdbc.sql(sql.toString()).param("orgId", organizationId).param("ledgerIds", ledgerIds),
                        fromDate,
                        toDate,
                        ledgerFilter,
                        entryEvent,
                        textPattern)
                .param("limit", limit)
                .param("offset", offset)
                .query(this::mapEntry)
                .list();
    }

    /**
     * {@code EXPLAIN} for the same SELECT projection, predicates, ordering, and pagination as
     * {@link #searchPostedInLedgers}.
     */
    public List<String> explainSearchPostedInLedgers(
            UUID organizationId,
            List<UUID> ledgerIds,
            LocalDate fromDate,
            LocalDate toDate,
            UUID ledgerFilter,
            String entryEvent,
            String textPattern,
            int limit,
            int offset) {
        if (ledgerIds.isEmpty()) {
            return List.of();
        }
        var sql = new StringBuilder();
        appendSearchPostedInLedgersQueryPrefix(sql, true);
        appendSearchPostedPredicates(sql, fromDate, toDate, ledgerFilter, entryEvent, textPattern);
        sql.append(" ORDER BY entry_date DESC, created_at DESC, id DESC LIMIT :limit OFFSET :offset");
        return bindSearchPostedParams(
                        jdbc.sql(sql.toString()).param("orgId", organizationId).param("ledgerIds", ledgerIds),
                        fromDate,
                        toDate,
                        ledgerFilter,
                        entryEvent,
                        textPattern)
                .param("limit", limit)
                .param("offset", offset)
                .query(String.class)
                .list();
    }

    public List<JournalEntry> searchPostedInLedgersKeyset(
            UUID organizationId,
            List<UUID> ledgerIds,
            LocalDate fromDate,
            LocalDate toDate,
            UUID ledgerFilter,
            String entryEvent,
            String textPattern,
            LocalDate cursorEntryDate,
            UUID cursorEntryId,
            int limit) {
        if (ledgerIds.isEmpty()) {
            return List.of();
        }
        var sql = new StringBuilder();
        appendSearchPostedInLedgersQueryPrefix(sql, false);
        if (fromDate != null) {
            sql.append(" AND entry_date >= :fromDate");
        }
        if (toDate != null) {
            sql.append(" AND entry_date <= :toDate");
        }
        if (ledgerFilter != null) {
            sql.append(" AND ledger_id = :ledgerId");
        }
        if (entryEvent != null && !entryEvent.isBlank()) {
            sql.append(" AND entry_event = :entryEvent");
        }
        if (textPattern != null) {
            sql.append(
                    " AND (reference ILIKE :textPattern ESCAPE '\\' OR description ILIKE :textPattern ESCAPE '\\')");
        }
        if (cursorEntryDate != null && cursorEntryId != null) {
            sql.append(
                    " AND (entry_date < :cursorDate OR (entry_date = :cursorDate AND id < :cursorId))");
        }
        sql.append(" ORDER BY entry_date DESC, id DESC LIMIT :limit");
        var query =
                jdbc.sql(sql.toString()).param("orgId", organizationId).param("ledgerIds", ledgerIds);
        if (fromDate != null) {
            query = query.param("fromDate", fromDate);
        }
        if (toDate != null) {
            query = query.param("toDate", toDate);
        }
        if (ledgerFilter != null) {
            query = query.param("ledgerId", ledgerFilter);
        }
        if (entryEvent != null && !entryEvent.isBlank()) {
            query = query.param("entryEvent", entryEvent.trim());
        }
        if (textPattern != null) {
            query = query.param("textPattern", textPattern);
        }
        if (cursorEntryDate != null && cursorEntryId != null) {
            query = query.param("cursorDate", cursorEntryDate).param("cursorId", cursorEntryId);
        }
        return query.param("limit", limit).query(this::mapEntry).list();
    }

    public int countSearchPostedInLedgers(
            UUID organizationId,
            List<UUID> ledgerIds,
            LocalDate fromDate,
            LocalDate toDate,
            UUID ledgerFilter,
            String entryEvent,
            String textPattern) {
        if (ledgerIds.isEmpty()) {
            return 0;
        }
        var sql =
                new StringBuilder(
                        """
                        SELECT COUNT(*) FROM app.journal_entry
                        WHERE organization_id = :orgId AND status = 'POSTED'
                          AND ledger_id IS NOT NULL
                          AND ledger_id IN (:ledgerIds)
                        """);
        appendSearchPostedPredicates(sql, fromDate, toDate, ledgerFilter, entryEvent, textPattern);
        Integer count =
                bindSearchPostedParams(
                                jdbc.sql(sql.toString()).param("orgId", organizationId).param("ledgerIds", ledgerIds),
                                fromDate,
                                toDate,
                                ledgerFilter,
                                entryEvent,
                                textPattern)
                        .query(Integer.class)
                        .single();
        return count == null ? 0 : count;
    }

    private static void appendSearchPostedInLedgersQueryPrefix(StringBuilder sql, boolean explain) {
        if (explain) {
            sql.append("EXPLAIN (FORMAT TEXT)\n");
        }
        sql.append("SELECT ")
                .append(JOURNAL_ENTRY_MAP_SELECT_COLUMNS)
                .append(
                        """
                        
                        FROM app.journal_entry
                        WHERE organization_id = :orgId AND status = 'POSTED'
                          AND ledger_id IS NOT NULL
                          AND ledger_id IN (:ledgerIds)
                        """);
    }

    private static void appendSearchPostedPredicates(
            StringBuilder sql,
            LocalDate fromDate,
            LocalDate toDate,
            UUID ledgerFilter,
            String entryEvent,
            String textPattern) {
        if (fromDate != null) {
            sql.append(" AND entry_date >= :fromDate");
        }
        if (toDate != null) {
            sql.append(" AND entry_date <= :toDate");
        }
        if (ledgerFilter != null) {
            sql.append(" AND ledger_id = :ledgerId");
        }
        if (entryEvent != null && !entryEvent.isBlank()) {
            sql.append(" AND entry_event = :entryEvent");
        }
        if (textPattern != null) {
            sql.append(
                    " AND (reference ILIKE :textPattern ESCAPE '\\' OR description ILIKE :textPattern ESCAPE '\\')");
        }
    }

    private JdbcClient.StatementSpec bindSearchPostedParams(
            JdbcClient.StatementSpec query,
            LocalDate fromDate,
            LocalDate toDate,
            UUID ledgerFilter,
            String entryEvent,
            String textPattern) {
        if (fromDate != null) {
            query = query.param("fromDate", fromDate);
        }
        if (toDate != null) {
            query = query.param("toDate", toDate);
        }
        if (ledgerFilter != null) {
            query = query.param("ledgerId", ledgerFilter);
        }
        if (entryEvent != null && !entryEvent.isBlank()) {
            query = query.param("entryEvent", entryEvent.trim());
        }
        if (textPattern != null) {
            query = query.param("textPattern", textPattern);
        }
        return query;
    }

    public long netPaiseOnPrimaryAccountInRange(
            UUID organizationId,
            UUID primaryAccountId,
            UUID ledgerId,
            LedgerDirectionSign sign,
            LocalDate fromDate,
            LocalDate toDate,
            String entryEvent) {
        String expr =
                switch (sign) {
                    case RECEIVABLE -> "COALESCE(SUM(jel.debit_paise - jel.credit_paise), 0)";
                    case PAYABLE -> "COALESCE(SUM(jel.credit_paise - jel.debit_paise), 0)";
                };
        var sql =
                new StringBuilder(
                        """
                        SELECT %s
                        FROM app.journal_entry je
                        JOIN app.journal_entry_line jel
                          ON jel.organization_id = je.organization_id AND jel.journal_entry_id = je.id
                        WHERE je.organization_id = :orgId
                          AND je.ledger_id = :ledgerId
                          AND je.status = 'POSTED'
                          AND jel.account_id = :accountId
                          AND je.entry_date >= :fromDate AND je.entry_date <= :toDate
                        """
                                .formatted(expr));
        if (entryEvent != null) {
            sql.append(" AND je.entry_event = :event");
        }
        var query =
                jdbc.sql(sql.toString())
                        .param("orgId", organizationId)
                        .param("ledgerId", ledgerId)
                        .param("accountId", primaryAccountId)
                        .param("fromDate", fromDate)
                        .param("toDate", toDate);
        if (entryEvent != null) {
            query = query.param("event", entryEvent);
        }
        Long sum = query.query(Long.class).single();
        return sum == null ? 0L : sum;
    }

    /**
     * Money still on the ledger. Increases: opening, invoice, bill, transfer in.
     * Decreases: receipt, credit note, payment, debit note, transfer out.
     * A reversal row flips that effect.
     */
    public long outstandingPaise(UUID organizationId, UUID ledgerId) {
        return outstandingPaise(organizationId, ledgerId, null, null, null);
    }

    /**
     * Signed effect of one posted ledger entry {@code je} on its ledger's outstanding balance.
     * Shared with report aggregates so balances and report totals cannot drift apart.
     */
    public static final String OUTSTANDING_EFFECT_SQL =
            """
            (CASE WHEN je.reverses_entry_id IS NOT NULL THEN -1 ELSE 1 END)
                          * (CASE je.entry_event
                              WHEN 'OPENING' THEN COALESCE(je.amount_paise, 0)
                              WHEN 'INVOICE' THEN COALESCE(je.amount_paise, 0)
                              WHEN 'BILL' THEN COALESCE(je.amount_paise, 0)
                              WHEN 'TRANSFER_IN' THEN COALESCE(je.amount_paise, 0)
                              WHEN 'RECEIPT' THEN -COALESCE(je.amount_paise, 0)
                              WHEN 'CREDIT_NOTE' THEN -COALESCE(je.amount_paise, 0)
                              WHEN 'PAYMENT' THEN -COALESCE(je.amount_paise, 0)
                              WHEN 'DEBIT_NOTE' THEN -COALESCE(je.amount_paise, 0)
                              WHEN 'TRANSFER_OUT' THEN -COALESCE(je.amount_paise, 0)
                              ELSE 0 END)
            """;

    public long outstandingPaise(
            UUID organizationId, UUID ledgerId, LocalDate fromDate, LocalDate toDate, String entryEvent) {
        StringBuilder sql =
                new StringBuilder(
                        """
                        SELECT COALESCE(SUM(
                        """
                                + OUTSTANDING_EFFECT_SQL
                                + """
                        ), 0)
                        FROM app.journal_entry je
                        WHERE je.organization_id = :orgId
                          AND je.ledger_id = :ledgerId
                          AND je.status = 'POSTED'
                        """);
        if (fromDate != null && toDate != null) {
            sql.append(" AND je.entry_date >= :fromDate AND je.entry_date <= :toDate");
        }
        if (entryEvent != null) {
            sql.append(" AND je.entry_event = :event");
        }
        var query = jdbc.sql(sql.toString()).param("orgId", organizationId).param("ledgerId", ledgerId);
        if (fromDate != null && toDate != null) {
            query = query.param("fromDate", fromDate).param("toDate", toDate);
        }
        if (entryEvent != null) {
            query = query.param("event", entryEvent);
        }
        Long sum = query.query(Long.class).single();
        return sum == null ? 0L : sum;
    }

    public long netPaiseOnPrimaryAccount(
            UUID organizationId, UUID primaryAccountId, UUID ledgerId, LedgerDirectionSign sign) {
        String expr =
                switch (sign) {
                    case RECEIVABLE -> "COALESCE(SUM(jel.debit_paise - jel.credit_paise), 0)";
                    case PAYABLE -> "COALESCE(SUM(jel.credit_paise - jel.debit_paise), 0)";
                };
        Long sum =
                jdbc.sql(
                                """
                                SELECT %s
                                FROM app.journal_entry je
                                JOIN app.journal_entry_line jel
                                  ON jel.organization_id = je.organization_id AND jel.journal_entry_id = je.id
                                WHERE je.organization_id = :orgId
                                  AND je.ledger_id = :ledgerId
                                  AND je.status = 'POSTED'
                                  AND jel.account_id = :accountId
                                """
                                        .formatted(expr))
                        .param("orgId", organizationId)
                        .param("ledgerId", ledgerId)
                        .param("accountId", primaryAccountId)
                        .query(Long.class)
                        .single();
        return sum == null ? 0L : sum;
    }

    public enum LedgerDirectionSign {
        RECEIVABLE,
        PAYABLE
    }

    public JournalEntry insertPosted(
            UUID organizationId,
            LocalDate entryDate,
            String description,
            String reference,
            String reversalReason,
            UUID createdBy,
            UUID postedBy,
            UUID reversesEntryId,
            Instant postedAt) {
        return jdbc.sql(
                        """
                        INSERT INTO app.journal_entry
                        (organization_id, status, entry_date, description, reference, reversal_reason,
                         created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id)
                        VALUES (:orgId, 'POSTED', :entryDate, :description, :reference, :reversalReason, :createdBy,
                                :postedAt, :postedBy, :reverses)
                        RETURNING id, organization_id, status, entry_date, description, reference, idempotency_key,
                                  created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                                  reversed_by_entry_id, created_at, updated_at,
                                  ledger_id, entry_event, transfer_id, amount_paise
                        """)
                .param("orgId", organizationId)
                .param("entryDate", entryDate)
                .param("description", description)
                .param("reference", reference)
                .param("reversalReason", reversalReason)
                .param("createdBy", createdBy)
                .param("postedAt", Timestamp.from(postedAt))
                .param("postedBy", postedBy)
                .param("reverses", reversesEntryId)
                .query(this::mapEntry)
                .single();
    }

    public Optional<JournalEntry> findByOrganizationAndId(UUID organizationId, UUID entryId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, status, entry_date, description, reference, idempotency_key,
                               created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                               reversed_by_entry_id, created_at, updated_at,
                               ledger_id, entry_event, transfer_id, amount_paise
                        FROM app.journal_entry
                        WHERE organization_id = :orgId AND id = :id
                        """)
                .param("orgId", organizationId)
                .param("id", entryId)
                .query(this::mapEntry)
                .optional();
    }

    public List<JournalEntry> listByOrganization(
            UUID organizationId, JournalEntryStatus status, int limit, int offset) {
        var query =
                jdbc.sql(
                        """
                        SELECT id, organization_id, status, entry_date, description, reference, idempotency_key,
                               created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                               reversed_by_entry_id, created_at, updated_at,
                               ledger_id, entry_event, transfer_id, amount_paise
                        FROM app.journal_entry
                        WHERE organization_id = :orgId
                        """
                                + (status == null ? "" : " AND status = :status")
                                + " ORDER BY entry_date DESC, created_at DESC, id DESC LIMIT :limit OFFSET :offset");
        query = query.param("orgId", organizationId).param("limit", limit).param("offset", offset);
        if (status != null) {
            query = query.param("status", status.name());
        }
        return query.query(this::mapEntry).list();
    }

    public int updateDraftHeader(
            UUID organizationId,
            UUID entryId,
            LocalDate entryDate,
            String description,
            String reference) {
        return jdbc.sql(
                        """
                        UPDATE app.journal_entry
                        SET entry_date = :entryDate, description = :description, reference = :reference,
                            updated_at = NOW()
                        WHERE organization_id = :orgId AND id = :id AND status = 'DRAFT'
                        """)
                .param("entryDate", entryDate)
                .param("description", description)
                .param("reference", reference)
                .param("orgId", organizationId)
                .param("id", entryId)
                .update();
    }

    public Optional<JournalEntry> markPosted(UUID organizationId, UUID entryId, UUID postedBy, Instant postedAt) {
        return jdbc.sql(
                        """
                        UPDATE app.journal_entry
                        SET status = 'POSTED', posted_at = :postedAt, posted_by_user_id = :postedBy, updated_at = NOW()
                        WHERE organization_id = :orgId AND id = :id AND status = 'DRAFT'
                        RETURNING id, organization_id, status, entry_date, description, reference, idempotency_key,
                                  created_by_user_id, posted_at, posted_by_user_id, reverses_entry_id,
                                  reversed_by_entry_id, created_at, updated_at,
                                  ledger_id, entry_event, transfer_id, amount_paise
                        """)
                .param("postedAt", Timestamp.from(postedAt))
                .param("postedBy", postedBy)
                .param("orgId", organizationId)
                .param("id", entryId)
                .query(this::mapEntry)
                .optional();
    }

    public boolean linkReversalOnOriginal(UUID organizationId, UUID originalEntryId, UUID reversalEntryId) {
        int updated =
                jdbc.sql(
                                """
                                UPDATE app.journal_entry
                                SET reversed_by_entry_id = :reversalId, updated_at = NOW()
                                WHERE organization_id = :orgId AND id = :originalId AND status = 'POSTED'
                                  AND reversed_by_entry_id IS NULL
                                """)
                        .param("reversalId", reversalEntryId)
                        .param("orgId", organizationId)
                        .param("originalId", originalEntryId)
                        .update();
        return updated == 1;
    }

    public void deleteLines(UUID journalEntryId) {
        jdbc.sql("DELETE FROM app.journal_entry_line WHERE journal_entry_id = :id")
                .param("id", journalEntryId)
                .update();
    }

    public void insertLines(UUID organizationId, UUID journalEntryId, List<JournalEntryLine> lines) {
        for (JournalEntryLine line : lines) {
            jdbc.sql(
                            """
                            INSERT INTO app.journal_entry_line
                            (organization_id, journal_entry_id, line_number, account_id,
                             debit_amount, credit_amount, debit_paise, credit_paise)
                            VALUES (:orgId, :entryId, :lineNo, :accountId, :debit, :credit, :debitPaise, :creditPaise)
                            """)
                    .param("orgId", organizationId)
                    .param("entryId", journalEntryId)
                    .param("lineNo", line.lineNumber())
                    .param("accountId", line.accountId())
                    .param("debit", line.debitAmount())
                    .param("credit", line.creditAmount())
                    .param("debitPaise", line.debitPaise())
                    .param("creditPaise", line.creditPaise())
                    .update();
        }
    }

    public List<JournalEntryLine> findLinesByEntryId(UUID journalEntryId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, journal_entry_id, line_number, account_id,
                               debit_amount, credit_amount, debit_paise, credit_paise, created_at
                        FROM app.journal_entry_line
                        WHERE journal_entry_id = :entryId
                        ORDER BY line_number ASC
                        """)
                .param("entryId", journalEntryId)
                .query(this::mapLine)
                .list();
    }

    public Map<UUID, List<JournalEntryLine>> findLinesByEntryIds(List<UUID> entryIds) {
        if (entryIds.isEmpty()) {
            return Map.of();
        }
        List<JournalEntryLine> lines =
                jdbc.sql(
                                """
                                SELECT id, organization_id, journal_entry_id, line_number, account_id,
                                       debit_amount, credit_amount, debit_paise, credit_paise, created_at
                                FROM app.journal_entry_line
                                WHERE journal_entry_id IN (:ids)
                                ORDER BY journal_entry_id, line_number ASC
                                """)
                        .param("ids", entryIds)
                        .query(this::mapLine)
                        .list();
        java.util.HashMap<UUID, List<JournalEntryLine>> byEntry = new java.util.HashMap<>();
        for (JournalEntryLine line : lines) {
            byEntry.computeIfAbsent(line.journalEntryId(), k -> new java.util.ArrayList<>()).add(line);
        }
        return byEntry;
    }

    public record AccountLedgerRow(
            UUID journalEntryId,
            LocalDate entryDate,
            String description,
            String reference,
            int lineNumber,
            BigDecimal debitAmount,
            BigDecimal creditAmount) {}

    public List<AccountLedgerRow> accountLedger(
            UUID organizationId,
            UUID accountId,
            LocalDate fromDate,
            LocalDate toDate,
            int limit,
            int offset) {
        return jdbc.sql(
                        """
                        SELECT je.id, je.entry_date, je.description, je.reference, jel.line_number,
                               jel.debit_amount, jel.credit_amount
                        FROM app.journal_entry je
                        JOIN app.journal_entry_line jel
                          ON jel.organization_id = je.organization_id AND jel.journal_entry_id = je.id
                        WHERE je.organization_id = :orgId
                          AND je.status = 'POSTED'
                          AND jel.account_id = :accountId
                          AND je.entry_date >= :fromDate
                          AND je.entry_date <= :toDate
                        ORDER BY je.entry_date ASC, je.id ASC, jel.line_number ASC
                        LIMIT :limit OFFSET :offset
                        """)
                .param("orgId", organizationId)
                .param("accountId", accountId)
                .param("fromDate", fromDate)
                .param("toDate", toDate)
                .param("limit", limit)
                .param("offset", offset)
                .query(
                        (rs, rowNum) ->
                                new AccountLedgerRow(
                                        rs.getObject("id", UUID.class),
                                        rs.getObject("entry_date", LocalDate.class),
                                        rs.getString("description"),
                                        rs.getString("reference"),
                                        rs.getInt("line_number"),
                                        rs.getBigDecimal("debit_amount"),
                                        rs.getBigDecimal("credit_amount")))
                .list();
    }

    private JournalEntry mapEntry(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Timestamp postedAt = rs.getTimestamp("posted_at");
        return new JournalEntry(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                JournalEntryStatus.valueOf(rs.getString("status")),
                rs.getObject("entry_date", LocalDate.class),
                rs.getString("description"),
                rs.getString("reference"),
                rs.getString("idempotency_key"),
                rs.getObject("created_by_user_id", UUID.class),
                postedAt == null ? null : postedAt.toInstant(),
                rs.getObject("posted_by_user_id", UUID.class),
                rs.getObject("reverses_entry_id", UUID.class),
                rs.getObject("reversed_by_entry_id", UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getObject("ledger_id", UUID.class),
                rs.getString("entry_event"),
                rs.getObject("transfer_id", UUID.class),
                rs.getObject("amount_paise") == null ? null : rs.getLong("amount_paise"));
    }

    private JournalEntryLine mapLine(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new JournalEntryLine(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getObject("journal_entry_id", UUID.class),
                rs.getInt("line_number"),
                rs.getObject("account_id", UUID.class),
                rs.getBigDecimal("debit_amount"),
                rs.getBigDecimal("credit_amount"),
                rs.getLong("debit_paise"),
                rs.getLong("credit_paise"),
                rs.getTimestamp("created_at").toInstant());
    }

}