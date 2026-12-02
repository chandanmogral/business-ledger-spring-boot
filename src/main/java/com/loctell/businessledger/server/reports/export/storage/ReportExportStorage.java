package com.loctell.businessledger.server.reports.export.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.UUID;

public interface ReportExportStorage {

    OutputStream openTempWriteStream(UUID organizationId, UUID jobId, UUID claimToken, String extension)
            throws IOException;

    void publishTempArtifact(UUID organizationId, UUID jobId, UUID claimToken, String extension) throws IOException;

    InputStream openReadStream(UUID organizationId, String storageKey) throws IOException;

    void deleteArtifact(UUID organizationId, String storageKey) throws IOException;

    /** Deletes temp and final paths for one processing attempt only. */
    void deleteAttemptArtifacts(UUID organizationId, UUID jobId, UUID claimToken, String extension) throws IOException;

    long artifactSizeBytes(UUID organizationId, String storageKey) throws IOException;

    boolean artifactExists(UUID organizationId, String storageKey);

    /** Local filesystem path; unsupported for remote object storage. */
    Path resolvePath(UUID organizationId, String storageKey);

    static String tempStorageKey(UUID jobId, UUID claimToken, String extension) {
        return artifactBaseName(jobId, claimToken) + "." + extension + ".part";
    }

    static String finalStorageKey(UUID jobId, UUID claimToken, String extension) {
        return artifactBaseName(jobId, claimToken) + "." + extension;
    }

    private static String artifactBaseName(UUID jobId, UUID claimToken) {
        return jobId + "_" + claimToken;
    }
}