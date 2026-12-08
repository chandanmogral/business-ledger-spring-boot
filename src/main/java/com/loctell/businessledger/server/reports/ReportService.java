package com.loctell.businessledger.server.reports;

import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.persistence.JournalEntryRepository;
import com.loctell.businessledger.server.ledgers.LedgerJournalService;
import com.loctell.businessledger.server.ledgers.LedgerJournalService.LedgerDetail;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccountRoleRepository;
import com.loctell.businessledger.server.ledger.domain.JournalEntry;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository.LedgerRow;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class ReportService {

    private final AuthorizationService authorizationService;
    private final OrganizationMembershipRepository membershipRepository;
    private final LedgerJournalService ledgerJournalService;
    private final JournalEntryRepository journalEntryRepository;
    private final LedgerAccountRoleRepository ledgerAccountRoleRepository;
    private final OrganizationRepository organizationRepository;
    private final LedgerRepository ledgerRepository;

    public ReportService(
            AuthorizationService authorizationService,
            OrganizationMembershipRepository membershipRepository,
            LedgerJournalService ledgerJournalService,
            JournalEntryRepository journalEntryRepository,
            LedgerAccountRoleRepository ledgerAccountRoleRepository,
            OrganizationRepository organizationRepository,
            LedgerRepository ledgerRepository) {
        this.authorizationService = authorizationService;
        this.membershipRepository = membershipRepository;
        this.ledgerJournalService = ledgerJournalService;
        this.journalEntryRepository = journalEntryRepository;
        this.ledgerAccountRoleRepository = ledgerAccountRoleRepository;
        this.organizationRepository = organizationRepository;
        this.ledgerRepository = ledgerRepository;
    }

    public record LedgerBalanceRow(UUID ledgerId, String displayName, UUID businessId, long balancePaise) {}

    public record OverviewReport(List<LedgerBalanceRow> ledgers, long totalBalancePaise) {}

    public record ActivitySummary(long netPrimaryPaiseMovement, int entryCount) {}

    public record EntrySearchRow(
            UUID entryId,
            UUID ledgerId,
            LocalDate entryDate,
            String entryEvent,
            String reference,
            String description,
            Long amountPaise,
            UUID transferId,
            UUID reversesEntryId,
            UUID reversedByEntryId) {

        static EntrySearchRow from(JournalEntry entry) {
            return new EntrySearchRow(
                    entry.id(),
                    entry.ledgerId(),
                    entry.entryDate(),
                    entry.entryEvent(),
                    entry.reference(),
                    entry.description(),
                    entry.amountPaise(),
                    entry.transferId(),
                    entry.reversesEntryId(),
                    entry.reversedByEntryId());
        }
    }

    public record EntrySearchPage(List<EntrySearchRow> entries, int page, int size, int totalCount) {}

    public record ReportDateSemantics(String organizationTimezone, String entryDateFieldMeaning) {}

    public ReportDateSemantics dateSemantics(UUID callerId, UUID organizationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        String tz = organizationRepository.findTimezoneOrDefault(organizationId);
        OrganizationTimezoneSupport.parseZoneId(tz);
        return new ReportDateSemantics(
                tz,
                "Report filters use journal entry_date (calendar date). posted_at is not converted; org timezone is for client boundary context.");
    }

    public OverviewReport overview(UUID callerId, UUID organizationId, List<UUID> businessIds) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        List<LedgerDetail> ledgers =
                filterLedgersByBusinessScope(
                        ledgerJournalService.listLedgers(callerId, organizationId), callerId, organizationId, businessIds);
        List<LedgerBalanceRow> rows = new ArrayList<>();
        List<Long> balances = new ArrayList<>();
        for (LedgerDetail detail : ledgers) {
            LedgerRow l = detail.ledger();
            long balance = detail.balancePaise();
            rows.add(new LedgerBalanceRow(l.id(), l.displayName(), l.businessId(), balance));
            balances.add(balance);
        }
        long total = ReportPaiseMath.sumExact(balances, "Overview total balance");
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
            UUID callerId, UUID organizationId, LocalDate fromDate, LocalDate toDate, List<UUID> businessIds) {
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
        List<LedgerDetail> ledgers =
                filterLedgersByBusinessScope(
                        ledgerJournalService.listLedgers(callerId, organizationId), callerId, organizationId, businessIds);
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
            long ledgerMovement =
                    journalEntryRepository.netPaiseOnPrimaryAccountInRange(
                            organizationId, primary, ledgerId, sign, fromDate, toDate, null);
            movement = ReportPaiseMath.addExact(movement, ledgerMovement, "Organization activity net movement");
            count +=
                    journalEntryRepository.countPostedByLedgerInRange(
                            organizationId, ledgerId, fromDate, toDate, null);
        }
        return new ActivitySummary(movement, count);
    }

    public EntrySearchPage searchEntries(
            UUID callerId,
            UUID organizationId,
            LocalDate fromDate,
            LocalDate toDate,
            UUID ledgerId,
            List<UUID> businessIds,
            String entryEvent,
            String textQuery,
            int page,
            int size) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        if (fromDate != null && toDate != null) {
            validateDateRange(fromDate, toDate);
        } else if (fromDate != null || toDate != null) {
            throw LedgerValidationException.badRequest("fromDate and toDate must both be provided or both omitted");
        }
        if (ledgerId != null) {
            authorizationService.requireLedgerRead(callerId, organizationId, ledgerId);
        }
        String eventFilter = normalizeEventFilter(entryEvent);
        String textPattern = ReportTextSearch.toIlikePattern(textQuery);
        if (textPattern == null && fromDate == null && ledgerId == null && eventFilter == null) {
            throw LedgerValidationException.badRequest(
                    "Provide at least one filter: date range, ledgerId, entryEvent, or text query");
        }
        boolean orgAdmin =
                membershipRepository
                        .findActiveMembership(organizationId, callerId)
                        .map(m -> m.orgRole() == OrgRole.ORG_ADMIN)
                        .orElse(false);
        List<UUID> visibleLedgerIds =
                restrictVisibleLedgersToBusinessScope(
                        ledgerRepository.listVisibleToUser(organizationId, callerId, orgAdmin),
                        callerId,
                        organizationId,
                        businessIds)
                        .stream()
                        .map(LedgerRow::id)
                        .toList();
        if (ledgerId != null && !visibleLedgerIds.contains(ledgerId)) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        var pagination = ReportPagination.validate(page, size);
        int total =
                journalEntryRepository.countSearchPostedInLedgers(
                        organizationId,
                        visibleLedgerIds,
                        fromDate,
                        toDate,
                        ledgerId,
                        eventFilter,
                        textPattern);
        List<EntrySearchRow> rows =
                journalEntryRepository
                        .searchPostedInLedgers(
                                organizationId,
                                visibleLedgerIds,
                                fromDate,
                                toDate,
                                ledgerId,
                                eventFilter,
                                textPattern,
                                pagination.size(),
                                pagination.offset())
                        .stream()
                        .map(EntrySearchRow::from)
                        .toList();
        return new EntrySearchPage(rows, pagination.page(), pagination.size(), total);
    }

    /**
     * Keyset-ordered pages for export streaming ({@code entry_date DESC, id DESC}); stable under concurrent writes.
     */
    /** Ledger IDs whose posted rows may appear in an entry-search export artifact (snapshot at generation). */
    public List<UUID> resolveEntrySearchExportLedgerScope(
            UUID callerId, UUID organizationId, UUID ledgerFilter, List<UUID> businessIds) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        assertExportBusinessScope(callerId, organizationId, businessIds, ledgerFilter);
        if (ledgerFilter != null) {
            authorizationService.requireLedgerRead(callerId, organizationId, ledgerFilter);
            return List.of(ledgerFilter);
        }
        return visibleLedgerIdsForExport(callerId, organizationId, businessIds);
    }

    /**
     * Business ids on an export are an explicit scope. Each id must be readable, and a ledger filter must belong to
     * one of them. Denial uses the generic forbidden error and does not describe the other business.
     */
    public void assertExportBusinessScope(
            UUID callerId, UUID organizationId, List<UUID> businessIds, UUID ledgerId) {
        if (businessIds == null || businessIds.isEmpty()) {
            return;
        }
        if (businessIds.size() > 100) {
            throw LedgerValidationException.badRequest("Too many businesses in export scope");
        }
        requireBusinessScopeRead(callerId, organizationId, businessIds);
        if (ledgerId == null) {
            return;
        }
        var ledger = ledgerJournalService.getLedger(callerId, organizationId, ledgerId).ledger();
        if (ledger.businessId() == null || !new HashSet<>(businessIds).contains(ledger.businessId())) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
    }

    public List<UUID> visibleLedgerIdsForExport(UUID callerId, UUID organizationId, List<UUID> businessIds) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        boolean orgAdmin =
                membershipRepository
                        .findActiveMembership(organizationId, callerId)
                        .map(m -> m.orgRole() == OrgRole.ORG_ADMIN)
                        .orElse(false);
        return restrictVisibleLedgersToBusinessScope(
                        ledgerRepository.listVisibleToUser(organizationId, callerId, orgAdmin),
                        callerId,
                        organizationId,
                        businessIds)
                .stream()
                .map(LedgerRow::id)
                .sorted()
                .toList();
    }

    public List<EntrySearchRow> searchEntriesKeysetForExport(
            UUID callerId,
            UUID organizationId,
            LocalDate fromDate,
            LocalDate toDate,
            UUID ledgerId,
            String entryEvent,
            String textQuery,
            LocalDate cursorEntryDate,
            UUID cursorEntryId,
            int limit) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        boolean orgAdmin =
                membershipRepository
                        .findActiveMembership(organizationId, callerId)
                        .map(m -> m.orgRole() == OrgRole.ORG_ADMIN)
                        .orElse(false);
        List<UUID> scope =
                ledgerId != null
                        ? List.of(ledgerId)
                        : ledgerRepository.listVisibleToUser(organizationId, callerId, orgAdmin).stream()
                                .map(LedgerRow::id)
                                .sorted()
                                .toList();
        return searchEntriesKeysetForExportWithLedgerScope(
                callerId,
                organizationId,
                fromDate,
                toDate,
                ledgerId,
                entryEvent,
                textQuery,
                cursorEntryDate,
                cursorEntryId,
                limit,
                scope);
    }

    /**
     * Keyset page for export using a fixed ledger scope snapshot (does not recompute visibility per page).
     */
    public List<EntrySearchRow> searchEntriesKeysetForExportWithLedgerScope(
            UUID callerId,
            UUID organizationId,
            LocalDate fromDate,
            LocalDate toDate,
            UUID ledgerFilter,
            String entryEvent,
            String textQuery,
            LocalDate cursorEntryDate,
            UUID cursorEntryId,
            int limit,
            List<UUID> ledgerScope) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        if (fromDate != null && toDate != null) {
            validateDateRange(fromDate, toDate);
        } else if (fromDate != null || toDate != null) {
            throw LedgerValidationException.badRequest("fromDate and toDate must both be provided or both omitted");
        }
        if (ledgerFilter != null && !ledgerScope.contains(ledgerFilter)) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        assertEntrySearchExportScopeStillReadable(callerId, organizationId, ledgerScope);
        String eventFilter = normalizeEventFilter(entryEvent);
        String textPattern = ReportTextSearch.toIlikePattern(textQuery);
        int pageSize = Math.min(Math.max(limit, 1), ReportPagination.MAX_PAGE_SIZE);
        List<EntrySearchRow> rows =
                journalEntryRepository
                        .searchPostedInLedgersKeyset(
                                organizationId,
                                ledgerScope,
                                fromDate,
                                toDate,
                                ledgerFilter,
                                eventFilter,
                                textPattern,
                                cursorEntryDate,
                                cursorEntryId,
                                pageSize)
                        .stream()
                        .map(EntrySearchRow::from)
                        .toList();
        for (EntrySearchRow row : rows) {
            if (row.ledgerId() != null && !ledgerScope.contains(row.ledgerId())) {
                throw new IllegalStateException("entry search export row outside fixed ledger scope");
            }
        }
        return rows;
    }

    /**
     * Fail-closed: members lose export processing mid-flight if any scoped ledger grant is revoked.
     */
    public void assertEntrySearchExportScopeStillReadable(
            UUID callerId, UUID organizationId, List<UUID> ledgerScope) {
        boolean orgAdmin =
                membershipRepository
                        .findActiveMembership(organizationId, callerId)
                        .map(m -> m.orgRole() == OrgRole.ORG_ADMIN)
                        .orElse(false);
        if (orgAdmin) {
            return;
        }
        for (UUID ledgerId : ledgerScope) {
            authorizationService.requireLedgerRead(callerId, organizationId, ledgerId);
        }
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

    private List<LedgerDetail> filterLedgersByBusinessScope(
            List<LedgerDetail> ledgers, UUID callerId, UUID organizationId, List<UUID> businessIds) {
        if (businessIds == null || businessIds.isEmpty()) {
            return ledgers;
        }
        requireBusinessScopeRead(callerId, organizationId, businessIds);
        Set<UUID> allowed = new HashSet<>(businessIds);
        return ledgers.stream()
                .filter(d -> d.ledger().businessId() != null && allowed.contains(d.ledger().businessId()))
                .toList();
    }

    private List<LedgerRow> restrictVisibleLedgersToBusinessScope(
            List<LedgerRow> visible, UUID callerId, UUID organizationId, List<UUID> businessIds) {
        if (businessIds == null || businessIds.isEmpty()) {
            return visible;
        }
        requireBusinessScopeRead(callerId, organizationId, businessIds);
        Set<UUID> allowed = new HashSet<>(businessIds);
        return visible.stream()
                .filter(l -> l.businessId() != null && allowed.contains(l.businessId()))
                .toList();
    }

    private void requireBusinessScopeRead(UUID callerId, UUID organizationId, List<UUID> businessIds) {
        for (UUID businessId : businessIds) {
            authorizationService.requireBusinessRead(callerId, organizationId, businessId);
        }
    }
}