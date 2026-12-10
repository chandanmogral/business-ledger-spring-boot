package com.loctell.businessledger.server.ledger;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.ledger.domain.GlAccount;
import com.loctell.businessledger.server.ledger.domain.JournalEntry;
import com.loctell.businessledger.server.ledger.domain.JournalEntryLine;
import com.loctell.businessledger.server.ledger.domain.JournalEntryStatus;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
import com.loctell.businessledger.server.ledger.idempotency.JournalIdempotencyGuard;
import com.loctell.businessledger.server.ledger.idempotency.JournalRequestCanonicalizer;
import com.loctell.businessledger.server.ledger.idempotency.JournalWriteOperation;
import com.loctell.businessledger.server.ledger.persistence.JournalEntryRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class JournalEntryService {

    private final AuthorizationService authorizationService;
    private final ChartOfAccountsService chartOfAccountsService;
    private final JournalEntryRepository journalEntryRepository;
    private final JournalIdempotencyGuard idempotencyGuard;
    private final AuditEventRepository auditEventRepository;
    private final com.loctell.businessledger.server.organizations.OrganizationCalendar organizationCalendar;

    public JournalEntryService(
            AuthorizationService authorizationService,
            ChartOfAccountsService chartOfAccountsService,
            JournalEntryRepository journalEntryRepository,
            JournalIdempotencyGuard idempotencyGuard,
            AuditEventRepository auditEventRepository,
            com.loctell.businessledger.server.organizations.OrganizationCalendar organizationCalendar) {
        this.authorizationService = authorizationService;
        this.chartOfAccountsService = chartOfAccountsService;
        this.journalEntryRepository = journalEntryRepository;
        this.idempotencyGuard = idempotencyGuard;
        this.auditEventRepository = auditEventRepository;
        this.organizationCalendar = organizationCalendar;
    }

    public record LineInput(UUID accountId, BigDecimal debit, BigDecimal credit) {}

    public record EntryWithLines(JournalEntry entry, List<JournalEntryLine> lines) {}

    public record AccountLedgerPage(
            List<AccountLedgerLine> lines, int page, int size, BigDecimal openingBalance, BigDecimal closingBalance) {}

    public record AccountLedgerLine(
            UUID journalEntryId,
            LocalDate entryDate,
            String description,
            String reference,
            int lineNumber,
            BigDecimal debit,
            BigDecimal credit,
            BigDecimal runningBalance) {}

    public List<JournalEntry> listEntries(
            UUID callerId, UUID organizationId, JournalEntryStatus status, int page, int size) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(page, 0) * limit;
        return journalEntryRepository.listByOrganization(organizationId, status, limit, offset);
    }

    public EntryWithLines getEntry(UUID callerId, UUID organizationId, UUID entryId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        JournalEntry entry = requireEntry(organizationId, entryId);
        List<JournalEntryLine> lines = journalEntryRepository.findLinesByEntryId(entryId);
        return new EntryWithLines(entry, lines);
    }

    @Transactional
    public EntryWithLines createDraft(
            UUID callerId,
            UUID organizationId,
            LocalDate entryDate,
            String description,
            String reference,
            List<LineInput> lineInputs,
            String idempotencyKey) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        byte[] digest = JournalRequestCanonicalizer.createDraftDigest(entryDate, description, reference, lineInputs);
        var retry = idempotencyGuard.findRetryMatch(organizationId, idempotencyKey, JournalWriteOperation.CREATE_DRAFT, digest);
        if (retry.isPresent()) {
            return new EntryWithLines(retry.get().entry(), retry.get().lines());
        }
        List<JournalEntryLine> lines = buildLines(organizationId, null, lineInputs);
        validateDraftRules(lines);
        JournalEntry entry =
                journalEntryRepository.insertDraft(
                        organizationId, entryDate, description.trim(), blankToNull(reference), callerId, null);
        journalEntryRepository.insertLines(organizationId, entry.id(), lines);
        var resolved =
                idempotencyGuard.registerOrResolve(
                        organizationId, idempotencyKey, JournalWriteOperation.CREATE_DRAFT, digest, entry.id());
        if (resolved.entry().id().equals(entry.id())) {
            auditEventRepository.record(
                    callerId, organizationId, "JOURNAL_DRAFT_CREATED", "journal_entry", entry.id().toString(), null);
        }
        return new EntryWithLines(resolved.entry(), resolved.lines());
    }

    @Transactional
    public EntryWithLines updateDraft(
            UUID callerId,
            UUID organizationId,
            UUID entryId,
            LocalDate entryDate,
            String description,
            String reference,
            List<LineInput> lineInputs) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        JournalEntry entry = requireDraft(organizationId, entryId);
        List<JournalEntryLine> lines = buildLines(organizationId, entryId, lineInputs);
        validateDraftRules(lines);
        int updated =
                journalEntryRepository.updateDraftHeader(
                        organizationId, entryId, entryDate, description.trim(), blankToNull(reference));
        if (updated != 1) {
            throw LedgerValidationException.badRequest("Journal entry is not editable");
        }
        journalEntryRepository.deleteLines(entryId);
        journalEntryRepository.insertLines(organizationId, entryId, lines);
        auditEventRepository.record(
                callerId, organizationId, "JOURNAL_DRAFT_UPDATED", "journal_entry", entryId.toString(), null);
        JournalEntry refreshed = requireEntry(organizationId, entryId);
        return new EntryWithLines(refreshed, lines);
    }

    @Transactional
    public EntryWithLines postDraft(UUID callerId, UUID organizationId, UUID entryId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        JournalEntry entry = requireEntry(organizationId, entryId);
        if (entry.status() == JournalEntryStatus.POSTED) {
            return new EntryWithLines(entry, journalEntryRepository.findLinesByEntryId(entryId));
        }
        if (entry.status() != JournalEntryStatus.DRAFT) {
            throw LedgerValidationException.badRequest("Journal entry cannot be posted");
        }
        List<JournalEntryLine> lines = journalEntryRepository.findLinesByEntryId(entryId);
        assertBalanced(lines);
        for (JournalEntryLine line : lines) {
            chartOfAccountsService.requireActiveAccount(organizationId, line.accountId());
        }
        Instant postedAt = Instant.now();
        JournalEntry posted =
                journalEntryRepository
                        .markPosted(organizationId, entryId, callerId, postedAt)
                        .orElseGet(
                                () ->
                                        journalEntryRepository
                                                .findByOrganizationAndId(organizationId, entryId)
                                                .filter(e -> e.status() == JournalEntryStatus.POSTED)
                                                .orElseThrow(
                                                        () ->
                                                                LedgerValidationException.badRequest(
                                                                        "Journal entry could not be posted")));
        auditEventRepository.record(
                callerId, organizationId, "JOURNAL_POSTED", "journal_entry", entryId.toString(), null);
        return new EntryWithLines(posted, lines);
    }

    @Transactional
    public EntryWithLines reversePosted(
            UUID callerId,
            UUID organizationId,
            UUID entryId,
            String description,
            String reference,
            String reversalReason,
            String idempotencyKey) {
        JournalEntry precheck =
                journalEntryRepository
                        .findByOrganizationAndId(organizationId, entryId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (precheck.ledgerId() != null) {
            authorizationService.requireLedgerManage(callerId, organizationId, precheck.ledgerId());
        } else {
            authorizationService.requireOrganizationAdmin(callerId, organizationId);
        }
        if (reversalReason == null || reversalReason.isBlank()) {
            throw LedgerValidationException.badRequest("Reversal reason is required");
        }
        byte[] digest = JournalRequestCanonicalizer.reverseDigest(entryId, description, reference, reversalReason);
        var retry = idempotencyGuard.findRetryMatch(organizationId, idempotencyKey, JournalWriteOperation.REVERSE, digest);
        if (retry.isPresent()) {
            return new EntryWithLines(retry.get().entry(), retry.get().lines());
        }
        JournalEntry original = requireEntry(organizationId, entryId);
        if (original.status() != JournalEntryStatus.POSTED) {
            throw LedgerValidationException.badRequest("Only posted entries can be reversed");
        }
        if (original.reversedByEntryId() != null) {
            throw LedgerValidationException.badRequest("Journal entry is already reversed");
        }
        if (original.ledgerId() != null && original.transferId() != null) {
            throw LedgerValidationException.badRequest(
                    "Transfer-linked entries cannot be reversed individually; reverse the transfer instead");
        }
        List<JournalEntryLine> originalLines = journalEntryRepository.findLinesByEntryId(entryId);
        List<LineInput> swapped = new ArrayList<>();
        for (JournalEntryLine line : originalLines) {
            swapped.add(new LineInput(line.accountId(), line.creditAmount(), line.debitAmount()));
        }
        List<JournalEntryLine> reversalLines = buildLines(organizationId, null, swapped);
        assertBalanced(reversalLines);
        Instant postedAt = Instant.now();
        // Reversals are dated today in the organization time zone (Phase 4 decision).
        LocalDate reversalDate = organizationCalendar.today(organizationId);
        JournalEntry reversal;
        if (original.ledgerId() != null) {
            reversal =
                    journalEntryRepository.insertLedgerReversalPosted(
                            organizationId,
                            original.ledgerId(),
                            original.amountPaise(),
                            original.entryEvent(),
                            reversalDate,
                            description.trim(),
                            blankToNull(reference),
                            reversalReason.trim(),
                            callerId,
                            callerId,
                            entryId,
                            postedAt);
        } else {
            reversal =
                    journalEntryRepository.insertPosted(
                            organizationId,
                            reversalDate,
                            description.trim(),
                            blankToNull(reference),
                            reversalReason.trim(),
                            callerId,
                            callerId,
                            entryId,
                            postedAt);
        }
        journalEntryRepository.insertLines(organizationId, reversal.id(), reversalLines);
        boolean linked = journalEntryRepository.linkReversalOnOriginal(organizationId, entryId, reversal.id());
        if (!linked) {
            throw LedgerValidationException.badRequest("Journal entry is already reversed");
        }
        var resolved =
                idempotencyGuard.registerOrResolve(
                        organizationId, idempotencyKey, JournalWriteOperation.REVERSE, digest, reversal.id());
        if (resolved.entry().id().equals(reversal.id())) {
            auditEventRepository.record(
                    callerId,
                    organizationId,
                    "JOURNAL_REVERSED",
                    "journal_entry",
                    reversal.id().toString(),
                    entryId.toString());
        }
        return new EntryWithLines(resolved.entry(), resolved.lines());
    }

    public AccountLedgerPage accountLedger(
            UUID callerId,
            UUID organizationId,
            UUID accountId,
            LocalDate fromDate,
            LocalDate toDate,
            int page,
            int size) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        GlAccount account = chartOfAccountsService.getAccount(callerId, organizationId, accountId);
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(page, 0) * limit;
        List<JournalEntryRepository.AccountLedgerRow> rows =
                journalEntryRepository.accountLedger(organizationId, accountId, fromDate, toDate, limit, offset);
        BigDecimal running = MonetaryAmount.zero();
        List<AccountLedgerLine> output = new ArrayList<>();
        for (var row : rows) {
            running = applyRunningBalance(account.normalBalance(), running, row.debitAmount(), row.creditAmount());
            output.add(
                    new AccountLedgerLine(
                            row.journalEntryId(),
                            row.entryDate(),
                            row.description(),
                            row.reference(),
                            row.lineNumber(),
                            row.debitAmount(),
                            row.creditAmount(),
                            running));
        }
        return new AccountLedgerPage(output, page, limit, MonetaryAmount.zero(), running);
    }

    private List<JournalEntryLine> buildLines(
            UUID organizationId, UUID entryId, List<LineInput> inputs) {
        if (inputs == null || inputs.size() < 2) {
            throw LedgerValidationException.badRequest("At least two journal lines are required");
        }
        List<JournalEntryLine> lines = new ArrayList<>();
        int lineNo = 1;
        for (LineInput input : inputs) {
            BigDecimal debit = input.debit() == null ? MonetaryAmount.zero() : input.debit();
            BigDecimal credit = input.credit() == null ? MonetaryAmount.zero() : input.credit();
            boolean debitPositive = debit.signum() > 0;
            boolean creditPositive = credit.signum() > 0;
            if (debitPositive == creditPositive) {
                throw LedgerValidationException.badRequest("Each line must have either a debit or a credit");
            }
            if (debitPositive) {
                debit = MonetaryAmount.validatePositiveLineAmount(debit);
                credit = MonetaryAmount.zero();
            } else {
                credit = MonetaryAmount.validatePositiveLineAmount(credit);
                debit = MonetaryAmount.zero();
            }
            chartOfAccountsService.requireActiveAccount(organizationId, input.accountId());
            lines.add(
                    new JournalEntryLine(
                            UUID.randomUUID(),
                            organizationId,
                            entryId,
                            lineNo++,
                            input.accountId(),
                            debit,
                            credit,
                            MoneyPaise.fromDebitOrZero(debit),
                            MoneyPaise.fromCreditOrZero(credit),
                            Instant.now()));
        }
        return lines;
    }

    private static void validateDraftRules(List<JournalEntryLine> lines) {
        if (lines.size() < 2) {
            throw LedgerValidationException.badRequest("At least two journal lines are required");
        }
    }

    private static void assertBalanced(List<JournalEntryLine> lines) {
        BigDecimal debits = MonetaryAmount.zero();
        BigDecimal credits = MonetaryAmount.zero();
        for (JournalEntryLine line : lines) {
            debits = debits.add(line.debitAmount());
            credits = credits.add(line.creditAmount());
        }
        if (debits.compareTo(credits) != 0) {
            throw LedgerValidationException.badRequest("Journal entry is not balanced");
        }
    }

    private static BigDecimal applyRunningBalance(
            NormalBalance normalBalance, BigDecimal prior, BigDecimal debit, BigDecimal credit) {
        if (normalBalance == NormalBalance.DEBIT) {
            return prior.add(debit).subtract(credit);
        }
        return prior.add(credit).subtract(debit);
    }

    private JournalEntry requireEntry(UUID organizationId, UUID entryId) {
        return journalEntryRepository
                .findByOrganizationAndId(organizationId, entryId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
    }

    private JournalEntry requireDraft(UUID organizationId, UUID entryId) {
        JournalEntry entry = requireEntry(organizationId, entryId);
        if (entry.status() != JournalEntryStatus.DRAFT) {
            throw LedgerValidationException.badRequest("Journal entry is not a draft");
        }
        return entry;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}