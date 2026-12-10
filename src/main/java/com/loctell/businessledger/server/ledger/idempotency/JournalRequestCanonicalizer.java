package com.loctell.businessledger.server.ledger.idempotency;

import com.loctell.businessledger.server.ledger.JournalEntryService.LineInput;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Deterministic request fingerprint for journal write idempotency. */
public final class JournalRequestCanonicalizer {

    private JournalRequestCanonicalizer() {}

    public static byte[] createDraftDigest(
            LocalDate entryDate, String description, String reference, List<LineInput> lines) {
        StringBuilder canonical = new StringBuilder();
        canonical.append("CREATE_DRAFT|");
        canonical.append(entryDate).append('|');
        canonical.append(lenPrefixed(normalize(description))).append('|');
        canonical.append(lenPrefixed(normalize(reference))).append('|');
        canonical.append(lines.size()).append('|');
        for (LineInput line : lines) {
            canonical.append(line.accountId()).append(':');
            canonical.append(lenPrefixed(scale2(line.debit()))).append(':');
            canonical.append(lenPrefixed(scale2(line.credit()))).append(';');
        }
        return sha256(canonical.toString());
    }

    public static byte[] reverseDigest(UUID originalEntryId, String description, String reference, String reason) {
        String canonical =
                "REVERSE|"
                        + originalEntryId
                        + '|'
                        + lenPrefixed(normalize(description))
                        + '|'
                        + lenPrefixed(normalize(reference))
                        + '|'
                        + lenPrefixed(normalize(reason));
        return sha256(canonical);
    }

    public static byte[] reverseTransferDigest(
            UUID transferId, String description, String reference, String reason) {
        String canonical =
                "REVERSE_TRANSFER|"
                        + transferId
                        + '|'
                        + lenPrefixed(normalize(description))
                        + '|'
                        + lenPrefixed(normalize(reference))
                        + '|'
                        + lenPrefixed(normalize(reason));
        return sha256(canonical);
    }

    public static byte[] postEventDigest(
            UUID ledgerId,
            String eventType,
            long amountPaise,
            LocalDate entryDate,
            String description,
            String reference) {
        String canonical =
                "POST_EVENT|"
                        + ledgerId
                        + '|'
                        + lenPrefixed(normalize(eventType))
                        + '|'
                        + amountPaise
                        + '|'
                        + entryDate
                        + '|'
                        + lenPrefixed(normalize(description))
                        + '|'
                        + lenPrefixed(normalize(reference));
        return sha256(canonical);
    }

    public static byte[] transferDigest(
            UUID sourceLedgerId,
            UUID destinationLedgerId,
            long amountPaise,
            LocalDate entryDate,
            String description,
            String reference) {
        String canonical =
                "TRANSFER|"
                        + sourceLedgerId
                        + '|'
                        + destinationLedgerId
                        + '|'
                        + amountPaise
                        + '|'
                        + entryDate
                        + '|'
                        + lenPrefixed(normalize(description))
                        + '|'
                        + lenPrefixed(normalize(reference));
        return sha256(canonical);
    }

    /** Length-prefixed UTF-8 payload: decimal length + ':' + text (avoids delimiter collisions). */
    static String lenPrefixed(String value) {
        String text = value == null ? "" : value;
        return text.length() + ":" + text;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    private static String scale2(BigDecimal amount) {
        if (amount == null || amount.signum() == 0) {
            return "0.00";
        }
        return amount.setScale(2, java.math.RoundingMode.UNNECESSARY).toPlainString();
    }

    private static byte[] sha256(String payload) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}