package com.loctell.businessledger.server.reports.api;

import com.loctell.businessledger.server.reports.ReportService;
import com.loctell.businessledger.server.reports.ReportService.ActivitySummary;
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
    public OverviewResponse overview(@PathVariable UUID organizationId) {
        OverviewReport report =
                reportService.overview(currentUserProvider.requireUserId(), organizationId);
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
            @RequestParam LocalDate toDate) {
        ActivitySummary summary =
                reportService.organizationActivity(
                        currentUserProvider.requireUserId(), organizationId, fromDate, toDate);
        return ActivityResponse.from(fromDate, toDate, summary);
    }

    public record OverviewResponse(List<LedgerBalanceResponse> ledgers, long totalBalancePaise) {
        static OverviewResponse from(OverviewReport report) {
            return new OverviewResponse(
                    report.ledgers().stream().map(LedgerBalanceResponse::from).toList(), report.totalBalancePaise());
        }
    }

    public record LedgerBalanceResponse(UUID ledgerId, String displayName, long balancePaise) {
        static LedgerBalanceResponse from(LedgerBalanceRow row) {
            return new LedgerBalanceResponse(row.ledgerId(), row.displayName(), row.balancePaise());
        }
    }

    public record ActivityResponse(
            LocalDate fromDate, LocalDate toDate, long netPrimaryPaiseMovement, int entryCount) {
        static ActivityResponse from(LocalDate from, LocalDate to, ActivitySummary summary) {
            return new ActivityResponse(from, to, summary.netPrimaryPaiseMovement(), summary.entryCount());
        }
    }
}