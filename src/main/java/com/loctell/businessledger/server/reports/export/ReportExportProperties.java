package com.loctell.businessledger.server.reports.export;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "business-ledger.report-exports")
public record ReportExportProperties(
        String storageType,
        String storageBasePath,
        long processingLeaseSeconds,
        long artifactTtlHours,
        long maxExportRows,
        boolean autoDispatchAfterCommit,
        long maintenanceIntervalMs,
        String s3Bucket,
        String s3Region,
        String s3Endpoint,
        String s3AccessKeyId,
        String s3SecretAccessKey) {

    public static final String STORAGE_TYPE_LOCAL = "local";
    public static final String STORAGE_TYPE_S3 = "s3";

    public ReportExportProperties {
        if (storageType == null || storageType.isBlank()) {
            storageType = STORAGE_TYPE_LOCAL;
        }
        storageType = storageType.trim().toLowerCase();
        if (processingLeaseSeconds <= 0) {
            processingLeaseSeconds = 300;
        }
        if (artifactTtlHours <= 0) {
            artifactTtlHours = 72;
        }
        if (maxExportRows <= 0) {
            maxExportRows = 100_000;
        }
        if (maintenanceIntervalMs <= 0) {
            maintenanceIntervalMs = 60_000;
        }
        if (storageBasePath == null || storageBasePath.isBlank()) {
            storageBasePath = "./data/report-exports";
        }
    }

    public boolean useS3() {
        return STORAGE_TYPE_S3.equals(storageType);
    }
}