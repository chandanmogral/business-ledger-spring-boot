package com.loctell.businessledger.server.reports.export;

import com.loctell.businessledger.server.ledger.idempotency.IdempotencyConflictException;
import com.loctell.businessledger.server.reports.export.persistence.ReportExportJobRepository.ExportJobRow;

import java.util.Arrays;
import java.util.UUID;

public final class ReportExportIdempotency {

    private ReportExportIdempotency() {}

    public static void assertMatchingRequest(
            ExportJobRow existing,
            UUID requestedBy,
            ReportExportType reportType,
            ReportExportFormat format,
            String canonicalParameters,
            ReportExportParameters existingParameters) {
        String expected =
                ReportExportParametersCanonicalizer.requestFingerprint(
                        requestedBy, reportType, format, canonicalParameters);
        String actual =
                ReportExportParametersCanonicalizer.requestFingerprint(
                        existing.requestedByUserId(),
                        existing.reportType(),
                        existing.format(),
                        ReportExportParametersCanonicalizer.canonicalParameters(existingParameters));
        byte[] expectedHash = ReportExportParametersCanonicalizer.fingerprintDigest(expected);
        byte[] actualHash = ReportExportParametersCanonicalizer.fingerprintDigest(actual);
        if (!Arrays.equals(expectedHash, actualHash)) {
            throw new IdempotencyConflictException();
        }
    }
}