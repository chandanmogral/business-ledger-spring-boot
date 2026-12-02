package com.loctell.businessledger.server.reports;

import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.persistence.JournalEntryRepository;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.LedgerDetail;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccountRoleRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository.LedgerRow;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class ReportService {

    private final AuthorizationService authorizationService;
    private final OrganizationMembershipRepository membershipRepository;
    private final LedgerJournalService ledgerJournalService;
    private final JournalEntryRepository journalEntryRepository;
    private final LedgerAccountRoleRepository ledgerAccountRoleRepository;

    public ReportService(
            AuthorizationService authorizationService,
            OrganizationMembershipRepository membershipRepository,
            LedgerJournalService ledgerJournalService,
            JournalEntryRepository journalEntryRepository,
            LedgerAccountRoleRepository ledgerAccountRoleRepository) {
        this.authorizationService = authorizationService;
        this.membershipRepository = membershipRepository;
        this.ledgerJournalService = ledgerJournalService;
        this.journalEntryRepository = journalEntryRepository;
        this.ledgerAccountRoleRepository = ledgerAccountRoleRepository;
    }

    public record LedgerBalanceRow(UUID ledgerId, String displayName, long balancePaise) {}

    public record OverviewReport(List<LedgerBalanceRow> ledgers, long totalBalancePaise) {}

    public record ActivitySummary(long netPrimaryPaiseMovement, int entryCount) {}

    public OverviewReport overview(UUID callerId, UUID organizationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        List<LedgerDetail> ledgers = ledgerJournalService.listLedgers(callerId, organizationId);
        List<LedgerBalanceRow> rows = new ArrayList<>();
        long total = 0L;
        for (LedgerDetail detail : ledgers) {
            LedgerRow l = detail.ledger();
            rows.add(new LedgerBalanceRow(l.id(), l.displayName(), detail.balancePaise()));
            total += detail.balancePaise();
        }
        return new OverviewReport(rows, total);
    }

    public ActivitySummary ledgerActivity(
            UUID callerId,
            UUID organizationId,
            UUID ledgerId,
            LocalDate fromDate,
            LocalDate toDate,
            String entryEvent) {
        authorizationService.requireLedgerRead(callerId, organizationId, ledgerId);
        validateDateRange(fromDate, toDate);
        String eventFilter = normalizeEventFilter(entryEvent);
        UUID primary =
                ledgerAccountRoleRepository
                        .findAccountId(organizationId, ledgerId, LedgerAccountRole.PRIMARY)
                        .orElseThrow(() -> LedgerValidationException.badRequest("Ledger PRIMARY role is not configured"));
        var ledger =
                ledgerJournalService
                        .getLedger(callerId, organizationId, ledgerId)
                        .ledger();
        var sign =
                ledger.direction() == com.loctell.businessledger.server.ledgers.domain.LedgerDirection.RECEIVABLE
                        ? JournalEntryRepository.LedgerDirectionSign.RECEIVABLE
                        : JournalEntryRepository.LedgerDirectionSign.PAYABLE;
        long movement =
                journalEntryRepository.netPaiseOnPrimaryAccountInRange(
                        organizationId, primary, ledgerId, sign, fromDate, toDate, eventFilter);
        int count =
                journalEntryRepository.countPostedByLedgerInRange(
                        organizationId, ledgerId, fromDate, toDate, eventFilter);
        return new ActivitySummary(movement, count);
    }

    public ActivitySummary organizationActivity(
            UUID callerId, UUID organizationId, LocalDate fromDate, LocalDate toDate) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        boolean orgAdmin =
                membershipRepository
                        .findActiveMembership(organizationId, callerId)
                        .map(m -> m.orgRole() == OrgRole.ORG_ADMIN)
                        .orElse(false);
        if (!orgAdmin) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        validateDateRange(fromDate, toDate);
        List<LedgerDetail> ledgers = ledgerJournalService.listLedgers(callerId, organizationId);
        long movement = 0L;
        int count = 0;
        for (LedgerDetail detail : ledgers) {
            UUID ledgerId = detail.ledger().id();
            UUID primary =
                    ledgerAccountRoleRepository
                            .findAccountId(organizationId, ledgerId, LedgerAccountRole.PRIMARY)
                            .orElse(null);
            if (primary == null || detail.ledger().direction() == null) {
                continue;
            }
            var sign =
                    detail.ledger().direction()
                                    == com.loctell.businessledger.server.ledgers.domain.LedgerDirection.RECEIVABLE
                            ? JournalEntryRepository.LedgerDirectionSign.RECEIVABLE
                            : JournalEntryRepository.LedgerDirectionSign.PAYABLE;
            movement +=
                    journalEntryRepository.netPaiseOnPrimaryAccountInRange(
                            organizationId, primary, ledgerId, sign, fromDate, toDate, null);
            count +=
                    journalEntryRepository.countPostedByLedgerInRange(
                            organizationId, ledgerId, fromDate, toDate, null);
        }
        return new ActivitySummary(movement, count);
    }

    private static void validateDateRange(LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw LedgerValidationException.badRequest("fromDate and toDate are required");
        }
        if (from.isAfter(to)) {
            throw LedgerValidationException.badRequest("fromDate must be on or before toDate");
        }
    }

    private static String normalizeEventFilter(String entryEvent) {
        if (entryEvent == null || entryEvent.isBlank()) {
            return null;
        }
        try {
            return EntryEventType.valueOf(entryEvent.trim()).name();
        } catch (IllegalArgumentException e) {
            throw LedgerValidationException.badRequest("Unknown entryEvent filter");
        }
    }
}