package com.loctell.businessledger.server.reports.api;

import com.loctell.businessledger.server.reports.export.ReportExportFormat;
import com.loctell.businessledger.server.reports.export.ReportExportParameters;
import com.loctell.businessledger.server.reports.export.ReportExportService;
import com.loctell.businessledger.server.reports.export.ReportExportService.DownloadDescriptor;
import com.loctell.businessledger.server.reports.export.ReportExportService.ExportJobView;
import com.loctell.businessledger.server.reports.export.ReportExportStatus;
import com.loctell.businessledger.server.reports.export.ReportExportType;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/reports/exports")
public class ReportExportController {

    private final ReportExportService exportService;
    private final CurrentUserProvider currentUserProvider;

    public ReportExportController(ReportExportService exportService, CurrentUserProvider currentUserProvider) {
        this.exportService = exportService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ExportJobResponse create(
            @PathVariable UUID organizationId,
            @RequestBody CreateExportRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        UUID caller = currentUserProvider.requireUserId();
        ExportJobView job =
                exportService.createJob(
                        caller,
                        organizationId,
                        request.reportType(),
                        request.format(),
                        request.parameters(),
                        idempotencyKey);
        return ExportJobResponse.from(job);
    }

    @GetMapping(path = "/{exportId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ExportJobResponse status(@PathVariable UUID organizationId, @PathVariable UUID exportId) {
        UUID caller = currentUserProvider.requireUserId();
        return ExportJobResponse.from(exportService.getJob(caller, organizationId, exportId));
    }

    @GetMapping(path = "/{exportId}/download")
    public ResponseEntity<StreamingResponseBody> download(
            @PathVariable UUID organizationId, @PathVariable UUID exportId) {
        UUID caller = currentUserProvider.requireUserId();
        DownloadDescriptor descriptor = exportService.openDownload(caller, organizationId, exportId);
        StreamingResponseBody body =
                outputStream -> {
                    try (InputStream in = descriptor.stream()) {
                        in.transferTo(outputStream);
                    }
                };
        ResponseEntity.BodyBuilder builder =
                ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(descriptor.contentType()))
                        .header(
                                HttpHeaders.CONTENT_DISPOSITION,
                                "attachment; filename=\"" + descriptor.fileName() + "\"");
        if (descriptor.sizeBytes() != null) {
            builder.contentLength(descriptor.sizeBytes());
        }
        return builder.body(body);
    }

    public record CreateExportRequest(
            ReportExportType reportType, ReportExportFormat format, ReportExportParameters parameters) {}

    public record ExportJobResponse(
            UUID id,
            ReportExportType reportType,
            ReportExportFormat format,
            ReportExportStatus status,
            String lastError,
            Long rowCount,
            Long fileSizeBytes,
            java.time.Instant createdAt,
            java.time.Instant completedAt,
            java.time.Instant expiresAt) {

        static ExportJobResponse from(ExportJobView view) {
            return new ExportJobResponse(
                    view.id(),
                    view.reportType(),
                    view.format(),
                    view.status(),
                    view.lastError(),
                    view.rowCount(),
                    view.fileSizeBytes(),
                    view.createdAt(),
                    view.completedAt(),
                    view.expiresAt());
        }
    }
}