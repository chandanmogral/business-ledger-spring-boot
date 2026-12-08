package com.loctell.businessledger.server.reports.export;

import com.loctell.businessledger.server.reports.ReportPagination;
import com.loctell.businessledger.server.reports.ReportService;
import com.loctell.businessledger.server.reports.ReportService.EntrySearchRow;
import com.loctell.businessledger.server.reports.export.csv.ReportCsvRenderer;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportJobRepository;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportJobRepository.ExportJobRow;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportLedgerScopeRepository;
import com.loctell.businessledger.server.reports.export.storage.ReportExportStorage;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Component
public class ReportExportProcessor {

    private static final String CSV_EXTENSION = "csv";

    private final ReportExportJobRepository jobRepository;
    private final ReportExportLedgerScopeRepository ledgerScopeRepository;
    private final ReportExportProperties properties;
    private final ReportExportStorage storage;
    private final ReportService reportService;
    private final TransactionTemplate txTemplate;

    public ReportExportProcessor(
            ReportExportJobRepository jobRepository,
            ReportExportLedgerScopeRepository ledgerScopeRepository,
            ReportExportProperties properties,
            ReportExportStorage storage,
            ReportService reportService,
            PlatformTransactionManager transactionManager) {
        this.jobRepository = jobRepository;
        this.ledgerScopeRepository = ledgerScopeRepository;
        this.properties = properties;
        this.storage = storage;
        this.reportService = reportService;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    public void processSingleJob() {
        txTemplate.executeWithoutResult(
                status -> jobRepository.recoverStaleProcessing(properties.processingLeaseSeconds()));
        ExportJobRow row = txTemplate.execute(status -> jobRepository.claimNextPending().orElse(null));
        if (row == null) {
            return;
        }
        Instant claimAt = row.processingClaimedAt();
        UUID claimToken = row.processingClaimToken();
        if (claimAt == null || claimToken == null) {
            return;
        }
        try {
            processClaimed(row, claimAt, claimToken);
        } catch (Exception e) {
            try {
                storage.deleteAttemptArtifacts(row.organizationId(), row.id(), claimToken, CSV_EXTENSION);
            } catch (Exception ignored) {
                // Preserve original failure reason.
            }
            jobRepository.markFailedIfClaimValid(row.id(), claimAt, claimToken, e.getMessage());
        }
    }

    private void processClaimed(ExportJobRow row, Instant claimAt, UUID claimToken) throws Exception {
        if (row.format() != ReportExportFormat.CSV) {
            try {
                storage.deleteAttemptArtifacts(row.organizationId(), row.id(), claimToken, CSV_EXTENSION);
            } catch (Exception ignored) {
                // Ignore cleanup errors.
            }
            jobRepository.markFailedIfClaimValid(row.id(), claimAt, claimToken, "unsupported export format");
            return;
        }
        ReportExportParameters params = jobRepository.parseParameters(row.parametersJson());
        boolean persistBusinessScope = params.businessIds() != null && !params.businessIds().isEmpty();
        List<UUID> ledgerScope = new ArrayList<>();
        if (row.reportType() == ReportExportType.ENTRY_SEARCH) {
            ledgerScope.addAll(
                    reportService.resolveEntrySearchExportLedgerScope(
                            row.requestedByUserId(),
                            row.organizationId(),
                            params.ledgerId(),
                            params.businessIds()));
        }
        long rowCount;
        try (OutputStream out =
                storage.openTempWriteStream(row.organizationId(), row.id(), claimToken, CSV_EXTENSION)) {
            rowCount =
                    switch (row.reportType()) {
                        case OVERVIEW -> {
                            var report =
                                    reportService.overview(
                                            row.requestedByUserId(), row.organizationId(), params.businessIds());
                            if (persistBusinessScope) {
                                ledgerScope.addAll(
                                        report.ledgers().stream().map(ReportService.LedgerBalanceRow::ledgerId).toList());
                            }
                            yield ReportCsvRenderer.renderOverview(out, report);
                        }
                        case LEDGER_ACTIVITY -> {
                            if (persistBusinessScope && params.ledgerId() != null) {
                                ledgerScope.add(params.ledgerId());
                            }
                            var summary =
                                    reportService.ledgerActivity(
                                            row.requestedByUserId(),
                                            row.organizationId(),
                                            params.ledgerId(),
                                            params.fromDate(),
                                            params.toDate(),
                                            params.entryEvent());
                            yield ReportCsvRenderer.renderActivity(out, params.fromDate(), params.toDate(), summary);
                        }
                        case ORG_ACTIVITY -> {
                            if (persistBusinessScope) {
                                ledgerScope.addAll(
                                        reportService.visibleLedgerIdsForExport(
                                                row.requestedByUserId(), row.organizationId(), params.businessIds()));
                            }
                            var summary =
                                    reportService.organizationActivity(
                                            row.requestedByUserId(),
                                            row.organizationId(),
                                            params.fromDate(),
                                            params.toDate(),
                                            params.businessIds());
                            yield ReportCsvRenderer.renderActivity(out, params.fromDate(), params.toDate(), summary);
                        }
                        case ENTRY_SEARCH -> {
                            yield streamEntrySearchCsv(out, row, params, ledgerScope);
                        }
                    };
        }
        storage.publishTempArtifact(row.organizationId(), row.id(), claimToken, CSV_EXTENSION);
        String storageKey = ReportExportStorage.finalStorageKey(row.id(), claimToken, CSV_EXTENSION);
        long fileSize = storage.artifactSizeBytes(row.organizationId(), storageKey);
        boolean recorded =
                row.reportType() == ReportExportType.ENTRY_SEARCH || persistBusinessScope
                        ? completeWithLedgerScope(
                                row,
                                claimAt,
                                claimToken,
                                storageKey,
                                rowCount,
                                fileSize,
                                ledgerScope)
                        : jobRepository.markCompletedIfClaimValid(
                                row.id(),
                                claimAt,
                                claimToken,
                                storageKey,
                                "text/csv",
                                rowCount,
                                fileSize,
                                Instant.now());
        if (!recorded) {
            storage.deleteAttemptArtifacts(row.organizationId(), row.id(), claimToken, CSV_EXTENSION);
        }
    }

    private boolean completeWithLedgerScope(
            ExportJobRow row,
            Instant claimAt,
            UUID claimToken,
            String storageKey,
            long rowCount,
            long fileSize,
            List<UUID> ledgerScope) {
        return Boolean.TRUE.equals(
                txTemplate.execute(
                        status -> {
                            boolean updated =
                                    jobRepository.markCompletedIfClaimValid(
                                            row.id(),
                                            claimAt,
                                            claimToken,
                                            storageKey,
                                            "text/csv",
                                            rowCount,
                                            fileSize,
                                            Instant.now());
                            if (!updated) {
                                return false;
                            }
                            ledgerScopeRepository.replaceScope(row.organizationId(), row.id(), ledgerScope);
                            return true;
                        }));
    }

    private long streamEntrySearchCsv(
            OutputStream out, ExportJobRow row, ReportExportParameters params, List<UUID> ledgerScope)
            throws Exception {
        OutputStreamWriter writer = ReportCsvRenderer.beginEntrySearchCsv(out);
        long rowsWritten = 0;
        LocalDate cursorDate = null;
        UUID cursorId = null;
        long maxRows = properties.maxExportRows();
        while (rowsWritten < maxRows) {
            int pageSize = (int) Math.min(ReportPagination.DEFAULT_PAGE_SIZE, maxRows - rowsWritten);
            List<EntrySearchRow> page =
                    reportService.searchEntriesKeysetForExportWithLedgerScope(
                            row.requestedByUserId(),
                            row.organizationId(),
                            params.fromDate(),
                            params.toDate(),
                            params.ledgerId(),
                            params.entryEvent(),
                            params.textQuery(),
                            cursorDate,
                            cursorId,
                            pageSize,
                            ledgerScope);
            if (page.isEmpty()) {
                break;
            }
            for (EntrySearchRow entry : page) {
                ReportCsvRenderer.writeEntrySearchRow(writer, entry);
                rowsWritten++;
            }
            EntrySearchRow last = page.get(page.size() - 1);
            cursorDate = last.entryDate();
            cursorId = last.entryId();
            if (page.size() < pageSize) {
                break;
            }
        }
        ReportCsvRenderer.finishEntrySearchCsv(writer);
        return rowsWritten;
    }
}