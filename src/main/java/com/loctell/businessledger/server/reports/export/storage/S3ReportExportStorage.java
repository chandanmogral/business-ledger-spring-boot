package com.loctell.businessledger.server.reports.export.storage;

import com.loctell.businessledger.server.reports.export.ReportExportProperties;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * S3-compatible object storage for report exports. Objects are private; keys are scoped by organization UUID.
 */
public class S3ReportExportStorage implements ReportExportStorage {

    private final S3Client s3Client;
    private final String bucket;

    public S3ReportExportStorage(ReportExportProperties properties, S3Client s3Client) {
        if (!StringUtils.hasText(properties.s3Bucket())) {
            throw new IllegalStateException("REPORT_EXPORT_S3_BUCKET is required when storage-type is s3");
        }
        this.s3Client = s3Client;
        this.bucket = properties.s3Bucket().trim();
    }

    @Override
    public OutputStream openTempWriteStream(UUID organizationId, UUID jobId, UUID claimToken, String extension)
            throws IOException {
        String partKey =
                objectKey(organizationId, ReportExportStorage.tempStorageKey(jobId, claimToken, extension));
        Path temp = Files.createTempFile("export-" + jobId + "-", ".part");
        OutputStream fileOut = Files.newOutputStream(temp);
        return new BufferedOutputStream(fileOut) {
            private boolean closed;

            @Override
            public void close() throws IOException {
                if (closed) {
                    return;
                }
                closed = true;
                try {
                    super.close();
                    s3Client.putObject(
                            PutObjectRequest.builder().bucket(bucket).key(partKey).build(),
                            RequestBody.fromFile(temp));
                } catch (RuntimeException e) {
                    throw new IOException("Failed to upload temporary export artifact", e);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
        };
    }

    @Override
    public void publishTempArtifact(UUID organizationId, UUID jobId, UUID claimToken, String extension)
            throws IOException {
        String tempKey = objectKey(organizationId, ReportExportStorage.tempStorageKey(jobId, claimToken, extension));
        String finalKey = objectKey(organizationId, ReportExportStorage.finalStorageKey(jobId, claimToken, extension));
        if (!objectExists(tempKey)) {
            throw new IOException("Temporary export artifact is missing");
        }
        s3Client.copyObject(
                CopyObjectRequest.builder()
                        .sourceBucket(bucket)
                        .sourceKey(tempKey)
                        .destinationBucket(bucket)
                        .destinationKey(finalKey)
                        .build());
        s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(tempKey).build());
    }

    @Override
    public InputStream openReadStream(UUID organizationId, String storageKey) throws IOException {
        String key = objectKey(organizationId, storageKey);
        try {
            return s3Client.getObject(builder -> builder.bucket(bucket).key(key));
        } catch (NoSuchKeyException e) {
            throw new IOException("Export artifact not found", e);
        }
    }

    @Override
    public void deleteArtifact(UUID organizationId, String storageKey) throws IOException {
        String key = objectKey(organizationId, storageKey);
        s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
    }

    @Override
    public void deleteAttemptArtifacts(UUID organizationId, UUID jobId, UUID claimToken, String extension)
            throws IOException {
        List<ObjectIdentifier> ids = new ArrayList<>();
        ids.add(
                ObjectIdentifier.builder()
                        .key(objectKey(organizationId, ReportExportStorage.tempStorageKey(jobId, claimToken, extension)))
                        .build());
        ids.add(
                ObjectIdentifier.builder()
                        .key(objectKey(organizationId, ReportExportStorage.finalStorageKey(jobId, claimToken, extension)))
                        .build());
        s3Client.deleteObjects(DeleteObjectsRequest.builder().bucket(bucket).delete(Delete.builder().objects(ids).build()).build());
    }

    @Override
    public long artifactSizeBytes(UUID organizationId, String storageKey) throws IOException {
        String key = objectKey(organizationId, storageKey);
        try {
            return s3Client
                    .headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build())
                    .contentLength();
        } catch (NoSuchKeyException e) {
            throw new IOException("Export artifact not found", e);
        }
    }

    @Override
    public boolean artifactExists(UUID organizationId, String storageKey) {
        return objectExists(objectKey(organizationId, storageKey));
    }

    @Override
    public Path resolvePath(UUID organizationId, String storageKey) {
        throw new UnsupportedOperationException("S3 export storage has no local path");
    }

    static String objectKey(UUID organizationId, String storageKey) {
        assertSafeStorageKey(storageKey);
        return organizationId + "/" + storageKey;
    }

    private static void assertSafeStorageKey(String storageKey) {
        if (storageKey == null || storageKey.isBlank() || storageKey.contains("..") || storageKey.contains("/")) {
            throw new IllegalArgumentException("Invalid storage key");
        }
    }

    private boolean objectExists(String key) {
        try {
            s3Client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

}