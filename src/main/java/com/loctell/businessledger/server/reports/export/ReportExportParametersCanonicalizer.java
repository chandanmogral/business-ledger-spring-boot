package com.loctell.businessledger.server.reports.export;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.UUID;

/** Deterministic fingerprints for export idempotency. */
public final class ReportExportParametersCanonicalizer {

    private ReportExportParametersCanonicalizer() {}

    public static String canonicalParameters(ReportExportParameters parameters) {
        if (parameters == null) {
            return "params|";
        }
        return "params|"
                + field(parameters.fromDate())
                + "|"
                + field(parameters.toDate())
                + "|"
                + field(parameters.ledgerId())
                + "|"
                + normalize(parameters.entryEvent())
                + "|"
                + normalize(parameters.textQuery());
    }

    public static String requestFingerprint(
            UUID requestedBy,
            ReportExportType reportType,
            ReportExportFormat format,
            String canonicalParameters) {
        return requestedBy
                + "|"
                + reportType.name()
                + "|"
                + format.name()
                + "|"
                + canonicalParameters;
    }

    public static byte[] fingerprintDigest(String requestFingerprint) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return digest.digest(requestFingerprint.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String field(LocalDate value) {
        return value == null ? "" : value.toString();
    }

    private static String field(UUID value) {
        return value == null ? "" : value.toString();
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }
}