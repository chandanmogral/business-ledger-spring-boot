package com.loctell.businessledger.server.ledgers;

import com.loctell.businessledger.server.ledger.ChartOfAccountsService;
import com.loctell.businessledger.server.ledger.JournalEntryService.EntryWithLines;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.domain.JournalEntry;
import com.loctell.businessledger.server.ledger.domain.JournalEntryLine;
import com.loctell.businessledger.server.ledger.persistence.JournalEntryRepository;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccountRoleRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository.LedgerRow;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Writes one ledger event (not a transfer) to the journal. Shared by direct posting and by the approval flow, which
 * posts an approved submission. Callers authorize and run inside their own transaction.
 */
@Component
public class LedgerEventPoster {

    private final LedgerAccountRoleRepository ledgerAccountRoleRepository;
    private final ChartOfAccountsService chartOfAccountsService;
    private final JournalEntryRepository journalEntryRepository;

    public LedgerEventPoster(
            LedgerAccountRoleRepository ledgerAccountRoleRepository,
            ChartOfAccountsService chartOfAccountsService,
            JournalEntryRepository journalEntryRepository) {
        this.ledgerAccountRoleRepository = ledgerAccountRoleRepository;
        this.chartOfAccountsService = chartOfAccountsService;
        this.journalEntryRepository = journalEntryRepository;
    }

    /** Throws when this event could not be posted to this ledger now; writes nothing. */
    public void validate(UUID organizationId, LedgerRow ledger, EntryEventType eventType, long paise) {
        buildLines(organizationId, ledger, eventType, paise);
    }

    public EntryWithLines post(
            UUID organizationId,
            LedgerRow ledger,
            EntryEventType eventType,
            long paise,
            LocalDate entryDate,
            String description,
            String reference,
            UUID createdBy,
            UUID postedBy) {
        var paiseLines = buildLines(organizationId, ledger, eventType, paise);
        JournalEntry entry =
                journalEntryRepository.insertLedgerPosted(
                        organizationId,
                        ledger.id(),
                        eventType.name(),
                        paise,
                        null,
                        entryDate,
                        description.trim(),
                        blankToNull(reference),
                        createdBy,
                        postedBy,
                        Instant.now());
        List<JournalEntryLine> lines = LedgerEventPostingRules.toJournalLines(organizationId, entry.id(), paiseLines);
        journalEntryRepository.insertLines(organizationId, entry.id(), lines);
        return new EntryWithLines(entry, lines);
    }

    private List<LedgerEventPostingRules.PaiseLine> buildLines(
            UUID organizationId, LedgerRow ledger, EntryEventType eventType, long paise) {
        if (ledger.direction() == null || !eventType.allowedFor(ledger.direction())) {
            throw LedgerValidationException.badRequest("Event type not allowed for ledger direction");
        }
        if (eventType == EntryEventType.TRANSFER_IN || eventType == EntryEventType.TRANSFER_OUT) {
            throw LedgerValidationException.badRequest("Use transfer API for inter-ledger movements");
        }
        Map<LedgerAccountRole, UUID> roles = ledgerAccountRoleRepository.loadRoles(organizationId, ledger.id());
        var paiseLines = LedgerEventPostingRules.buildEventLines(eventType, ledger.direction(), paise, roles);
        for (LedgerEventPostingRules.PaiseLine line : paiseLines) {
            chartOfAccountsService.requireActiveAccount(organizationId, line.accountId());
        }
        return paiseLines;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
