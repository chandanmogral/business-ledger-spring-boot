package com.loctell.businessledger.server.approvals.persistence;

import com.loctell.businessledger.server.approvals.domain.ActivityKind;
import com.loctell.businessledger.server.approvals.domain.ApprovalQuorum;
import com.loctell.businessledger.server.approvals.domain.ApproverSource;
import com.loctell.businessledger.server.approvals.domain.SubmissionStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Ledger entries waiting for approval, their frozen approver pool, decisions and activity (V30, V31). */
@Repository
public class EntrySubmissionRepository {

    /** Never a real id; keeps {@code IN (...)} valid when a caller's list is empty. */
    private static final UUID NONE = new UUID(0L, 0L);

    private static final String SELECT =
            """
            SELECT s.id, s.organization_id, s.business_id, b.name AS business_name, s.ledger_id,
                   l.display_name AS ledger_name, l.direction AS ledger_direction, s.submitted_by_user_id,
                   su.display_name AS submitted_by_name, s.entry_event, s.amount_paise, s.entry_date, s.description,
                   s.reference, s.status, s.approver_source, s.quorum, s.org_admin_required, s.org_admin_override,
                   s.idempotency_key, s.request_digest, s.journal_entry_id, s.submitted_at, s.decided_at,
                   s.decided_by_user_id, du.display_name AS decided_by_name, s.decision_note, s.revision
            FROM app.ledger_entry_submission s
            JOIN app.business b ON b.organization_id = s.organization_id AND b.id = s.business_id
            JOIN app.ledger l ON l.id = s.ledger_id
            JOIN app.app_user su ON su.id = s.submitted_by_user_id
            LEFT JOIN app.app_user du ON du.id = s.decided_by_user_id
            """;

    private final JdbcClient jdbc;

    public EntrySubmissionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Inserts a pending submission; empty when another request already used this idempotency key. */
    public Optional<UUID> insertPending(NewSubmission s) {
        return jdbc.sql(
                        """
                        INSERT INTO app.ledger_entry_submission
                            (organization_id, business_id, ledger_id, submitted_by_user_id, entry_event, amount_paise,
                             entry_date, description, reference, status, approver_source, quorum, org_admin_required,
                             org_admin_override, idempotency_key, request_digest)
                        VALUES (:org, :business, :ledger, :submittedBy, :event, :amount, :entryDate, :description,
                                :reference, 'PENDING', :source, :quorum, :orgAdminRequired, :override, :key, :digest)
                        ON CONFLICT ON CONSTRAINT ledger_entry_submission_idempotency_unique DO NOTHING
                        RETURNING id
                        """)
                .param("org", s.organizationId())
                .param("business", s.businessId())
                .param("ledger", s.ledgerId())
                .param("submittedBy", s.submittedByUserId())
                .param("event", s.entryEvent())
                .param("amount", s.amountPaise())
                .param("entryDate", s.entryDate())
                .param("description", s.description())
                .param("reference", s.reference())
                .param("source", s.approverSource().name())
                .param("quorum", s.quorum().name())
                .param("orgAdminRequired", s.orgAdminRequired())
                .param("override", s.orgAdminOverride())
                .param("key", s.idempotencyKey())
                .param("digest", s.requestDigest())
                .query(UUID.class)
                .optional();
    }

    public void insertPool(UUID submissionId, Collection<UUID> userIds) {
        for (UUID userId : userIds) {
            jdbc.sql("INSERT INTO app.ledger_entry_submission_approver (submission_id, user_id) VALUES (:s, :u)")
                    .param("s", submissionId)
                    .param("u", userId)
                    .update();
        }
    }

    public Set<UUID> listPool(UUID submissionId) {
        return new LinkedHashSet<>(jdbc.sql(
                        "SELECT user_id FROM app.ledger_entry_submission_approver WHERE submission_id = :s ORDER BY user_id")
                .param("s", submissionId)
                .query(UUID.class)
                .list());
    }

    public Map<UUID, Set<UUID>> listPools(Collection<UUID> submissionIds) {
        Map<UUID, Set<UUID>> pools = new HashMap<>();
        if (submissionIds.isEmpty()) {
            return pools;
        }
        jdbc.sql("SELECT submission_id, user_id FROM app.ledger_entry_submission_approver WHERE submission_id IN (:ids)")
                .param("ids", List.copyOf(submissionIds))
                .query((rs, rowNum) -> Map.entry(
                        rs.getObject("submission_id", UUID.class), rs.getObject("user_id", UUID.class)))
                .list()
                .forEach(e -> pools.computeIfAbsent(e.getKey(), k -> new LinkedHashSet<>()).add(e.getValue()));
        return pools;
    }

    public Optional<SubmissionRow> findById(UUID organizationId, UUID submissionId) {
        return jdbc.sql(SELECT + " WHERE s.organization_id = :org AND s.id = :id")
                .param("org", organizationId)
                .param("id", submissionId)
                .query(this::map)
                .optional();
    }

    /** The approved submission that posted this journal entry, if the entry went through approval. */
    public Optional<SubmissionRow> findByJournalEntry(UUID organizationId, UUID journalEntryId) {
        return jdbc.sql(SELECT + " WHERE s.organization_id = :org AND s.journal_entry_id = :entry")
                .param("org", organizationId)
                .param("entry", journalEntryId)
                .query(this::map)
                .optional();
    }

    /** Locks the submission row for the rest of the transaction, then reads it. */
    public Optional<SubmissionRow> lockById(UUID organizationId, UUID submissionId) {
        boolean exists = jdbc.sql(
                        """
                        SELECT id FROM app.ledger_entry_submission
                        WHERE organization_id = :org AND id = :id FOR UPDATE
                        """)
                .param("org", organizationId)
                .param("id", submissionId)
                .query(UUID.class)
                .optional()
                .isPresent();
        return exists ? findById(organizationId, submissionId) : Optional.empty();
    }

    public Optional<SubmissionRow> findByIdempotencyKey(UUID organizationId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql(SELECT + " WHERE s.organization_id = :org AND s.idempotency_key = :key")
                .param("org", organizationId)
                .param("key", idempotencyKey)
                .query(this::map)
                .optional();
    }

    /**
     * Waiting submissions (including ones sent back for changes) in the given businesses, oldest first.
     * {@code allBusinesses} ignores the list.
     */
    public List<SubmissionRow> listPending(UUID organizationId, boolean allBusinesses, Collection<UUID> businessIds) {
        return jdbc.sql(
                        SELECT
                                + """
                                 WHERE s.organization_id = :org AND s.status IN ('PENDING', 'CHANGES_REQUESTED')
                                   AND (:all OR s.business_id IN (:businesses))
                                 ORDER BY s.submitted_at, s.id
                                 LIMIT 500
                                """)
                .param("org", organizationId)
                .param("all", allBusinesses)
                .param("businesses", withPlaceholder(businessIds))
                .query(this::map)
                .list();
    }

    /**
     * Waiting and recently rejected or withdrawn submissions on one ledger. {@code submitterOnly} limits the list to
     * one person's own submissions.
     */
    public List<SubmissionRow> listOpenForLedger(UUID organizationId, UUID ledgerId, UUID submitterOnly) {
        return jdbc.sql(
                        SELECT
                                + """
                                 WHERE s.organization_id = :org AND s.ledger_id = :ledger
                                   AND (CAST(:submitter AS UUID) IS NULL OR s.submitted_by_user_id = CAST(:submitter AS UUID))
                                   AND (s.status IN ('PENDING', 'CHANGES_REQUESTED')
                                        OR (s.status IN ('REJECTED', 'WITHDRAWN') AND s.decided_at > NOW() - INTERVAL '30 days'))
                                 ORDER BY s.submitted_at DESC, s.id
                                 LIMIT 100
                                """)
                .param("org", organizationId)
                .param("ledger", ledgerId)
                .param("submitter", submitterOnly)
                .query(this::map)
                .list();
    }

    /**
     * Decided submissions, newest decision first. Visible when {@code allBusinesses}, when the business is in
     * {@code businessIds}, or when {@code userId} submitted or decided on it.
     */
    public List<SubmissionRow> listHistory(
            UUID organizationId,
            boolean allBusinesses,
            Collection<UUID> businessIds,
            UUID userId,
            SubmissionStatus status,
            UUID businessFilter,
            Instant decidedFrom,
            Instant decidedBefore,
            int limit,
            int offset) {
        return jdbc.sql(
                        SELECT
                                + """
                                 WHERE s.organization_id = :org AND s.status IN ('APPROVED', 'REJECTED', 'WITHDRAWN')
                                   AND (:all OR s.business_id IN (:businesses) OR s.submitted_by_user_id = :user
                                        OR EXISTS (SELECT 1 FROM app.ledger_entry_submission_decision d
                                                   WHERE d.submission_id = s.id AND d.user_id = :user))
                                   AND (CAST(:status AS TEXT) IS NULL OR s.status = CAST(:status AS TEXT))
                                   AND (CAST(:businessFilter AS UUID) IS NULL OR s.business_id = CAST(:businessFilter AS UUID))
                                   AND (CAST(:fromTs AS TIMESTAMPTZ) IS NULL OR s.decided_at >= CAST(:fromTs AS TIMESTAMPTZ))
                                   AND (CAST(:toTs AS TIMESTAMPTZ) IS NULL OR s.decided_at < CAST(:toTs AS TIMESTAMPTZ))
                                 ORDER BY s.decided_at DESC, s.id
                                 LIMIT :limit OFFSET :offset
                                """)
                .param("org", organizationId)
                .param("all", allBusinesses)
                .param("businesses", withPlaceholder(businessIds))
                .param("user", userId)
                .param("status", status == null ? null : status.name())
                .param("businessFilter", businessFilter)
                .param("fromTs", decidedFrom == null ? null : Timestamp.from(decidedFrom))
                .param("toTs", decidedBefore == null ? null : Timestamp.from(decidedBefore))
                .param("limit", limit)
                .param("offset", offset)
                .query(this::map)
                .list();
    }

    public void insertDecision(
            UUID organizationId,
            UUID submissionId,
            int revision,
            UUID userId,
            SubmissionStatus decision,
            boolean asBusinessApprover,
            boolean asOrgAdmin,
            String note) {
        jdbc.sql(
                        """
                        INSERT INTO app.ledger_entry_submission_decision
                            (submission_id, organization_id, revision, user_id, decision, as_business_approver, as_org_admin, note)
                        VALUES (:s, :org, :revision, :user, :decision, :asBusiness, :asOrg, :note)
                        """)
                .param("s", submissionId)
                .param("org", organizationId)
                .param("revision", revision)
                .param("user", userId)
                .param("decision", decision.name())
                .param("asBusiness", asBusinessApprover)
                .param("asOrg", asOrgAdmin)
                .param("note", note)
                .update();
    }

    /** Decisions on the submission's current revision; earlier revisions' decisions stay in its activity. */
    public List<DecisionRow> listDecisions(UUID submissionId) {
        return listDecisions(List.of(submissionId)).getOrDefault(submissionId, List.of());
    }

    public Map<UUID, List<DecisionRow>> listDecisions(Collection<UUID> submissionIds) {
        Map<UUID, List<DecisionRow>> bySubmission = new HashMap<>();
        if (submissionIds.isEmpty()) {
            return bySubmission;
        }
        jdbc.sql(
                        """
                        SELECT d.submission_id, d.user_id, u.display_name, d.decision, d.as_business_approver,
                               d.as_org_admin, d.note, d.decided_at
                        FROM app.ledger_entry_submission_decision d
                        JOIN app.ledger_entry_submission s ON s.id = d.submission_id AND s.revision = d.revision
                        JOIN app.app_user u ON u.id = d.user_id
                        WHERE d.submission_id IN (:ids)
                        ORDER BY d.decided_at, d.id
                        """)
                .param("ids", List.copyOf(submissionIds))
                .query((rs, rowNum) -> new DecisionRow(
                        rs.getObject("submission_id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        rs.getString("display_name"),
                        SubmissionStatus.valueOf(rs.getString("decision")),
                        rs.getBoolean("as_business_approver"),
                        rs.getBoolean("as_org_admin"),
                        rs.getString("note"),
                        rs.getTimestamp("decided_at").toInstant()))
                .list()
                .forEach(row -> bySubmission.computeIfAbsent(row.submissionId(), k -> new ArrayList<>()).add(row));
        return bySubmission;
    }

    public boolean markApproved(UUID organizationId, UUID submissionId, UUID journalEntryId, UUID decidedBy) {
        return jdbc.sql(
                        """
                        UPDATE app.ledger_entry_submission
                        SET status = 'APPROVED', journal_entry_id = :entry, decided_by_user_id = :by, decided_at = NOW()
                        WHERE organization_id = :org AND id = :id AND status = 'PENDING'
                        """)
                        .param("org", organizationId)
                        .param("id", submissionId)
                        .param("entry", journalEntryId)
                        .param("by", decidedBy)
                        .update()
                == 1;
    }

    public boolean markClosed(
            UUID organizationId, UUID submissionId, SubmissionStatus status, UUID decidedBy, String note) {
        if (status != SubmissionStatus.REJECTED && status != SubmissionStatus.WITHDRAWN) {
            throw new IllegalArgumentException("Only REJECTED or WITHDRAWN close a submission without posting");
        }
        return jdbc.sql(
                        """
                        UPDATE app.ledger_entry_submission
                        SET status = :status, decided_by_user_id = :by, decided_at = NOW(), decision_note = :note
                        WHERE organization_id = :org AND id = :id AND status IN ('PENDING', 'CHANGES_REQUESTED')
                        """)
                        .param("org", organizationId)
                        .param("id", submissionId)
                        .param("status", status.name())
                        .param("by", decidedBy)
                        .param("note", note)
                        .update()
                == 1;
    }

    /** Sends a waiting submission back to its submitter for changes. */
    public boolean markChangesRequested(UUID organizationId, UUID submissionId) {
        return jdbc.sql(
                        """
                        UPDATE app.ledger_entry_submission SET status = 'CHANGES_REQUESTED'
                        WHERE organization_id = :org AND id = :id AND status = 'PENDING'
                        """)
                        .param("org", organizationId)
                        .param("id", submissionId)
                        .update()
                == 1;
    }

    /**
     * Replaces the entry details of a submission that was sent back, starts its next revision and puts it back in the
     * queue under the rule that applies now. False when it is no longer sent back or not at {@code expectedRevision}.
     */
    public boolean resubmit(UUID organizationId, UUID submissionId, int expectedRevision, Resubmission r) {
        return jdbc.sql(
                        """
                        UPDATE app.ledger_entry_submission
                        SET status = 'PENDING', revision = revision + 1, entry_event = :event, amount_paise = :amount,
                            entry_date = :entryDate, description = :description, reference = :reference,
                            approver_source = :source, quorum = :quorum, org_admin_required = :orgAdminRequired,
                            org_admin_override = :override
                        WHERE organization_id = :org AND id = :id AND status = 'CHANGES_REQUESTED'
                          AND revision = :expected
                        """)
                        .param("org", organizationId)
                        .param("id", submissionId)
                        .param("expected", expectedRevision)
                        .param("event", r.entryEvent())
                        .param("amount", r.amountPaise())
                        .param("entryDate", r.entryDate())
                        .param("description", r.description())
                        .param("reference", r.reference())
                        .param("source", r.approverSource().name())
                        .param("quorum", r.quorum().name())
                        .param("orgAdminRequired", r.orgAdminRequired())
                        .param("override", r.orgAdminOverride())
                        .update()
                == 1;
    }

    /** Freezes a new business-level approver pool, as at a new submission. */
    public void replacePool(UUID submissionId, Collection<UUID> userIds) {
        jdbc.sql("DELETE FROM app.ledger_entry_submission_approver WHERE submission_id = :s")
                .param("s", submissionId)
                .update();
        insertPool(submissionId, userIds);
    }

    public void insertActivity(
            UUID organizationId,
            UUID submissionId,
            int revision,
            UUID userId,
            ActivityKind kind,
            String note,
            String changeSummary) {
        jdbc.sql(
                        """
                        INSERT INTO app.ledger_entry_submission_activity
                            (submission_id, organization_id, revision, user_id, kind, note, change_summary)
                        VALUES (:s, :org, :revision, :user, :kind, :note, :summary)
                        """)
                .param("s", submissionId)
                .param("org", organizationId)
                .param("revision", revision)
                .param("user", userId)
                .param("kind", kind.name())
                .param("note", note)
                .param("summary", changeSummary)
                .update();
    }

    /** Records a review; false when this person already reviewed this revision. */
    public boolean insertReview(UUID organizationId, UUID submissionId, int revision, UUID userId, String note) {
        return jdbc.sql(
                        """
                        INSERT INTO app.ledger_entry_submission_activity
                            (submission_id, organization_id, revision, user_id, kind, note)
                        VALUES (:s, :org, :revision, :user, 'REVIEWED', :note)
                        ON CONFLICT (submission_id, user_id, revision) WHERE kind = 'REVIEWED' DO NOTHING
                        """)
                        .param("s", submissionId)
                        .param("org", organizationId)
                        .param("revision", revision)
                        .param("user", userId)
                        .param("note", note)
                        .update()
                == 1;
    }

    /** Every step of each submission, oldest first. */
    public Map<UUID, List<ActivityRow>> listActivity(Collection<UUID> submissionIds) {
        Map<UUID, List<ActivityRow>> bySubmission = new HashMap<>();
        if (submissionIds.isEmpty()) {
            return bySubmission;
        }
        jdbc.sql(
                        """
                        SELECT a.submission_id, a.revision, a.user_id, u.display_name, a.kind, a.note,
                               a.change_summary, a.created_at
                        FROM app.ledger_entry_submission_activity a
                        JOIN app.app_user u ON u.id = a.user_id
                        WHERE a.submission_id IN (:ids)
                        ORDER BY a.created_at, a.id
                        """)
                .param("ids", List.copyOf(submissionIds))
                .query((rs, rowNum) -> new ActivityRow(
                        rs.getObject("submission_id", UUID.class),
                        rs.getInt("revision"),
                        rs.getObject("user_id", UUID.class),
                        rs.getString("display_name"),
                        ActivityKind.valueOf(rs.getString("kind")),
                        rs.getString("note"),
                        rs.getString("change_summary"),
                        rs.getTimestamp("created_at").toInstant()))
                .list()
                .forEach(row -> bySubmission.computeIfAbsent(row.submissionId(), k -> new ArrayList<>()).add(row));
        return bySubmission;
    }

    private static List<UUID> withPlaceholder(Collection<UUID> ids) {
        List<UUID> list = new ArrayList<>(ids == null ? List.of() : ids);
        list.add(NONE);
        return list;
    }

    private SubmissionRow map(ResultSet rs, int rowNum) throws SQLException {
        Timestamp decidedAt = rs.getTimestamp("decided_at");
        return new SubmissionRow(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getObject("business_id", UUID.class),
                rs.getString("business_name"),
                rs.getObject("ledger_id", UUID.class),
                rs.getString("ledger_name"),
                rs.getString("ledger_direction"),
                rs.getObject("submitted_by_user_id", UUID.class),
                rs.getString("submitted_by_name"),
                rs.getString("entry_event"),
                rs.getLong("amount_paise"),
                rs.getObject("entry_date", LocalDate.class),
                rs.getString("description"),
                rs.getString("reference"),
                SubmissionStatus.valueOf(rs.getString("status")),
                ApproverSource.valueOf(rs.getString("approver_source")),
                ApprovalQuorum.valueOf(rs.getString("quorum")),
                rs.getBoolean("org_admin_required"),
                rs.getBoolean("org_admin_override"),
                rs.getString("idempotency_key"),
                rs.getBytes("request_digest"),
                rs.getObject("journal_entry_id", UUID.class),
                rs.getTimestamp("submitted_at").toInstant(),
                decidedAt == null ? null : decidedAt.toInstant(),
                rs.getObject("decided_by_user_id", UUID.class),
                rs.getString("decided_by_name"),
                rs.getString("decision_note"),
                rs.getInt("revision"));
    }

    public record NewSubmission(
            UUID organizationId,
            UUID businessId,
            UUID ledgerId,
            UUID submittedByUserId,
            String entryEvent,
            long amountPaise,
            LocalDate entryDate,
            String description,
            String reference,
            ApproverSource approverSource,
            ApprovalQuorum quorum,
            boolean orgAdminRequired,
            boolean orgAdminOverride,
            String idempotencyKey,
            byte[] requestDigest) {}

    public record SubmissionRow(
            UUID id,
            UUID organizationId,
            UUID businessId,
            String businessName,
            UUID ledgerId,
            String ledgerName,
            String ledgerDirection,
            UUID submittedByUserId,
            String submittedByName,
            String entryEvent,
            long amountPaise,
            LocalDate entryDate,
            String description,
            String reference,
            SubmissionStatus status,
            ApproverSource approverSource,
            ApprovalQuorum quorum,
            boolean orgAdminRequired,
            boolean orgAdminOverride,
            String idempotencyKey,
            byte[] requestDigest,
            UUID journalEntryId,
            Instant submittedAt,
            Instant decidedAt,
            UUID decidedByUserId,
            String decidedByName,
            String decisionNote,
            int revision) {}

    public record Resubmission(
            String entryEvent,
            long amountPaise,
            LocalDate entryDate,
            String description,
            String reference,
            ApproverSource approverSource,
            ApprovalQuorum quorum,
            boolean orgAdminRequired,
            boolean orgAdminOverride) {}

    public record ActivityRow(
            UUID submissionId,
            int revision,
            UUID userId,
            String displayName,
            ActivityKind kind,
            String note,
            String changeSummary,
            Instant at) {}

    public record DecisionRow(
            UUID submissionId,
            UUID userId,
            String displayName,
            SubmissionStatus decision,
            boolean asBusinessApprover,
            boolean asOrgAdmin,
            String note,
            Instant decidedAt) {}
}
