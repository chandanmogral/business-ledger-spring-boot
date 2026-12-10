package com.loctell.businessledger.server.ledgers.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Read-only presentation data for journal entries: who created and posted them, when, the stored
 * reversal reason, and account names for lines. Every query is scoped to one organization and
 * batched by id so a page of entries costs two queries, not one per entry or line.
 */
@Repository
public class EntryPresentationRepository {

    private final JdbcClient jdbc;

    public EntryPresentationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Loads entry metadata. {@code reversalReason} is the reason stored on the reversal row: for a
     * reversal entry its own reason, for a reversed original the reason stored on the entry that
     * reversed it. Display names come from {@code app_user.display_name}; email and username are
     * never returned.
     */
    public Map<UUID, EntryMeta> findEntryMeta(UUID organizationId, Collection<UUID> entryIds) {
        if (entryIds == null || entryIds.isEmpty()) {
            return Map.of();
        }
        List<EntryMeta> rows =
                jdbc.sql(
                                """
                                SELECT je.id,
                                       je.created_by_user_id,
                                       cu.display_name AS created_by_display_name,
                                       je.posted_by_user_id,
                                       pu.display_name AS posted_by_display_name,
                                       je.created_at,
                                       je.posted_at,
                                       COALESCE(je.reversal_reason, rv.reversal_reason) AS reversal_reason
                                FROM app.journal_entry je
                                LEFT JOIN app.app_user cu ON cu.id = je.created_by_user_id
                                LEFT JOIN app.app_user pu ON pu.id = je.posted_by_user_id
                                LEFT JOIN app.journal_entry rv
                                  ON rv.organization_id = je.organization_id AND rv.id = je.reversed_by_entry_id
                                WHERE je.organization_id = :orgId AND je.id IN (:ids)
                                """)
                        .param("orgId", organizationId)
                        .param("ids", List.copyOf(entryIds))
                        .query(
                                (rs, n) ->
                                        new EntryMeta(
                                                rs.getObject("id", UUID.class),
                                                rs.getObject("created_by_user_id", UUID.class),
                                                rs.getString("created_by_display_name"),
                                                rs.getObject("posted_by_user_id", UUID.class),
                                                rs.getString("posted_by_display_name"),
                                                toInstant(rs.getTimestamp("created_at")),
                                                toInstant(rs.getTimestamp("posted_at")),
                                                rs.getString("reversal_reason")))
                        .list();
        Map<UUID, EntryMeta> byId = new HashMap<>();
        for (EntryMeta row : rows) {
            byId.put(row.entryId(), row);
        }
        return byId;
    }

    /** Account code and name for each account id in the organization's chart of accounts. */
    public Map<UUID, AccountLabel> findAccountLabels(UUID organizationId, Collection<UUID> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return Map.of();
        }
        List<AccountLabel> rows =
                jdbc.sql(
                                """
                                SELECT id, code, name
                                FROM app.gl_account
                                WHERE organization_id = :orgId AND id IN (:ids)
                                """)
                        .param("orgId", organizationId)
                        .param("ids", List.copyOf(accountIds))
                        .query(
                                (rs, n) ->
                                        new AccountLabel(
                                                rs.getObject("id", UUID.class),
                                                rs.getString("code"),
                                                rs.getString("name")))
                        .list();
        Map<UUID, AccountLabel> byId = new HashMap<>();
        for (AccountLabel row : rows) {
            byId.put(row.accountId(), row);
        }
        return byId;
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    public record EntryMeta(
            UUID entryId,
            UUID createdByUserId,
            String createdByDisplayName,
            UUID postedByUserId,
            String postedByDisplayName,
            Instant createdAt,
            Instant postedAt,
            String reversalReason) {}

    public record AccountLabel(UUID accountId, String code, String name) {}
}
