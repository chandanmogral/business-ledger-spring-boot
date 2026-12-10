package com.loctell.businessledger.server.reports.api;

import com.loctell.businessledger.server.reports.ReportService;
import com.loctell.businessledger.server.reports.ReportService.ActivitySummary;
import com.loctell.businessledger.server.reports.ReportService.EntrySearchPage;
import com.loctell.businessledger.server.reports.ReportService.EntrySearchRow;
import com.loctell.businessledger.server.reports.ReportService.LedgerBalanceRow;
import com.loctell.businessledger.server.reports.ReportService.OverviewReport;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/reports")
public class ReportController {

    private final ReportService reportService;
    private final CurrentUserProvider currentUserProvider;

    public ReportController(ReportService reportService, CurrentUserProvider currentUserProvider) {
        this.reportService = reportService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(path = "/overview", produces = MediaType.APPLICATION_JSON_VALUE)
    public OverviewResponse overview(
            @PathVariable UUID organizationId, @RequestParam(required = false) List<UUID> businessId) {
        OverviewReport report =
                reportService.overview(currentUserProvider.requireUserId(), organizationId, businessId);
        return OverviewResponse.from(report);
    }

    @GetMapping(path = "/ledgers/{ledgerId}/activity", produces = MediaType.APPLICATION_JSON_VALUE)
    public ActivityResponse ledgerActivity(
            @PathVariable UUID organizationId,
            @PathVariable UUID ledgerId,
            @RequestParam LocalDate fromDate,
            @RequestParam LocalDate toDate,
            @RequestParam(required = false) String entryEvent) {
        ActivitySummary summary =
                reportService.ledgerActivity(
                        currentUserProvider.requireUserId(), organizationId, ledgerId, fromDate, toDate, entryEvent);
        return ActivityResponse.from(fromDate, toDate, summary);
    }

    @GetMapping(path = "/activity", produces = MediaType.APPLICATION_JSON_VALUE)
    public ActivityResponse organizationActivity(
            @PathVariable UUID organizationId,
            @RequestParam LocalDate fromDate,
            @RequestParam LocalDate toDate,
            @RequestParam(required = false) List<UUID> businessId) {
        ActivitySummary summary =
                reportService.organizationActivity(
                        currentUserProvider.requireUserId(), organizationId, fromDate, toDate, businessId);
        return ActivityResponse.from(fromDate, toDate, summary);
    }

    /** Phase 3D: totals by direction, six monthly buckets and per-business event totals (paise). */
    @GetMapping(path = "/summary", produces = MediaType.APPLICATION_JSON_VALUE)
    public com.loctell.businessledger.server.reports.ReportService.SummaryReport summary(
            @PathVariable UUID organizationId,
            @RequestParam LocalDate fromDate,
            @RequestParam LocalDate toDate,
            @RequestParam(required = false) LocalDate asOfDate,
            @RequestParam(required = false) List<UUID> businessId) {
        return reportService.summary(
                currentUserProvider.requireUserId(), organizationId, fromDate, toDate, asOfDate, businessId);
    }

    @GetMapping(path = "/date-semantics", produces = MediaType.APPLICATION_JSON_VALUE)
    public DateSemanticsResponse dateSemantics(@PathVariable UUID organizationId) {
        var semantics = reportService.dateSemantics(currentUserProvider.requireUserId(), organizationId);
        return new DateSemanticsResponse(semantics.organizationTimezone(), semantics.entryDateFieldMeaning());
    }

    @GetMapping(path = "/entries", produces = MediaType.APPLICATION_JSON_VALUE)
    public EntrySearchResponse searchEntries(
            @PathVariable UUID organizationId,
            @RequestParam(required = false) LocalDate fromDate,
            @RequestParam(required = false) LocalDate toDate,
            @RequestParam(required = false) UUID ledgerId,
            @RequestParam(required = false) List<UUID> businessId,
            @RequestParam(required = false) String entryEvent,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        var result =
                reportService.searchEntries(
                        currentUserProvider.requireUserId(),
                        organizationId,
                        fromDate,
                        toDate,
                        ledgerId,
                        businessId,
                        entryEvent,
                        q,
                        page,
                        size);
        return EntrySearchResponse.from(result);
    }

    public record OverviewResponse(List<LedgerBalanceResponse> ledgers, long totalBalancePaise) {
        static OverviewResponse from(OverviewReport report) {
            return new OverviewResponse(
                    report.ledgers().stream().map(LedgerBalanceResponse::from).toList(), report.totalBalancePaise());
        }
    }

    public record LedgerBalanceResponse(UUID ledgerId, String displayName, UUID businessId, long balancePaise) {
        static LedgerBalanceResponse from(LedgerBalanceRow row) {
            return new LedgerBalanceResponse(row.ledgerId(), row.displayName(), row.businessId(), row.balancePaise());
        }
    }

    public record ActivityResponse(
            LocalDate fromDate, LocalDate toDate, long netPrimaryPaiseMovement, int entryCount) {
        static ActivityResponse from(LocalDate from, LocalDate to, ActivitySummary summary) {
            return new ActivityResponse(from, to, summary.netPrimaryPaiseMovement(), summary.entryCount());
        }
    }

    public record DateSemanticsResponse(String organizationTimezone, String entryDateFieldMeaning) {}

    public record EntrySearchResponse(
            List<EntrySearchItem> entries, int page, int size, int totalCount) {
        static EntrySearchResponse from(EntrySearchPage page) {
            return new EntrySearchResponse(
                    page.entries().stream().map(EntrySearchItem::from).toList(),
                    page.page(),
                    page.size(),
                    page.totalCount());
        }
    }

    public record EntrySearchItem(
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
        static EntrySearchItem from(EntrySearchRow row) {
            return new EntrySearchItem(
                    row.entryId(),
                    row.ledgerId(),
                    row.entryDate(),
                    row.entryEvent(),
                    row.reference(),
                    row.description(),
                    row.amountPaise(),
                    row.transferId(),
                    row.reversesEntryId(),
                    row.reversedByEntryId());
        }
    }
}