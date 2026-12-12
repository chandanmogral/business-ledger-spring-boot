package com.loctell.businessledger.server.ledgers;

import com.loctell.businessledger.server.approvals.EntryApprovalService;
import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.business.idempotency.AdminRequestCanonicalizer;
import com.loctell.businessledger.server.business.idempotency.AdminWriteIdempotencyGuard;
import com.loctell.businessledger.server.business.idempotency.AdminWriteOperation;
import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.ledger.JournalEntryService;
import com.loctell.businessledger.server.ledger.JournalEntryService.EntryWithLines;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.MoneyPaise;
import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.JournalEntry;
import com.loctell.businessledger.server.ledger.domain.JournalEntryLine;
import com.loctell.businessledger.server.ledger.domain.JournalEntryStatus;
import com.loctell.businessledger.server.ledger.idempotency.JournalIdempotencyGuard;
import com.loctell.businessledger.server.ledger.idempotency.JournalRequestCanonicalizer;
import com.loctell.businessledger.server.ledger.idempotency.JournalWriteOperation;
import com.loctell.businessledger.server.ledger.persistence.JournalEntryRepository;
import com.loctell.businessledger.server.ledger.persistence.JournalWriteIdempotencyRepository;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccountRoleRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository.LedgerRow;
import com.loctell.businessledger.server.ledgers.persistence.LedgerTransferRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerTransferRepository.TransferRow;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class LedgerJournalService {

    private final AuthorizationService authorizationService;
    private final OrganizationMembershipRepository membershipRepository;
    private final LedgerRepository ledgerRepository;
    private final LedgerAccountRoleRepository ledgerAccountRoleRepository;
    private final LedgerTransferRepository ledgerTransferRepository;
    private final JournalEntryRepository journalEntryRepository;
    private final ChartOfAccountsService chartOfAccountsService;
    private final JournalIdempotencyGuard idempotencyGuard;
    private final JournalWriteIdempotencyRepository writeIdempotencyRepository;
    private final AuditEventRepository auditEventRepository;
    private final JournalEntryService journalEntryService;
    private final AdminWriteIdempotencyGuard adminWriteIdempotencyGuard;
    private final com.loctell.businessledger.server.organizations.OrganizationCalendar organizationCalendar;
    private final LedgerEventPoster eventPoster;
    private final EntryApprovalService entryApprovalService;

    /**
     * {@code status}: {@code unknown}, {@code committed} (posted to the journal) or {@code submitted} (held for
     * approval; {@code submissionId} is set and {@code entryId} is null until it is approved).
     */
    public record IdempotencyWriteStatus(
            String status, String operation, UUID entryId, UUID ledgerId, UUID transferId, UUID submissionId) {
        public IdempotencyWriteStatus(String status, String operation, UUID entryId, UUID ledgerId, UUID transferId) {
            this(status, operation, entryId, ledgerId, transferId, null);
        }

        public static IdempotencyWriteStatus unknown() {
            return new IdempotencyWriteStatus("unknown", null, null, null, null, null);
        }
    }

    /** The result of a ledger event request: posted to the journal now, or held for approval. */
    public sealed interface EventOutcome {
        record Posted(EntryWithLines entry) implements EventOutcome {}

        record Submitted(EntryApprovalService.SubmissionView submission) implements EventOutcome {}
    }

    public LedgerJournalService(
            AuthorizationService authorizationService,
            OrganizationMembershipRepository membershipRepository,
            LedgerRepository ledgerRepository,
            LedgerAccountRoleRepository ledgerAccountRoleRepository,
            LedgerTransferRepository ledgerTransferRepository,
            JournalEntryRepository journalEntryRepository,
            ChartOfAccountsService chartOfAccountsService,
            JournalIdempotencyGuard idempotencyGuard,
            JournalWriteIdempotencyRepository writeIdempotencyRepository,
            AuditEventRepository auditEventRepository,
            JournalEntryService journalEntryService,
            AdminWriteIdempotencyGuard adminWriteIdempotencyGuard,
            com.loctell.businessledger.server.organizations.OrganizationCalendar organizationCalendar,
            LedgerEventPoster eventPoster,
            EntryApprovalService entryApprovalService) {
        this.authorizationService = authorizationService;
        this.membershipRepository = membershipRepository;
        this.ledgerRepository = ledgerRepository;
        this.ledgerAccountRoleRepository = ledgerAccountRoleRepository;
        this.ledgerTransferRepository = ledgerTransferRepository;
        this.journalEntryRepository = journalEntryRepository;
        this.chartOfAccountsService = chartOfAccountsService;
        this.idempotencyGuard = idempotencyGuard;
        this.writeIdempotencyRepository = writeIdempotencyRepository;
        this.auditEventRepository = auditEventRepository;
        this.journalEntryService = journalEntryService;
        this.adminWriteIdempotencyGuard = adminWriteIdempotencyGuard;
        this.organizationCalendar = organizationCalendar;
        this.eventPoster = eventPoster;
        this.entryApprovalService = entryApprovalService;
    }

    public record LedgerDetail(LedgerRow ledger, long balancePaise, boolean offsetAccountsUsePrimary) {}

    public record LedgerHistoryPage(List<EntryWithLines> entries, int page, int size) {}

    public record TransferDetail(TransferRow transfer, EntryWithLines outbound, EntryWithLines inbound) {}

    public record TransferReversalDetail(
            LedgerTransferRepository.TransferReversalRow reversal,
            TransferRow transfer,
            EntryWithLines outboundReversal,
            EntryWithLines inboundReversal) {}

    public List<LedgerDetail> listLedgers(UUID callerId, UUID organizationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        boolean orgAdmin =
                membershipRepository
                        .findActiveMembership(organizationId, callerId)
                        .map(m -> m.orgRole() == OrgRole.ORG_ADMIN)
                        .orElse(false);
        return ledgerRepository.listVisibleToUser(organizationId, callerId, orgAdmin).stream()
                .map(row -> detailFor(callerId, organizationId, row))
                .toList();
    }

    public LedgerDetail getLedger(UUID callerId, UUID organizationId, UUID ledgerId) {
        authorizationService.requireLedgerRead(callerId, organizationId, ledgerId);
        LedgerRow ledger =
                ledgerRepository
                        .findByOrganizationAndId(organizationId, ledgerId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        return detailFor(callerId, organizationId, ledger);
    }

    @Transactional
    public LedgerRow createLedger(
            UUID callerId,
            UUID organizationId,
            String displayName,
            String businessLabel,
            LedgerDirection direction,
            Map<String, UUID> roleAccounts) {
        return createLedger(
                callerId,
                organizationId,
                null,
                displayName,
                businessLabel,
                direction,
                roleAccounts,
                null);
    }

    @Transactional
    public LedgerRow createLedger(
            UUID callerId,
            UUID organizationId,
            UUID businessId,
            String displayName,
            String businessLabel,
            LedgerDirection direction,
            Map<String, UUID> roleAccounts) {
        return createLedger(
                callerId,
                organizationId,
                businessId,
                displayName,
                businessLabel,
                direction,
                roleAccounts,
                null);
    }

    @Transactional
    public LedgerRow createLedger(
            UUID callerId,
            UUID organizationId,
            UUID businessId,
            String displayName,
            String businessLabel,
            LedgerDirection direction,
            Map<String, UUID> roleAccounts,
            String idempotencyKey) {
        if (businessId != null) {
            authorizationService.requireLedgerSetup(callerId, organizationId, businessId);
        } else {
            authorizationService.requireOrganizationAdmin(callerId, organizationId);
        }
        byte[] digest =
                AdminRequestCanonicalizer.ledgerDigest(
                        organizationId,
                        businessId,
                        displayName,
                        businessLabel,
                        direction.name(),
                        roleAccounts);
        var replay =
                adminWriteIdempotencyGuard.matchingResult(
                        organizationId, idempotencyKey, AdminWriteOperation.CREATE_LEDGER, digest);
        if (replay.isPresent()) {
            return ledgerRepository
                    .findByOrganizationAndId(organizationId, replay.get())
                    .orElseThrow(IdempotencyConflictException::new);
        }
        UUID ledgerId =
                ledgerRepository.insert(
                        organizationId,
                        businessId,
                        displayName.trim(),
                        blankToNull(businessLabel),
                        direction);
        applyRoleMappings(organizationId, ledgerId, direction, roleAccounts);
        String auditContext = businessId == null ? null : "businessId=" + businessId;
        auditEventRepository.record(
                callerId, organizationId, "LEDGER_CREATED", "ledger", ledgerId.toString(), auditContext);
        UUID resultId =
                adminWriteIdempotencyGuard.registerOrReplay(
                        organizationId, idempotencyKey, AdminWriteOperation.CREATE_LEDGER, digest, ledgerId);
        return ledgerRepository
                .findByOrganizationAndId(organizationId, resultId)
                .orElseThrow(IdempotencyConflictException::new);
    }

    public LedgerHistoryPage ledgerHistory(
            UUID callerId,
            UUID organizationId,
            UUID ledgerId,
            LocalDate fromDate,
            LocalDate toDate,
            String entryEvent,
            int page,
            int size) {
        authorizationService.requireLedgerRead(callerId, organizationId, ledgerId);
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw LedgerValidationException.badRequest("fromDate must be on or before toDate");
        }
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(page, 0) * limit;
        String eventFilter = entryEvent == null || entryEvent.isBlank() ? null : entryEvent.trim();
        if (eventFilter != null) {
            try {
                EntryEventType.valueOf(eventFilter);
            } catch (IllegalArgumentException e) {
                throw LedgerValidationException.badRequest("Unknown entryEvent filter");
            }
        }
        List<JournalEntry> headers =
                journalEntryRepository.listPostedByLedger(
                        organizationId, ledgerId, fromDate, toDate, eventFilter, limit, offset);
        List<UUID> ids = headers.stream().map(JournalEntry::id).toList();
        Map<UUID, List<JournalEntryLine>> linesById = journalEntryRepository.findLinesByEntryIds(ids);
        List<EntryWithLines> entries =
                headers.stream().map(h -> new EntryWithLines(h, linesById.getOrDefault(h.id(), List.of()))).toList();
        return new LedgerHistoryPage(entries, page, limit);
    }

    public EntryWithLines getLedgerEntry(UUID callerId, UUID organizationId, UUID ledgerId, UUID entryId) {
        authorizationService.requireLedgerRead(callerId, organizationId, ledgerId);
        JournalEntry header =
                journalEntryRepository
                        .findPostedByLedgerAndId(organizationId, ledgerId, entryId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        List<JournalEntryLine> lines = journalEntryRepository.findLinesByEntryId(entryId);
        return new EntryWithLines(header, lines);
    }

    /**
     * Posts a ledger event directly. For callers that never expect an entry to be held for approval (tests, tooling);
     * the API uses {@link #submitOrPostEvent}.
     *
     * @throws IllegalStateException when the organization holds this caller's entries for approval
     */
    @Transactional
    public EntryWithLines postEvent(
            UUID callerId,
            UUID organizationId,
            UUID ledgerId,
            EntryEventType eventType,
            long amountPaise,
            LocalDate entryDate,
            String description,
            String reference,
            String idempotencyKey) {
        EventOutcome outcome = submitOrPostEvent(
                callerId, organizationId, ledgerId, eventType, amountPaise, entryDate, description, reference,
                idempotencyKey);
        if (outcome instanceof EventOutcome.Posted posted) {
            return posted.entry();
        }
        throw new IllegalStateException("Entry was held for approval; use submitOrPostEvent");
    }

    /**
     * Posts a ledger event, or holds it for approval when the organization requires approval and the caller is neither
     * an organization admin nor a business admin of the ledger's business (ADR-0004). A repeated idempotency key returns
     * the original outcome.
     */
    @Transactional
    public EventOutcome submitOrPostEvent(
            UUID callerId,
            UUID organizationId,
            UUID ledgerId,
            EntryEventType eventType,
            long amountPaise,
            LocalDate entryDate,
            String description,
            String reference,
            String idempotencyKey) {
        authorizationService.requireLedgerPost(callerId, organizationId, ledgerId);
        LedgerRow ledger =
                ledgerRepository
                        .findByOrganizationAndId(organizationId, ledgerId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (ledger.direction() == null || !eventType.allowedFor(ledger.direction())) {
            throw LedgerValidationException.badRequest("Event type not allowed for ledger direction");
        }
        if (eventType == EntryEventType.TRANSFER_IN || eventType == EntryEventType.TRANSFER_OUT) {
            throw LedgerValidationException.badRequest("Use transfer API for inter-ledger movements");
        }
        long paise = MoneyPaise.requirePositivePaise(amountPaise);
        byte[] digest =
                JournalRequestCanonicalizer.postEventDigest(
                        ledgerId, eventType.name(), paise, entryDate, description, reference);
        var retry =
                idempotencyGuard.findRetryMatch(organizationId, idempotencyKey, JournalWriteOperation.POST_EVENT, digest);
        if (retry.isPresent()) {
            return new EventOutcome.Posted(new EntryWithLines(retry.get().entry(), retry.get().lines()));
        }
        var submittedBefore = entryApprovalService.findRetry(callerId, organizationId, idempotencyKey, digest);
        if (submittedBefore.isPresent()) {
            return new EventOutcome.Submitted(submittedBefore.get());
        }
        if (entryApprovalService.requiresApproval(callerId, organizationId, ledger)) {
            return new EventOutcome.Submitted(entryApprovalService.submit(
                    callerId, organizationId, ledger, eventType, paise, entryDate, description, reference,
                    idempotencyKey, digest));
        }
        JournalEntry entry =
                eventPoster
                        .post(organizationId, ledger, eventType, paise, entryDate, description, reference, callerId, callerId)
                        .entry();
        var resolved =
                idempotencyGuard.registerOrResolve(
                        organizationId, idempotencyKey, JournalWriteOperation.POST_EVENT, digest, entry.id());
        if (resolved.entry().id().equals(entry.id())) {
            auditEventRepository.record(
                    callerId,
                    organizationId,
                    "LEDGER_EVENT_POSTED",
                    "journal_entry",
                    entry.id().toString(),
                    eventType.name());
        }
        return new EventOutcome.Posted(new EntryWithLines(resolved.entry(), resolved.lines()));
    }

    @Transactional
    public TransferDetail transfer(
            UUID callerId,
            UUID organizationId,
            UUID sourceLedgerId,
            UUID destinationLedgerId,
            long amountPaise,
            LocalDate entryDate,
            String description,
            String reference,
            String idempotencyKey) {
        if (sourceLedgerId.equals(destinationLedgerId)) {
            throw LedgerValidationException.badRequest("Source and destination ledgers must differ");
        }
        authorizationService.requireLedgerManage(callerId, organizationId, sourceLedgerId);
        authorizationService.requireLedgerManage(callerId, organizationId, destinationLedgerId);
        LedgerRow source =
                ledgerRepository
                        .findByOrganizationAndId(organizationId, sourceLedgerId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        LedgerRow destination =
                ledgerRepository
                        .findByOrganizationAndId(organizationId, destinationLedgerId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        long paise = MoneyPaise.requirePositivePaise(amountPaise);
        byte[] digest =
                JournalRequestCanonicalizer.transferDigest(
                        sourceLedgerId, destinationLedgerId, paise, entryDate, description, reference);
        var existing =
                idempotencyGuard.findRetryMatch(organizationId, idempotencyKey, JournalWriteOperation.TRANSFER, digest);
        if (existing.isPresent()) {
            return loadTransferByEntry(organizationId, existing.get().entry());
        }
        Map<LedgerAccountRole, UUID> sourceRoles =
                ledgerAccountRoleRepository.loadRoles(organizationId, sourceLedgerId);
        Map<LedgerAccountRole, UUID> destRoles =
                ledgerAccountRoleRepository.loadRoles(organizationId, destinationLedgerId);
        var outLines =
                LedgerEventPostingRules.buildEventLines(
                        EntryEventType.TRANSFER_OUT, source.direction(), paise, sourceRoles);
        var inLines =
                LedgerEventPostingRules.buildEventLines(
                        EntryEventType.TRANSFER_IN, destination.direction(), paise, destRoles);
        Instant postedAt = Instant.now();
        JournalEntry outbound =
                journalEntryRepository.insertLedgerPosted(
                        organizationId,
                        sourceLedgerId,
                        EntryEventType.TRANSFER_OUT.name(),
                        paise,
                        null,
                        entryDate,
                        description.trim(),
                        blankToNull(reference),
                        callerId,
                        callerId,
                        postedAt);
        JournalEntry inbound =
                journalEntryRepository.insertLedgerPosted(
                        organizationId,
                        destinationLedgerId,
                        EntryEventType.TRANSFER_IN.name(),
                        paise,
                        null,
                        entryDate,
                        description.trim(),
                        blankToNull(reference),
                        callerId,
                        callerId,
                        postedAt);
        List<JournalEntryLine> outboundJournal =
                LedgerEventPostingRules.toJournalLines(organizationId, outbound.id(), outLines);
        List<JournalEntryLine> inboundJournal =
                LedgerEventPostingRules.toJournalLines(organizationId, inbound.id(), inLines);
        journalEntryRepository.insertLines(organizationId, outbound.id(), outboundJournal);
        journalEntryRepository.insertLines(organizationId, inbound.id(), inboundJournal);
        UUID transferId =
                ledgerTransferRepository.insert(
                        organizationId, sourceLedgerId, destinationLedgerId, paise, outbound.id(), inbound.id());
        journalEntryRepository.updateTransferId(organizationId, outbound.id(), transferId);
        journalEntryRepository.updateTransferId(organizationId, inbound.id(), transferId);
        idempotencyGuard.registerOrResolve(
                organizationId, idempotencyKey, JournalWriteOperation.TRANSFER, digest, outbound.id());
        auditEventRepository.record(
                callerId, organizationId, "LEDGER_TRANSFER", "ledger_transfer", transferId.toString(), null);
        TransferRow row = ledgerTransferRepository.findById(organizationId, transferId).orElseThrow();
        return new TransferDetail(row, new EntryWithLines(outbound, outboundJournal), new EntryWithLines(inbound, inboundJournal));
    }

    public TransferDetail getTransfer(UUID callerId, UUID organizationId, UUID transferId) {
        TransferRow row =
                ledgerTransferRepository
                        .findById(organizationId, transferId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        authorizationService.requireLedgerRead(callerId, organizationId, row.sourceLedgerId());
        authorizationService.requireLedgerRead(callerId, organizationId, row.destinationLedgerId());
        EntryWithLines outbound =
                journalEntryService.getEntry(callerId, organizationId, row.outboundEntryId());
        EntryWithLines inbound =
                journalEntryService.getEntry(callerId, organizationId, row.inboundEntryId());
        return new TransferDetail(row, outbound, inbound);
    }

    @Transactional
    public EntryWithLines reverseLedgerEntry(
            UUID callerId,
            UUID organizationId,
            UUID routeLedgerId,
            UUID entryId,
            String description,
            String reference,
            String reversalReason,
            String idempotencyKey) {
        JournalEntry original =
                journalEntryRepository
                        .findByOrganizationAndId(organizationId, entryId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (original.ledgerId() == null || !original.ledgerId().equals(routeLedgerId)) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        authorizationService.requireLedgerManage(callerId, organizationId, original.ledgerId());
        return journalEntryService.reversePosted(
                callerId, organizationId, entryId, description, reference, reversalReason, idempotencyKey);
    }

    /**
     * Reverses both sides of a transfer in one transaction, or neither. Each side gets a reversal
     * entry linked to its original (reverses_entry_id / reversed_by_entry_id) and to the original
     * transfer (transfer_id), and the pair is recorded in ledger_transfer_reversal. Requires a
     * reason and ledger-manage access on both ledgers, re-checked on every request.
     */
    @Transactional
    public TransferReversalDetail reverseTransfer(
            UUID callerId,
            UUID organizationId,
            UUID transferId,
            String description,
            String reference,
            String reason,
            String idempotencyKey) {
        TransferRow unlocked =
                ledgerTransferRepository
                        .findById(organizationId, transferId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        authorizationService.requireLedgerManage(callerId, organizationId, unlocked.sourceLedgerId());
        authorizationService.requireLedgerManage(callerId, organizationId, unlocked.destinationLedgerId());
        if (reason == null || reason.isBlank()) {
            throw LedgerValidationException.badRequest("Reversal reason is required");
        }
        if (description == null || description.isBlank()) {
            throw LedgerValidationException.badRequest("Description is required");
        }
        byte[] digest =
                JournalRequestCanonicalizer.reverseTransferDigest(transferId, description, reference, reason);
        TransferRow transfer =
                ledgerTransferRepository
                        .lockById(organizationId, transferId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        var retry =
                idempotencyGuard.findRetryMatch(
                        organizationId, idempotencyKey, JournalWriteOperation.REVERSE_TRANSFER, digest);
        if (retry.isPresent()) {
            return loadTransferReversalByOutbound(organizationId, retry.get().entry().id());
        }
        if (ledgerTransferRepository.findReversalByTransfer(organizationId, transferId).isPresent()) {
            throw LedgerValidationException.badRequest("Transfer is already reversed");
        }
        JournalEntry outbound =
                journalEntryRepository
                        .findByOrganizationAndId(organizationId, transfer.outboundEntryId())
                        .orElseThrow(() -> LedgerValidationException.badRequest("Transfer is not reversible"));
        JournalEntry inbound =
                journalEntryRepository
                        .findByOrganizationAndId(organizationId, transfer.inboundEntryId())
                        .orElseThrow(() -> LedgerValidationException.badRequest("Transfer is not reversible"));
        requireReversibleSide(outbound, transfer, transfer.sourceLedgerId(), EntryEventType.TRANSFER_OUT);
        requireReversibleSide(inbound, transfer, transfer.destinationLedgerId(), EntryEventType.TRANSFER_IN);

        List<JournalEntryLine> outLines =
                swappedLines(organizationId, journalEntryRepository.findLinesByEntryId(outbound.id()));
        List<JournalEntryLine> inLines =
                swappedLines(organizationId, journalEntryRepository.findLinesByEntryId(inbound.id()));
        Instant postedAt = Instant.now();
        String trimmedReason = reason.trim();
        // Reversals are dated today in the organization time zone (Phase 4 decision).
        LocalDate reversalDate = organizationCalendar.today(organizationId);
        JournalEntry outReversal =
                journalEntryRepository.insertLedgerReversalPosted(
                        organizationId,
                        outbound.ledgerId(),
                        outbound.amountPaise(),
                        outbound.entryEvent(),
                        reversalDate,
                        description.trim(),
                        blankToNull(reference),
                        trimmedReason,
                        callerId,
                        callerId,
                        outbound.id(),
                        postedAt);
        JournalEntry inReversal =
                journalEntryRepository.insertLedgerReversalPosted(
                        organizationId,
                        inbound.ledgerId(),
                        inbound.amountPaise(),
                        inbound.entryEvent(),
                        reversalDate,
                        description.trim(),
                        blankToNull(reference),
                        trimmedReason,
                        callerId,
                        callerId,
                        inbound.id(),
                        postedAt);
        journalEntryRepository.insertLines(organizationId, outReversal.id(), outLines);
        journalEntryRepository.insertLines(organizationId, inReversal.id(), inLines);
        journalEntryRepository.updateTransferId(organizationId, outReversal.id(), transferId);
        journalEntryRepository.updateTransferId(organizationId, inReversal.id(), transferId);
        if (!journalEntryRepository.linkReversalOnOriginal(organizationId, outbound.id(), outReversal.id())
                || !journalEntryRepository.linkReversalOnOriginal(organizationId, inbound.id(), inReversal.id())) {
            // Throwing rolls back both sides, so a transfer is never left half reversed.
            throw LedgerValidationException.badRequest("Transfer is already reversed");
        }
        UUID reversalId =
                ledgerTransferRepository.insertReversal(
                        organizationId, transferId, outReversal.id(), inReversal.id(), trimmedReason, callerId);
        var resolved =
                idempotencyGuard.registerOrResolve(
                        organizationId, idempotencyKey, JournalWriteOperation.REVERSE_TRANSFER, digest, outReversal.id());
        if (!resolved.entry().id().equals(outReversal.id())) {
            return loadTransferReversalByOutbound(organizationId, resolved.entry().id());
        }
        auditEventRepository.record(
                callerId,
                organizationId,
                "LEDGER_TRANSFER_REVERSED",
                "ledger_transfer",
                transferId.toString(),
                "reversalId=" + reversalId);
        return loadTransferReversalByOutbound(organizationId, outReversal.id());
    }

    public TransferReversalDetail getTransferReversal(UUID callerId, UUID organizationId, UUID transferId) {
        TransferRow row =
                ledgerTransferRepository
                        .findById(organizationId, transferId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        authorizationService.requireLedgerRead(callerId, organizationId, row.sourceLedgerId());
        authorizationService.requireLedgerRead(callerId, organizationId, row.destinationLedgerId());
        var reversal =
                ledgerTransferRepository
                        .findReversalByTransfer(organizationId, transferId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        return loadTransferReversalByOutbound(organizationId, reversal.outboundReversalEntryId());
    }

    private static void requireReversibleSide(
            JournalEntry entry, TransferRow transfer, UUID expectedLedgerId, EntryEventType expectedEvent) {
        boolean valid =
                entry.status() == JournalEntryStatus.POSTED
                        && expectedLedgerId.equals(entry.ledgerId())
                        && transfer.id().equals(entry.transferId())
                        && expectedEvent.name().equals(entry.entryEvent())
                        && entry.reversesEntryId() == null
                        && entry.amountPaise() != null
                        && entry.amountPaise() == transfer.amountPaise();
        if (!valid) {
            throw LedgerValidationException.badRequest("Transfer is not reversible");
        }
        if (entry.reversedByEntryId() != null) {
            throw LedgerValidationException.badRequest("Transfer is already reversed");
        }
    }

    private List<JournalEntryLine> swappedLines(UUID organizationId, List<JournalEntryLine> originals) {
        if (originals.size() < 2) {
            throw LedgerValidationException.badRequest("Transfer is not reversible");
        }
        long debits = 0L;
        long credits = 0L;
        List<JournalEntryLine> swapped = new java.util.ArrayList<>();
        for (JournalEntryLine line : originals) {
            chartOfAccountsService.requireActiveAccount(organizationId, line.accountId());
            swapped.add(
                    new JournalEntryLine(
                            UUID.randomUUID(),
                            organizationId,
                            null,
                            line.lineNumber(),
                            line.accountId(),
                            line.creditAmount(),
                            line.debitAmount(),
                            line.creditPaise(),
                            line.debitPaise(),
                            Instant.now()));
            debits = Math.addExact(debits, line.creditPaise());
            credits = Math.addExact(credits, line.debitPaise());
        }
        if (debits != credits) {
            throw LedgerValidationException.badRequest("Journal entry is not balanced");
        }
        return swapped;
    }

    private TransferReversalDetail loadTransferReversalByOutbound(UUID organizationId, UUID outboundReversalEntryId) {
        var reversal =
                ledgerTransferRepository
                        .findReversalByOutboundEntry(organizationId, outboundReversalEntryId)
                        .orElseThrow(IdempotencyConflictException::new);
        TransferRow transfer =
                ledgerTransferRepository.findById(organizationId, reversal.transferId()).orElseThrow();
        JournalEntry out =
                journalEntryRepository
                        .findByOrganizationAndId(organizationId, reversal.outboundReversalEntryId())
                        .orElseThrow();
        JournalEntry in =
                journalEntryRepository
                        .findByOrganizationAndId(organizationId, reversal.inboundReversalEntryId())
                        .orElseThrow();
        return new TransferReversalDetail(
                reversal,
                transfer,
                new EntryWithLines(out, journalEntryRepository.findLinesByEntryId(out.id())),
                new EntryWithLines(in, journalEntryRepository.findLinesByEntryId(in.id())));
    }

    private LedgerDetail detailFor(UUID callerId, UUID organizationId, LedgerRow ledger) {
        return new LedgerDetail(ledger, balanceFor(callerId, organizationId, ledger), false);
    }

    /**
     * Outstanding balance is money still on the ledger: invoices, bills, openings, and inbound
     * transfers increase it; receipts, payments, notes, and outbound transfers decrease it.
     * A reversal flips that effect. The balance does not depend on a bank account.
     */
    private long balanceFor(UUID callerId, UUID organizationId, LedgerRow ledger) {
        authorizationService.requireLedgerRead(callerId, organizationId, ledger.id());
        if (ledger.direction() == null) {
            return 0L;
        }
        return journalEntryRepository.outstandingPaise(organizationId, ledger.id());
    }

  @Transactional(readOnly = true)
  public IdempotencyWriteStatus lookupIdempotencyWriteStatus(
          UUID callerId, UUID organizationId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return IdempotencyWriteStatus.unknown();
        }
        try {
            authorizationService.requireActiveMembership(callerId, organizationId);
        } catch (AuthorizationService.AuthorizationException e) {
            return IdempotencyWriteStatus.unknown();
        }
        var row =
                writeIdempotencyRepository
                        .find(organizationId, idempotencyKey.trim())
                        .orElse(null);
        if (row == null) {
            return submissionStatus(callerId, organizationId, idempotencyKey.trim());
        }
        JournalEntry entry =
                journalEntryRepository
                        .findByOrganizationAndId(organizationId, row.journalEntryId())
                        .orElse(null);
        if (entry == null || entry.ledgerId() == null || entry.status() != JournalEntryStatus.POSTED) {
            return IdempotencyWriteStatus.unknown();
        }
        try {
            authorizationService.requireLedgerRead(callerId, organizationId, entry.ledgerId());
        } catch (AuthorizationService.AuthorizationException e) {
            return IdempotencyWriteStatus.unknown();
        }
        return new IdempotencyWriteStatus(
                "committed",
                row.operation().name(),
                entry.id(),
                entry.ledgerId(),
                entry.transferId());
    }

    /** A key stored on an entry held for approval: {@code submitted} while it waits, {@code committed} once posted. */
    private IdempotencyWriteStatus submissionStatus(UUID callerId, UUID organizationId, String idempotencyKey) {
        var submission = entryApprovalService.findByIdempotencyKey(callerId, organizationId, idempotencyKey).orElse(null);
        if (submission == null) {
            return IdempotencyWriteStatus.unknown();
        }
        boolean posted = submission.journalEntryId() != null;
        return new IdempotencyWriteStatus(
                posted ? "committed" : "submitted",
                JournalWriteOperation.POST_EVENT.name(),
                submission.journalEntryId(),
                submission.ledgerId(),
                null,
                submission.id());
    }

    private TransferDetail loadTransferByEntry(UUID organizationId, JournalEntry entry) {
        if (entry.transferId() == null) {
            throw LedgerValidationException.badRequest("Transfer not linked");
        }
        TransferRow row = ledgerTransferRepository.findById(organizationId, entry.transferId()).orElseThrow();
        var outbound = journalEntryRepository.findByOrganizationAndId(organizationId, row.outboundEntryId()).orElseThrow();
        var inbound = journalEntryRepository.findByOrganizationAndId(organizationId, row.inboundEntryId()).orElseThrow();
        return new TransferDetail(
                row,
                new EntryWithLines(outbound, journalEntryRepository.findLinesByEntryId(outbound.id())),
                new EntryWithLines(inbound, journalEntryRepository.findLinesByEntryId(inbound.id())));
    }

    private void applyRoleMappings(
            UUID organizationId, UUID ledgerId, LedgerDirection direction, Map<String, UUID> roleAccounts) {
        Map<String, UUID> incoming =
                roleAccounts == null || roleAccounts.isEmpty()
                        ? defaultRoleAccounts(organizationId, direction)
                        : roleAccounts;
        Map<LedgerAccountRole, UUID> resolved = new HashMap<>();
        for (LedgerAccountRole role : LedgerAccountRole.values()) {
            if (incoming.containsKey(role.name())) {
                resolved.put(role, incoming.get(role.name()));
            }
        }
        UUID primary = resolved.get(LedgerAccountRole.PRIMARY);
        if (primary == null) {
            throw LedgerValidationException.badRequest("PRIMARY account role is required");
        }
        chartOfAccountsService.requireActiveAccount(organizationId, primary);
        for (var e : resolved.entrySet()) {
            chartOfAccountsService.requireActiveAccount(organizationId, e.getValue());
            ledgerAccountRoleRepository.upsertRole(organizationId, ledgerId, e.getKey(), e.getValue());
        }
        if (direction == LedgerDirection.RECEIVABLE) {
            requireRole(resolved, LedgerAccountRole.SALES, LedgerAccountRole.OPENING_BALANCE, LedgerAccountRole.CLEARING);
        } else {
            requireRole(resolved, LedgerAccountRole.EXPENSE, LedgerAccountRole.OPENING_BALANCE, LedgerAccountRole.CLEARING);
        }
    }

    /**
     * Built-in accounts used when a ledger is created without an explicit mapping. Each role gets its own
     * account so journal lines stay meaningful; balances themselves are computed from ledger entries.
     */
    private Map<String, UUID> defaultRoleAccounts(UUID organizationId, LedgerDirection direction) {
        Map<String, UUID> roles = new HashMap<>();
        roles.put(
                LedgerAccountRole.OPENING_BALANCE.name(),
                systemAccount(organizationId, "SYS-OPENING", "Opening balances", GlAccountType.EQUITY));
        roles.put(
                LedgerAccountRole.CLEARING.name(),
                systemAccount(organizationId, "SYS-CLEARING", "Cash and bank clearing", GlAccountType.ASSET));
        if (direction == LedgerDirection.RECEIVABLE) {
            roles.put(
                    LedgerAccountRole.PRIMARY.name(),
                    systemAccount(organizationId, "SYS-RECEIVABLE", "Customer receivables", GlAccountType.ASSET));
            roles.put(
                    LedgerAccountRole.SALES.name(),
                    systemAccount(organizationId, "SYS-SALES", "Sales", GlAccountType.REVENUE));
            roles.put(
                    LedgerAccountRole.RETURNS.name(),
                    systemAccount(organizationId, "SYS-SALES-RETURNS", "Sales returns", GlAccountType.REVENUE));
        } else {
            roles.put(
                    LedgerAccountRole.PRIMARY.name(),
                    systemAccount(organizationId, "SYS-PAYABLE", "Supplier payables", GlAccountType.LIABILITY));
            roles.put(
                    LedgerAccountRole.EXPENSE.name(),
                    systemAccount(organizationId, "SYS-PURCHASES", "Purchases and expenses", GlAccountType.EXPENSE));
            roles.put(
                    LedgerAccountRole.RETURNS.name(),
                    systemAccount(organizationId, "SYS-PURCHASE-RETURNS", "Purchase returns", GlAccountType.EXPENSE));
        }
        return roles;
    }

    private UUID systemAccount(UUID organizationId, String code, String name, GlAccountType type) {
        return chartOfAccountsService.ensureSystemAccount(organizationId, code, name, type).id();
    }

    private static void requireRole(Map<LedgerAccountRole, UUID> roles, LedgerAccountRole... required) {
        for (LedgerAccountRole role : required) {
            if (!roles.containsKey(role)) {
                throw LedgerValidationException.badRequest("Missing required role: " + role.name());
            }
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}