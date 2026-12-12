package com.loctell.businessledger.server.approvals;

import com.loctell.businessledger.server.approvals.domain.ActivityKind;
import com.loctell.businessledger.server.approvals.domain.ApprovalEvaluator;
import com.loctell.businessledger.server.approvals.domain.ApprovalPolicy;
import com.loctell.businessledger.server.approvals.domain.ApprovalQuorum;
import com.loctell.businessledger.server.approvals.domain.ApproverSource;
import com.loctell.businessledger.server.approvals.domain.SubmissionStatus;
import com.loctell.businessledger.server.approvals.persistence.ApprovalPolicyRepository;
import com.loctell.businessledger.server.approvals.persistence.EntrySubmissionRepository;
import com.loctell.businessledger.server.approvals.persistence.EntrySubmissionRepository.ActivityRow;
import com.loctell.businessledger.server.approvals.persistence.EntrySubmissionRepository.DecisionRow;
import com.loctell.businessledger.server.approvals.persistence.EntrySubmissionRepository.SubmissionRow;
import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.ledger.JournalEntryService.EntryWithLines;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.ledgers.LedgerEventPoster;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository.LedgerRow;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.OrganizationConfigurationRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Ledger entry approvals (ADR-0004): decides whether a ledger event is held, stores held entries as submissions,
 * records decisions and posts the entry to the journal once its frozen policy is met.
 */
@Service
public class EntryApprovalService {

    private static final int NOTE_MAX = 500;

    private final AuthorizationService authorizationService;
    private final OrganizationMembershipRepository membershipRepository;
    private final BusinessUserAssignmentRepository assignmentRepository;
    private final OrganizationConfigurationRepository configurationRepository;
    private final OrganizationRepository organizationRepository;
    private final ApprovalPolicyRepository policyRepository;
    private final EntrySubmissionRepository submissionRepository;
    private final LedgerRepository ledgerRepository;
    private final LedgerEventPoster eventPoster;
    private final AuditEventRepository auditEventRepository;
    private final ApprovalNotifier notifier;

    public EntryApprovalService(
            AuthorizationService authorizationService,
            OrganizationMembershipRepository membershipRepository,
            BusinessUserAssignmentRepository assignmentRepository,
            OrganizationConfigurationRepository configurationRepository,
            OrganizationRepository organizationRepository,
            ApprovalPolicyRepository policyRepository,
            EntrySubmissionRepository submissionRepository,
            LedgerRepository ledgerRepository,
            LedgerEventPoster eventPoster,
            AuditEventRepository auditEventRepository,
            ApprovalNotifier notifier) {
        this.authorizationService = authorizationService;
        this.membershipRepository = membershipRepository;
        this.assignmentRepository = assignmentRepository;
        this.configurationRepository = configurationRepository;
        this.organizationRepository = organizationRepository;
        this.policyRepository = policyRepository;
        this.submissionRepository = submissionRepository;
        this.ledgerRepository = ledgerRepository;
        this.eventPoster = eventPoster;
        this.auditEventRepository = auditEventRepository;
        this.notifier = notifier;
    }

    // ------------------------------------------------------------------ posting gate

    /**
     * Whether a ledger event by this caller must wait for approval: the organization requires it and the caller is
     * neither an organization admin nor a business admin of the ledger's business.
     */
    public boolean requiresApproval(UUID callerId, UUID organizationId, LedgerRow ledger) {
        if (!configurationRepository.isLedgerLoggerEntryApprovalRequired(organizationId)) {
            return false;
        }
        if (isOrgAdmin(callerId, organizationId) || ledger.businessId() == null) {
            return false;
        }
        return assignmentRepository
                .findActiveRole(organizationId, callerId, ledger.businessId())
                .map(role -> role != BusinessRole.BUSINESS_ADMIN)
                .orElse(true);
    }

    /** The policy that applies to new submissions in this business: its override, else the organization default. */
    public ApprovalPolicy effectivePolicy(UUID organizationId, UUID businessId) {
        ApprovalPolicy organizationDefault = policyRepository.findOrganizationDefault(organizationId);
        return policyRepository
                .findBusinessPolicy(organizationId, businessId)
                .map(row -> new ApprovalPolicy(
                        row.approverSource(),
                        row.quorum(),
                        row.orgAdminRequired(),
                        organizationDefault.orgAdminOverride(),
                        row.customApproverIds()))
                .orElse(organizationDefault);
    }

    /**
     * A repeat of an earlier held request with the same idempotency key. Same caller and same body: the original
     * submission. Anything else: 409.
     */
    public Optional<SubmissionView> findRetry(UUID callerId, UUID organizationId, String idempotencyKey, byte[] digest) {
        return submissionRepository
                .findByIdempotencyKey(organizationId, normalizeKey(idempotencyKey))
                .map(row -> {
                    if (!row.submittedByUserId().equals(callerId)
                            || row.requestDigest() == null
                            || !Arrays.equals(row.requestDigest(), digest)) {
                        throw new IdempotencyConflictException();
                    }
                    return view(callerId, organizationId, row);
                });
    }

    /** Holds a ledger event for approval. The caller has already authorized posting and validated the request. */
    @Transactional
    public SubmissionView submit(
            UUID callerId,
            UUID organizationId,
            LedgerRow ledger,
            EntryEventType eventType,
            long paise,
            LocalDate entryDate,
            String description,
            String reference,
            String idempotencyKey,
            byte[] digest) {
        eventPoster.validate(organizationId, ledger, eventType, paise);
        ApprovalPolicy policy = effectivePolicy(organizationId, ledger.businessId());
        Set<UUID> pool = poolAtSubmission(organizationId, ledger.businessId(), policy, callerId);
        String key = normalizeKey(idempotencyKey);
        Optional<UUID> inserted =
                submissionRepository.insertPending(new EntrySubmissionRepository.NewSubmission(
                        organizationId,
                        ledger.businessId(),
                        ledger.id(),
                        callerId,
                        eventType.name(),
                        paise,
                        entryDate,
                        description.trim(),
                        blankToNull(reference),
                        policy.approverSource(),
                        policy.quorum(),
                        policy.orgAdminRequired(),
                        policy.orgAdminOverride(),
                        key,
                        key == null ? null : digest));
        if (inserted.isEmpty()) {
            // A concurrent request with the same key won the insert.
            return findRetry(callerId, organizationId, key, digest).orElseThrow(IdempotencyConflictException::new);
        }
        UUID submissionId = inserted.get();
        submissionRepository.insertPool(submissionId, pool);
        submissionRepository.insertActivity(organizationId, submissionId, 1, callerId, ActivityKind.SUBMITTED, null, null);
        auditEventRepository.record(
                callerId,
                organizationId,
                "LEDGER_ENTRY_SUBMITTED",
                "ledger_entry_submission",
                submissionId.toString(),
                "ledgerId=" + ledger.id());
        SubmissionView submitted = requireView(callerId, organizationId, submissionId);
        notifier.approvalRequested(organizationId, callerId, submitted, false);
        return submitted;
    }

    // ------------------------------------------------------------------ decisions

    @Transactional
    public SubmissionView approve(UUID callerId, UUID organizationId, UUID submissionId, String note) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        Viewer viewer = viewer(callerId, organizationId);
        SubmissionRow row = submissionRepository.lockById(organizationId, submissionId).orElseThrow(ApprovalException::notFound);
        Set<UUID> frozenPool = submissionRepository.listPool(row.id());
        List<DecisionRow> decisions = submissionRepository.listDecisions(row.id());
        if (!canSee(viewer, row, frozenPool, decisions)) {
            throw ApprovalException.notFound();
        }
        Optional<DecisionRow> mine = decisions.stream().filter(d -> d.userId().equals(callerId)).findFirst();
        if (mine.isPresent()) {
            if (mine.get().decision() == SubmissionStatus.APPROVED) {
                return requireView(callerId, organizationId, row.id());
            }
            throw ApprovalException.alreadyDecided();
        }
        if (row.status() != SubmissionStatus.PENDING) {
            throw ApprovalException.notPending();
        }
        if (row.submittedByUserId().equals(callerId)) {
            throw ApprovalException.ownSubmission();
        }
        Set<UUID> pool = currentPool(organizationId, row, frozenPool, new EligibilityCache());
        Capacity capacity = capacity(viewer, row, pool);
        if (!capacity.canApprove()) {
            throw ApprovalException.notAnApprover();
        }
        String trimmed = trimNote(note, false);
        submissionRepository.insertDecision(
                organizationId, row.id(), row.revision(), callerId, SubmissionStatus.APPROVED,
                capacity.asBusinessApprover(), capacity.asOrgAdmin(), trimmed);
        submissionRepository.insertActivity(
                organizationId, row.id(), row.revision(), callerId, ActivityKind.APPROVED, trimmed, null);
        auditEventRepository.record(
                callerId, organizationId, "LEDGER_ENTRY_APPROVAL_RECORDED", "ledger_entry_submission",
                row.id().toString(), null);

        List<ApprovalEvaluator.Approval> approvals = new ArrayList<>(approvalsOf(decisions));
        approvals.add(new ApprovalEvaluator.Approval(callerId, capacity.asBusinessApprover(), capacity.asOrgAdmin()));
        ApprovalEvaluator.Outcome outcome = ApprovalEvaluator.evaluate(
                row.approverSource(), row.quorum(), row.orgAdminRequired(), row.orgAdminOverride(), pool, approvals);
        if (outcome.approved()) {
            postApproved(callerId, organizationId, row);
            SubmissionView approved = requireView(callerId, organizationId, row.id());
            notifier.approved(organizationId, callerId, approved);
            return approved;
        }
        return requireView(callerId, organizationId, row.id());
    }

    @Transactional
    public SubmissionView reject(UUID callerId, UUID organizationId, UUID submissionId, String note) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        Viewer viewer = viewer(callerId, organizationId);
        SubmissionRow row = submissionRepository.lockById(organizationId, submissionId).orElseThrow(ApprovalException::notFound);
        Set<UUID> frozenPool = submissionRepository.listPool(row.id());
        List<DecisionRow> decisions = submissionRepository.listDecisions(row.id());
        if (!canSee(viewer, row, frozenPool, decisions)) {
            throw ApprovalException.notFound();
        }
        if (!isOpen(row)) {
            throw ApprovalException.notPending();
        }
        if (row.submittedByUserId().equals(callerId)) {
            throw ApprovalException.ownSubmission();
        }
        if (decisions.stream().anyMatch(d -> d.userId().equals(callerId))) {
            throw ApprovalException.alreadyDecided();
        }
        Set<UUID> pool = currentPool(organizationId, row, frozenPool, new EligibilityCache());
        Capacity capacity = capacity(viewer, row, pool);
        if (!capacity.canReject()) {
            throw ApprovalException.notAnApprover();
        }
        String reason = trimNote(note, true);
        submissionRepository.insertDecision(
                organizationId, row.id(), row.revision(), callerId, SubmissionStatus.REJECTED,
                capacity.asBusinessApprover(), viewer.orgAdmin(), reason);
        submissionRepository.insertActivity(
                organizationId, row.id(), row.revision(), callerId, ActivityKind.REJECTED, reason, null);
        if (!submissionRepository.markClosed(organizationId, row.id(), SubmissionStatus.REJECTED, callerId, reason)) {
            throw ApprovalException.notPending();
        }
        auditEventRepository.recordWithDetail(
                callerId, organizationId, "LEDGER_ENTRY_REJECTED", "ledger_entry_submission",
                row.id().toString(), "reason", reason);
        SubmissionView rejected = requireView(callerId, organizationId, row.id());
        notifier.rejected(organizationId, callerId, rejected);
        return rejected;
    }

    /** The submitter takes back an entry that is still waiting or was sent back to them. */
    @Transactional
    public SubmissionView withdraw(UUID callerId, UUID organizationId, UUID submissionId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        SubmissionRow row = submissionRepository.lockById(organizationId, submissionId).orElseThrow(ApprovalException::notFound);
        if (!row.submittedByUserId().equals(callerId)) {
            throw ApprovalException.notFound();
        }
        if (row.status() == SubmissionStatus.WITHDRAWN) {
            return requireView(callerId, organizationId, row.id());
        }
        if (!isOpen(row)
                || !submissionRepository.markClosed(organizationId, row.id(), SubmissionStatus.WITHDRAWN, callerId, null)) {
            throw ApprovalException.notPending();
        }
        submissionRepository.insertActivity(
                organizationId, row.id(), row.revision(), callerId, ActivityKind.WITHDRAWN, null, null);
        auditEventRepository.record(
                callerId, organizationId, "LEDGER_ENTRY_WITHDRAWN", "ledger_entry_submission", row.id().toString(), null);
        return requireView(callerId, organizationId, row.id());
    }

    /**
     * An approver sends a waiting entry back with a comment. The submitter then edits and resends it (a new revision
     * that goes through the whole rule again) or withdraws it. Anyone who may reject may send back.
     */
    @Transactional
    public SubmissionView requestChanges(UUID callerId, UUID organizationId, UUID submissionId, String note) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        Viewer viewer = viewer(callerId, organizationId);
        SubmissionRow row = submissionRepository.lockById(organizationId, submissionId).orElseThrow(ApprovalException::notFound);
        Set<UUID> frozenPool = submissionRepository.listPool(row.id());
        List<DecisionRow> decisions = submissionRepository.listDecisions(row.id());
        if (!canSee(viewer, row, frozenPool, decisions)) {
            throw ApprovalException.notFound();
        }
        if (row.status() != SubmissionStatus.PENDING) {
            throw ApprovalException.notPending();
        }
        if (row.submittedByUserId().equals(callerId)) {
            throw ApprovalException.ownSubmission();
        }
        Set<UUID> pool = currentPool(organizationId, row, frozenPool, new EligibilityCache());
        if (!capacity(viewer, row, pool).canReject()) {
            throw ApprovalException.notAnApprover();
        }
        String comment = requireNote(note, "Write what needs to change");
        if (!submissionRepository.markChangesRequested(organizationId, row.id())) {
            throw ApprovalException.notPending();
        }
        submissionRepository.insertActivity(
                organizationId, row.id(), row.revision(), callerId, ActivityKind.CHANGES_REQUESTED, comment, null);
        auditEventRepository.recordWithDetail(
                callerId, organizationId, "LEDGER_ENTRY_CHANGES_REQUESTED", "ledger_entry_submission",
                row.id().toString(), "comment", comment);
        SubmissionView sentBack = requireView(callerId, organizationId, row.id());
        notifier.changesRequested(organizationId, callerId, sentBack);
        return sentBack;
    }

    /**
     * An approver marks the current revision reviewed, for the others to see. A review never approves or rejects;
     * repeating it changes nothing.
     */
    @Transactional
    public SubmissionView review(UUID callerId, UUID organizationId, UUID submissionId, String note) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        Viewer viewer = viewer(callerId, organizationId);
        SubmissionRow row = submissionRepository.lockById(organizationId, submissionId).orElseThrow(ApprovalException::notFound);
        Set<UUID> frozenPool = submissionRepository.listPool(row.id());
        List<DecisionRow> decisions = submissionRepository.listDecisions(row.id());
        if (!canSee(viewer, row, frozenPool, decisions)) {
            throw ApprovalException.notFound();
        }
        if (row.status() != SubmissionStatus.PENDING) {
            throw ApprovalException.notPending();
        }
        if (row.submittedByUserId().equals(callerId)) {
            throw ApprovalException.ownSubmission();
        }
        Set<UUID> pool = currentPool(organizationId, row, frozenPool, new EligibilityCache());
        if (!capacity(viewer, row, pool).canReject()) {
            throw ApprovalException.notAnApprover();
        }
        String trimmed = trimNote(note, false);
        if (submissionRepository.insertReview(organizationId, row.id(), row.revision(), callerId, trimmed)) {
            auditEventRepository.record(
                    callerId, organizationId, "LEDGER_ENTRY_REVIEWED", "ledger_entry_submission",
                    row.id().toString(), "revision=" + row.revision());
        }
        return requireView(callerId, organizationId, row.id());
    }

    /**
     * The submitter edits an entry that was sent back and sends it again. It becomes the next revision under the rule
     * that applies now: earlier approvals and reviews no longer count.
     */
    @Transactional
    public SubmissionView resubmit(UUID callerId, UUID organizationId, UUID submissionId, Resubmit change) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        SubmissionRow row = submissionRepository.lockById(organizationId, submissionId).orElseThrow(ApprovalException::notFound);
        if (!row.submittedByUserId().equals(callerId)) {
            throw ApprovalException.notFound();
        }
        if (row.status() != SubmissionStatus.CHANGES_REQUESTED) {
            throw ApprovalException.notChangesRequested();
        }
        if (change.revision() != row.revision()) {
            throw ApprovalException.staleRevision();
        }
        authorizationService.requireLedgerPost(callerId, organizationId, row.ledgerId());
        LedgerRow ledger = ledgerRepository
                .findByOrganizationAndId(organizationId, row.ledgerId())
                .orElseThrow(ApprovalException::cannotPost);
        EntryEventType eventType = change.eventType() == null
                ? EntryEventType.valueOf(row.entryEvent())
                : change.eventType();
        if (ledger.direction() == null
                || !eventType.allowedFor(ledger.direction())
                || eventType == EntryEventType.TRANSFER_IN
                || eventType == EntryEventType.TRANSFER_OUT) {
            throw ApprovalException.validation("That entry type is not allowed on this ledger");
        }
        if (change.amountPaise() <= 0) {
            throw ApprovalException.validation("Amount must be more than zero");
        }
        if (change.entryDate() == null) {
            throw ApprovalException.validation("Entry date is required");
        }
        String description = change.description() == null ? "" : change.description().trim();
        if (description.isEmpty()) {
            throw ApprovalException.validation("Description is required");
        }
        eventPoster.validate(organizationId, ledger, eventType, change.amountPaise());
        String reference = blankToNull(change.reference());
        String message = trimNote(change.note(), false);
        ApprovalPolicy policy = effectivePolicy(organizationId, row.businessId());
        Set<UUID> pool = poolAtSubmission(organizationId, row.businessId(), policy, callerId);
        String summary = changeSummary(row, eventType, change.amountPaise(), change.entryDate(), description, reference);
        boolean updated = submissionRepository.resubmit(
                organizationId,
                row.id(),
                row.revision(),
                new EntrySubmissionRepository.Resubmission(
                        eventType.name(),
                        change.amountPaise(),
                        change.entryDate(),
                        description,
                        reference,
                        policy.approverSource(),
                        policy.quorum(),
                        policy.orgAdminRequired(),
                        policy.orgAdminOverride()));
        if (!updated) {
            throw ApprovalException.staleRevision();
        }
        submissionRepository.replacePool(row.id(), pool);
        submissionRepository.insertActivity(
                organizationId, row.id(), row.revision() + 1, callerId, ActivityKind.RESUBMITTED, message, summary);
        auditEventRepository.record(
                callerId, organizationId, "LEDGER_ENTRY_RESUBMITTED", "ledger_entry_submission",
                row.id().toString(), "revision=" + (row.revision() + 1));
        SubmissionView resent = requireView(callerId, organizationId, row.id());
        notifier.approvalRequested(organizationId, callerId, resent, true);
        return resent;
    }

    /** What the submitter changed, in plain words, e.g. "Amount ₹1,500.00 → ₹1,650.00". Null when nothing changed. */
    private static String changeSummary(
            SubmissionRow row, EntryEventType eventType, long paise, LocalDate entryDate, String description, String reference) {
        List<String> parts = new ArrayList<>();
        if (!row.entryEvent().equals(eventType.name())) {
            parts.add("Type " + eventLabel(row.entryEvent()) + " → " + eventLabel(eventType.name()));
        }
        if (row.amountPaise() != paise) {
            parts.add("Amount " + rupees(row.amountPaise()) + " → " + rupees(paise));
        }
        if (!row.entryDate().equals(entryDate)) {
            parts.add("Date " + row.entryDate() + " → " + entryDate);
        }
        if (!row.description().equals(description)) {
            parts.add("Description \"" + row.description() + "\" → \"" + description + "\"");
        }
        if (!Objects.equals(row.reference(), reference)) {
            parts.add("Reference " + (row.reference() == null ? "none" : "\"" + row.reference() + "\"")
                    + " → " + (reference == null ? "none" : "\"" + reference + "\""));
        }
        return parts.isEmpty() ? null : String.join("; ", parts);
    }

    private static String rupees(long paise) {
        NumberFormat format = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return "₹" + format.format(BigDecimal.valueOf(paise, 2));
    }

    private static String eventLabel(String event) {
        String words = event.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private static boolean isOpen(SubmissionRow row) {
        return row.status() == SubmissionStatus.PENDING || row.status() == SubmissionStatus.CHANGES_REQUESTED;
    }

    private void postApproved(UUID approverId, UUID organizationId, SubmissionRow row) {
        LedgerRow ledger = ledgerRepository
                .findByOrganizationAndId(organizationId, row.ledgerId())
                .filter(l -> "ACTIVE".equals(l.status()))
                .orElseThrow(ApprovalException::cannotPost);
        EntryWithLines posted;
        try {
            posted = eventPoster.post(
                    organizationId,
                    ledger,
                    EntryEventType.valueOf(row.entryEvent()),
                    row.amountPaise(),
                    row.entryDate(),
                    row.description(),
                    row.reference(),
                    row.submittedByUserId(),
                    approverId);
        } catch (LedgerValidationException | IllegalArgumentException e) {
            // Thrown before anything is written; the approval rolls back with it.
            throw ApprovalException.cannotPost();
        }
        if (!submissionRepository.markApproved(organizationId, row.id(), posted.entry().id(), approverId)) {
            throw ApprovalException.notPending();
        }
        auditEventRepository.record(
                approverId, organizationId, "LEDGER_ENTRY_APPROVED", "ledger_entry_submission",
                row.id().toString(), "journalEntryId=" + posted.entry().id());
        auditEventRepository.record(
                approverId, organizationId, "LEDGER_EVENT_POSTED", "journal_entry",
                posted.entry().id().toString(), row.entryEvent());
    }

    // ------------------------------------------------------------------ reads

    public SubmissionView get(UUID callerId, UUID organizationId, UUID submissionId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        Viewer viewer = viewer(callerId, organizationId);
        SubmissionRow row = submissionRepository.findById(organizationId, submissionId).orElseThrow(ApprovalException::notFound);
        List<SubmissionView> views = views(viewer, organizationId, List.of(row));
        if (views.isEmpty()) {
            throw ApprovalException.notFound();
        }
        return views.get(0);
    }

    /** Entries waiting for approval that the caller may see; {@code viewer.canApprove} marks the ones they can act on. */
    public List<SubmissionView> pending(UUID callerId, UUID organizationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        Viewer viewer = viewer(callerId, organizationId);
        Set<UUID> businesses = new LinkedHashSet<>(viewer.adminBusinessIds());
        businesses.addAll(policyRepository.listBusinessesWhereNamedApprover(organizationId, callerId));
        List<SubmissionRow> rows = submissionRepository.listPending(organizationId, viewer.orgAdmin(), businesses);
        return views(viewer, organizationId, rows);
    }

    /**
     * Decided submissions. Organization admins see all of them; others see the businesses they administer and anything
     * they submitted or decided themselves.
     */
    public List<SubmissionView> history(
            UUID callerId,
            UUID organizationId,
            SubmissionStatus status,
            UUID businessId,
            LocalDate fromDate,
            LocalDate toDate,
            int page,
            int size) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        if (status == SubmissionStatus.PENDING) {
            throw ApprovalException.validation("Use the pending list for entries that are waiting");
        }
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw ApprovalException.validation("fromDate must be on or before toDate");
        }
        Viewer viewer = viewer(callerId, organizationId);
        ZoneId zone = ZoneId.of(organizationRepository.findTimezoneOrDefault(organizationId));
        Instant from = fromDate == null ? null : fromDate.atStartOfDay(zone).toInstant();
        Instant before = toDate == null ? null : toDate.plusDays(1).atStartOfDay(zone).toInstant();
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(page, 0) * limit;
        List<SubmissionRow> rows = submissionRepository.listHistory(
                organizationId, viewer.orgAdmin(), viewer.adminBusinessIds(), callerId,
                status, businessId, from, before, limit, offset);
        return views(viewer, organizationId, rows);
    }

    /**
     * Waiting and recently rejected entries on one ledger, shown apart from its posted transactions. Approvers of the
     * business see everyone's; others see only their own.
     */
    public List<SubmissionView> forLedger(UUID callerId, UUID organizationId, UUID ledgerId) {
        authorizationService.requireLedgerRead(callerId, organizationId, ledgerId);
        Viewer viewer = viewer(callerId, organizationId);
        LedgerRow ledger = ledgerRepository
                .findByOrganizationAndId(organizationId, ledgerId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        boolean seesAll = viewer.orgAdmin()
                || (ledger.businessId() != null && viewer.adminBusinessIds().contains(ledger.businessId()));
        List<SubmissionRow> rows = submissionRepository.listOpenForLedger(organizationId, ledgerId, seesAll ? null : callerId);
        return views(viewer, organizationId, rows);
    }

    /**
     * The approval thread behind a posted entry: who sent it, any send-backs, reviews and the final approval. Empty
     * when the entry was posted directly, or when the caller may read the ledger but not its approval history.
     */
    public Optional<SubmissionView> forJournalEntry(UUID callerId, UUID organizationId, UUID ledgerId, UUID entryId) {
        authorizationService.requireLedgerRead(callerId, organizationId, ledgerId);
        Viewer viewer = viewer(callerId, organizationId);
        return submissionRepository
                .findByJournalEntry(organizationId, entryId)
                .filter(row -> row.ledgerId().equals(ledgerId))
                .flatMap(row -> views(viewer, organizationId, List.of(row)).stream().findFirst());
    }

    /** For the idempotency status lookup: the submission stored under this key, if the caller may see it. */
    public Optional<SubmissionView> findByIdempotencyKey(UUID callerId, UUID organizationId, String idempotencyKey) {
        Viewer viewer = viewer(callerId, organizationId);
        return submissionRepository
                .findByIdempotencyKey(organizationId, normalizeKey(idempotencyKey))
                .flatMap(row -> views(viewer, organizationId, List.of(row)).stream().findFirst());
    }

    // ------------------------------------------------------------------ views

    private SubmissionView requireView(UUID callerId, UUID organizationId, UUID submissionId) {
        SubmissionRow row = submissionRepository.findById(organizationId, submissionId).orElseThrow(ApprovalException::notFound);
        return view(callerId, organizationId, row);
    }

    private SubmissionView view(UUID callerId, UUID organizationId, SubmissionRow row) {
        List<SubmissionView> views = views(viewer(callerId, organizationId), organizationId, List.of(row));
        if (views.isEmpty()) {
            throw ApprovalException.notFound();
        }
        return views.get(0);
    }

    private List<SubmissionView> views(Viewer viewer, UUID organizationId, List<SubmissionRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = rows.stream().map(SubmissionRow::id).toList();
        Map<UUID, Set<UUID>> pools = submissionRepository.listPools(ids);
        Map<UUID, List<DecisionRow>> decisionsById = submissionRepository.listDecisions(ids);
        Map<UUID, List<ActivityRow>> activityById = submissionRepository.listActivity(ids);
        EligibilityCache cache = new EligibilityCache();
        List<SubmissionView> views = new ArrayList<>();
        Set<UUID> nameIds = new HashSet<>();
        Map<UUID, Set<UUID>> currentPools = new HashMap<>();
        for (SubmissionRow row : rows) {
            Set<UUID> frozen = pools.getOrDefault(row.id(), Set.of());
            List<DecisionRow> decisions = decisionsById.getOrDefault(row.id(), List.of());
            if (!canSee(viewer, row, frozen, decisions)) {
                continue;
            }
            Set<UUID> current = isOpen(row)
                    ? currentPool(organizationId, row, frozen, cache)
                    : frozen;
            currentPools.put(row.id(), current);
            nameIds.addAll(current);
        }
        Map<UUID, String> names = policyRepository.displayNames(nameIds);
        for (SubmissionRow row : rows) {
            Set<UUID> current = currentPools.get(row.id());
            if (current == null) {
                continue;
            }
            List<DecisionRow> decisions = decisionsById.getOrDefault(row.id(), List.of());
            List<ActivityRow> activity = activityById.getOrDefault(row.id(), List.of());
            Set<UUID> orgAdmins = isOpen(row) ? orgAdmins(organizationId, cache) : Set.of();
            views.add(toView(viewer, row, current, decisions, activity, orgAdmins, names));
        }
        return views;
    }

    private SubmissionView toView(
            Viewer viewer,
            SubmissionRow row,
            Set<UUID> pool,
            List<DecisionRow> decisions,
            List<ActivityRow> activity,
            Set<UUID> orgAdmins,
            Map<UUID, String> names) {
        ApprovalEvaluator.Outcome outcome = ApprovalEvaluator.evaluate(
                row.approverSource(), row.quorum(), row.orgAdminRequired(), row.orgAdminOverride(),
                pool, approvalsOf(decisions));
        Map<UUID, DecisionRow> decisionByUser = new HashMap<>();
        decisions.forEach(d -> decisionByUser.put(d.userId(), d));
        List<ApproverView> approvers = pool.stream()
                .map(userId -> new ApproverView(
                        userId,
                        names.get(userId),
                        Optional.ofNullable(decisionByUser.get(userId)).map(d -> d.decision().name()).orElse(null)))
                .toList();
        long businessApprovals = decisions.stream()
                .filter(d -> d.decision() == SubmissionStatus.APPROVED && d.asBusinessApprover())
                .count();
        int businessNeeded = !row.approverSource().equals(ApproverSource.NONE) && !pool.isEmpty()
                ? (row.quorum() == ApprovalQuorum.ALL ? pool.size() : 1)
                : 0;
        Progress progress = new Progress(
                row.approverSource() != ApproverSource.NONE,
                outcome.businessLevelMet(),
                businessNeeded,
                (int) businessApprovals,
                row.orgAdminRequired(),
                outcome.orgLevelMet(),
                approvers);
        DecisionRow mine = decisionByUser.get(viewer.userId());
        boolean pending = row.status() == SubmissionStatus.PENDING;
        boolean open = isOpen(row);
        boolean submitter = row.submittedByUserId().equals(viewer.userId());
        Capacity capacity = open && mine == null ? capacity(viewer, row, pool) : Capacity.NONE;
        List<ReviewView> reviews = activity.stream()
                .filter(a -> a.kind() == ActivityKind.REVIEWED && a.revision() == row.revision())
                .map(a -> new ReviewView(a.userId(), a.displayName(), a.note(), a.at()))
                .toList();
        boolean reviewedByMe = reviews.stream().anyMatch(r -> r.userId().equals(viewer.userId()));
        // Everyone who could approve this entry now. When the viewer is the only one, a review alone settles nothing.
        Set<UUID> canApproveNow = new LinkedHashSet<>(pool);
        if (ApprovalEvaluator.orgAdminCanApprove(row.approverSource(), row.orgAdminRequired(), row.orgAdminOverride(), pool)) {
            canApproveNow.addAll(orgAdmins);
        }
        canApproveNow.remove(row.submittedByUserId());
        boolean soleApprover =
                capacity.canApprove() && canApproveNow.size() == 1 && canApproveNow.contains(viewer.userId());
        ViewerActions actions = new ViewerActions(
                pending && capacity.canApprove(),
                capacity.canReject(),
                open && submitter,
                mine == null ? null : mine.decision().name(),
                pending && capacity.canReject(),
                pending && capacity.canReject() && !reviewedByMe,
                row.status() == SubmissionStatus.CHANGES_REQUESTED && submitter,
                reviewedByMe,
                soleApprover);

        return new SubmissionView(
                row.id(),
                row.businessId(),
                row.businessName(),
                row.ledgerId(),
                row.ledgerName(),
                row.ledgerDirection(),
                row.entryEvent(),
                row.amountPaise(),
                row.entryDate(),
                row.description(),
                row.reference(),
                row.status().name(),
                row.submittedByUserId(),
                row.submittedByName(),
                row.submittedAt(),
                row.decidedAt(),
                row.decidedByUserId(),
                row.decidedByName(),
                row.decisionNote(),
                row.journalEntryId(),
                new PolicyView(row.approverSource().name(), row.quorum().name(), row.orgAdminRequired(), row.orgAdminOverride()),
                progress,
                decisions.stream()
                        .map(d -> new DecisionView(
                                d.userId(), d.displayName(), d.decision().name(), d.asBusinessApprover(),
                                d.asOrgAdmin(), d.note(), d.decidedAt()))
                        .toList(),
                row.revision(),
                reviews,
                activity.stream()
                        .map(a -> new ActivityView(
                                a.kind().name(), a.userId(), a.displayName(), a.revision(), a.note(),
                                a.changeSummary(), a.at()))
                        .toList(),
                actions);
    }

    // ------------------------------------------------------------------ eligibility

    /** Per-request lookups shared across the submissions in one list. */
    private static final class EligibilityCache {
        final Map<UUID, Set<UUID>> adminsByBusiness = new HashMap<>();
        Set<UUID> activeMembers;
        Set<UUID> orgAdmins;
    }

    private Set<UUID> orgAdmins(UUID organizationId, EligibilityCache cache) {
        if (cache.orgAdmins == null) {
            cache.orgAdmins = policyRepository.listActiveOrgAdminIds(organizationId);
        }
        return cache.orgAdmins;
    }

    private record Viewer(UUID userId, boolean orgAdmin, Set<UUID> adminBusinessIds) {}

    private record Capacity(boolean asBusinessApprover, boolean asOrgAdmin, boolean canReject) {
        static final Capacity NONE = new Capacity(false, false, false);

        boolean canApprove() {
            return asBusinessApprover || asOrgAdmin;
        }
    }

    private Viewer viewer(UUID callerId, UUID organizationId) {
        Set<UUID> adminBusinesses = new HashSet<>();
        for (var assignment : assignmentRepository.listActiveForUser(organizationId, callerId)) {
            if (assignment.businessRole() == BusinessRole.BUSINESS_ADMIN) {
                adminBusinesses.add(assignment.businessId());
            }
        }
        return new Viewer(callerId, isOrgAdmin(callerId, organizationId), Set.copyOf(adminBusinesses));
    }

    private boolean isOrgAdmin(UUID callerId, UUID organizationId) {
        return membershipRepository
                .findActiveMembership(organizationId, callerId)
                .map(m -> m.orgRole() == OrgRole.ORG_ADMIN)
                .orElse(false);
    }

    private static boolean canSee(Viewer viewer, SubmissionRow row, Set<UUID> frozenPool, List<DecisionRow> decisions) {
        return viewer.orgAdmin()
                || row.submittedByUserId().equals(viewer.userId())
                || viewer.adminBusinessIds().contains(row.businessId())
                || frozenPool.contains(viewer.userId())
                || decisions.stream().anyMatch(d -> d.userId().equals(viewer.userId()));
    }

    private static Capacity capacity(Viewer viewer, SubmissionRow row, Set<UUID> pool) {
        if (row.submittedByUserId().equals(viewer.userId())) {
            return Capacity.NONE;
        }
        boolean asBusiness = pool.contains(viewer.userId());
        boolean asOrgAdmin = viewer.orgAdmin()
                && ApprovalEvaluator.orgAdminCanApprove(
                        row.approverSource(), row.orgAdminRequired(), row.orgAdminOverride(), pool);
        return new Capacity(asBusiness, asOrgAdmin, asBusiness || viewer.orgAdmin());
    }

    /** Who may approve at the business level at submission time (never the submitter). */
    private Set<UUID> poolAtSubmission(UUID organizationId, UUID businessId, ApprovalPolicy policy, UUID submitterId) {
        Set<UUID> pool = switch (policy.approverSource()) {
            case NONE -> new LinkedHashSet<>();
            case BUSINESS_ADMINS -> new LinkedHashSet<>(policyRepository.listActiveBusinessAdminIds(organizationId, businessId));
            case CUSTOM -> {
                Set<UUID> active = policyRepository.listActiveMemberIds(organizationId);
                Set<UUID> named = new LinkedHashSet<>(policy.customApproverIds());
                named.retainAll(active);
                yield named;
            }
        };
        pool.remove(submitterId);
        return pool;
    }

    /**
     * Who counts at the business level now. {@code BUSINESS_ADMINS} + {@code ANY}: today's business admins (so a newly
     * added admin can approve). {@code ALL}, and {@code CUSTOM}: the frozen pool minus people no longer eligible.
     */
    private Set<UUID> currentPool(
            UUID organizationId,
            SubmissionRow row,
            Set<UUID> frozenPool,
            EligibilityCache cache) {
        Set<UUID> pool = switch (row.approverSource()) {
            case NONE -> new LinkedHashSet<>();
            case BUSINESS_ADMINS -> {
                Set<UUID> admins = cache.adminsByBusiness.computeIfAbsent(
                        row.businessId(), b -> policyRepository.listActiveBusinessAdminIds(organizationId, b));
                if (row.quorum() == ApprovalQuorum.ANY) {
                    yield new LinkedHashSet<>(admins);
                }
                Set<UUID> still = new LinkedHashSet<>(frozenPool);
                still.retainAll(admins);
                yield still;
            }
            case CUSTOM -> {
                if (cache.activeMembers == null) {
                    cache.activeMembers = policyRepository.listActiveMemberIds(organizationId);
                }
                Set<UUID> active = cache.activeMembers;
                Set<UUID> still = new LinkedHashSet<>(frozenPool);
                still.retainAll(active);
                yield still;
            }
        };
        pool.remove(row.submittedByUserId());
        return pool;
    }

    private static List<ApprovalEvaluator.Approval> approvalsOf(Collection<DecisionRow> decisions) {
        return decisions.stream()
                .filter(d -> d.decision() == SubmissionStatus.APPROVED)
                .map(d -> new ApprovalEvaluator.Approval(d.userId(), d.asBusinessApprover(), d.asOrgAdmin()))
                .toList();
    }

    private static String trimNote(String note, boolean required) {
        String trimmed = note == null ? "" : note.trim();
        if (required && trimmed.isEmpty()) {
            throw ApprovalException.validation("A reason is required to reject an entry");
        }
        if (trimmed.length() > NOTE_MAX) {
            throw ApprovalException.validation("Keep the note under " + NOTE_MAX + " characters");
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String requireNote(String note, String missingMessage) {
        String trimmed = note == null ? "" : note.trim();
        if (trimmed.isEmpty()) {
            throw ApprovalException.validation(missingMessage);
        }
        return trimNote(trimmed, false);
    }

    private static String normalizeKey(String key) {
        return key == null || key.isBlank() ? null : key.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    // ------------------------------------------------------------------ API shapes

    public record SubmissionView(
            UUID id,
            UUID businessId,
            String businessName,
            UUID ledgerId,
            String ledgerName,
            String ledgerDirection,
            String entryEvent,
            long amountPaise,
            LocalDate entryDate,
            String description,
            String reference,
            String status,
            UUID submittedByUserId,
            String submittedByDisplayName,
            Instant submittedAt,
            Instant decidedAt,
            UUID decidedByUserId,
            String decidedByDisplayName,
            String decisionNote,
            UUID journalEntryId,
            PolicyView policy,
            Progress progress,
            List<DecisionView> decisions,
            int revision,
            List<ReviewView> reviews,
            List<ActivityView> activity,
            ViewerActions viewer) {}

    public record PolicyView(String approverSource, String quorum, boolean orgAdminRequired, boolean orgAdminOverride) {}

    /**
     * {@code businessApprovalsNeeded} is 0 when the business level is skipped or has nobody eligible (an organization
     * admin then stands in).
     */
    public record Progress(
            boolean businessLevelRequired,
            boolean businessLevelMet,
            int businessApprovalsNeeded,
            int businessApprovals,
            boolean orgAdminRequired,
            boolean orgLevelMet,
            List<ApproverView> businessApprovers) {}

    public record ApproverView(UUID userId, String displayName, String decision) {}

    public record DecisionView(
            UUID userId,
            String displayName,
            String decision,
            boolean asBusinessApprover,
            boolean asOrgAdmin,
            String note,
            Instant decidedAt) {}

    /** Reviews of the current revision. */
    public record ReviewView(UUID userId, String displayName, String note, Instant reviewedAt) {}

    /** One step of the timeline; {@code changeSummary} says what a resend changed. */
    public record ActivityView(
            String kind, UUID userId, String displayName, int revision, String note, String changeSummary, Instant at) {}

    /**
     * What the caller may do. {@code soleApprover}: the caller is the only person who can approve, so a review alone
     * leaves the entry waiting.
     */
    public record ViewerActions(
            boolean canApprove,
            boolean canReject,
            boolean canWithdraw,
            String myDecision,
            boolean canRequestChanges,
            boolean canReview,
            boolean canResubmit,
            boolean reviewedByMe,
            boolean soleApprover) {}

    /** A resend of an entry that was sent back. {@code eventType} null keeps the current type. */
    public record Resubmit(
            int revision,
            EntryEventType eventType,
            long amountPaise,
            LocalDate entryDate,
            String description,
            String reference,
            String note) {}

}
