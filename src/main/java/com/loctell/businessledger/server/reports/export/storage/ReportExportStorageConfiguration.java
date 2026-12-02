package com.loctell.businessledger.server.reports.export.storage;

import com.loctell.businessledger.server.reports.export.ReportExportProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

import java.net.URI;

@Configuration
public class ReportExportStorageConfiguration {

    @Bean
    @ConditionalOnProperty(
            name = "business-ledger.report-exports.storage-type",
            havingValue = ReportExportProperties.STORAGE_TYPE_LOCAL,
            matchIfMissing = true)
    ReportExportStorage localReportExportStorage(ReportExportProperties properties) {
        return new LocalReportExportStorage(properties);
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(
            name = "business-ledger.report-exports.storage-type",
            havingValue = ReportExportProperties.STORAGE_TYPE_S3)
    S3Client reportExportS3Client(ReportExportProperties properties) {
        if (!StringUtils.hasText(properties.s3Region())) {
            throw new IllegalStateException("REPORT_EXPORT_S3_REGION is required when storage-type is s3");
        }
        var builder =
                S3Client.builder()
                        .region(Region.of(properties.s3Region().trim()))
                        .serviceConfiguration(
                                S3Configuration.builder().pathStyleAccessEnabled(usePathStyle(properties)).build());
        if (StringUtils.hasText(properties.s3Endpoint())) {
            builder.endpointOverride(URI.create(properties.s3Endpoint().trim()));
        }
        if (StringUtils.hasText(properties.s3AccessKeyId()) && StringUtils.hasText(properties.s3SecretAccessKey())) {
            builder.credentialsProvider(
                    StaticCredentialsProvider.create(
                            AwsBasicCredentials.create(
                                    properties.s3AccessKeyId().trim(), properties.s3SecretAccessKey().trim())));
        }
        return builder.build();
    }

    @Bean
    @ConditionalOnProperty(
            name = "business-ledger.report-exports.storage-type",
            havingValue = ReportExportProperties.STORAGE_TYPE_S3)
    ReportExportStorage s3ReportExportStorage(ReportExportProperties properties, S3Client reportExportS3Client) {
        return new S3ReportExportStorage(properties, reportExportS3Client);
    }

    private static boolean usePathStyle(ReportExportProperties properties) {
        return StringUtils.hasText(properties.s3Endpoint());
    }
}