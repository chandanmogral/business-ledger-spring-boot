package com.loctell.businessledger.server.reports.export.storage;

import com.loctell.businessledger.server.reports.export.ReportExportProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

public class LocalReportExportStorage implements ReportExportStorage {

    private final Path basePath;

    public LocalReportExportStorage(ReportExportProperties properties) {
        this.basePath = Path.of(properties.storageBasePath()).toAbsolutePath().normalize();
    }

    @Override
    public OutputStream openTempWriteStream(UUID organizationId, UUID jobId, UUID claimToken, String extension)
            throws IOException {
        String key = ReportExportStorage.tempStorageKey(jobId, claimToken, extension);
        Path path = resolvePath(organizationId, key);
        Files.createDirectories(path.getParent());
        return Files.newOutputStream(
                path,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
    }

    @Override
    public void publishTempArtifact(UUID organizationId, UUID jobId, UUID claimToken, String extension)
            throws IOException {
        Path temp = resolvePath(organizationId, ReportExportStorage.tempStorageKey(jobId, claimToken, extension));
        Path finalPath = resolvePath(organizationId, ReportExportStorage.finalStorageKey(jobId, claimToken, extension));
        if (!Files.isRegularFile(temp)) {
            throw new IOException("Temporary export artifact is missing");
        }
        try {
            Files.move(temp, finalPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, finalPath, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public InputStream openReadStream(UUID organizationId, String storageKey) throws IOException {
        Path path = resolvePath(organizationId, storageKey);
        if (!Files.isRegularFile(path)) {
            throw new IOException("Export artifact not found");
        }
        return Files.newInputStream(path);
    }

    @Override
    public void deleteArtifact(UUID organizationId, String storageKey) throws IOException {
        Path path = resolvePath(organizationId, storageKey);
        Files.deleteIfExists(path);
    }

    @Override
    public void deleteAttemptArtifacts(UUID organizationId, UUID jobId, UUID claimToken, String extension)
            throws IOException {
        Files.deleteIfExists(
                resolvePath(organizationId, ReportExportStorage.tempStorageKey(jobId, claimToken, extension)));
        Files.deleteIfExists(
                resolvePath(organizationId, ReportExportStorage.finalStorageKey(jobId, claimToken, extension)));
    }

    @Override
    public long artifactSizeBytes(UUID organizationId, String storageKey) throws IOException {
        return Files.size(resolvePath(organizationId, storageKey));
    }

    @Override
    public boolean artifactExists(UUID organizationId, String storageKey) {
        return Files.isRegularFile(resolvePath(organizationId, storageKey));
    }

    @Override
    public Path resolvePath(UUID organizationId, String storageKey) {
        Path orgRoot = basePath.resolve(organizationId.toString()).normalize();
        Path resolved = orgRoot.resolve(storageKey).normalize();
        if (!resolved.startsWith(orgRoot)) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return resolved;
    }
}