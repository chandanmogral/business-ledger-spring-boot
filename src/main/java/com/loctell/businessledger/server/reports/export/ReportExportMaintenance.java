package com.loctell.businessledger.server.reports.export;

import com.loctell.businessledger.server.reports.export.persistence.ReportExportJobRepository;
import com.loctell.businessledger.server.reports.export.storage.ReportExportStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ReportExportMaintenance {

    private static final Logger log = LoggerFactory.getLogger(ReportExportMaintenance.class);

    private final ReportExportJobRepository jobRepository;
    private final ReportExportProperties properties;
    private final ReportExportProcessor processor;
    private final ReportExportStorage storage;
    private final JdbcClient jdbc;

    public ReportExportMaintenance(
            ReportExportJobRepository jobRepository,
            ReportExportProperties properties,
            ReportExportProcessor processor,
            ReportExportStorage storage,
            JdbcClient jdbc) {
        this.jobRepository = jobRepository;
        this.properties = properties;
        this.processor = processor;
        this.storage = storage;
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelayString = "${business-ledger.report-exports.maintenance-interval-ms:60000}")
    public void maintain() {
        jobRepository.recoverStaleProcessing(properties.processingLeaseSeconds());
        int expired = jobRepository.markExpiredCompleted();
        if (expired > 0) {
            log.info("Marked {} report export job(s) as EXPIRED", expired);
        }
        cleanupExpiredArtifacts();
        processor.processSingleJob();
    }

    private void cleanupExpiredArtifacts() {
        List<ExpiredArtifact> rows =
                jdbc.sql(
                                """
                                SELECT organization_id, artifact_storage_key
                                FROM app.report_export_job
                                WHERE status = 'EXPIRED' AND artifact_storage_key IS NOT NULL
                                LIMIT 20
                                """)
                        .query(
                                (rs, n) ->
                                        new ExpiredArtifact(
                                                rs.getObject("organization_id", java.util.UUID.class),
                                                rs.getString("artifact_storage_key")))
                        .list();
        for (ExpiredArtifact row : rows) {
            try {
                storage.deleteArtifact(row.organizationId(), row.storageKey());
                jdbc.sql(
                                """
                                UPDATE app.report_export_job
                                SET artifact_storage_key = NULL
                                WHERE organization_id = :orgId AND artifact_storage_key = :key
                                """)
                        .param("orgId", row.organizationId())
                        .param("key", row.storageKey())
                        .update();
            } catch (Exception e) {
                log.warn("Failed to delete expired export artifact: {}", e.getMessage());
            }
        }
    }

    private record ExpiredArtifact(java.util.UUID organizationId, String storageKey) {}
}