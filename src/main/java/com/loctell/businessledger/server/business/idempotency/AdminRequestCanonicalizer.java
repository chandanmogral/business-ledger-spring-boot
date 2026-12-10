package com.loctell.businessledger.server.business.idempotency;

import java.util.List;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

public final class AdminRequestCanonicalizer {

    private AdminRequestCanonicalizer() {}

    public static byte[] businessDigest(UUID organizationId, String name) {
        return sha256("CREATE_BUSINESS|" + organizationId + "|" + len(name));
    }

    public static byte[] ledgerDigest(
            UUID organizationId,
            UUID businessId,
            String displayName,
            String businessLabel,
            String direction,
            Map<String, UUID> roleAccounts) {
        StringBuilder canonical = new StringBuilder();
        canonical.append("CREATE_LEDGER|").append(organizationId).append('|');
        canonical.append(businessId).append('|');
        canonical.append(len(displayName)).append('|');
        canonical.append(len(businessLabel)).append('|');
        canonical.append(len(direction)).append('|');
        TreeMap<String, UUID> sorted = new TreeMap<>();
        if (roleAccounts != null) {
            roleAccounts.forEach((role, accountId) -> sorted.put(role == null ? "" : role.trim(), accountId));
        }
        canonical.append(sorted.size()).append('|');
        sorted.forEach((role, accountId) -> canonical.append(len(role)).append(':').append(accountId).append(';'));
        return sha256(canonical.toString());
    }

    public static byte[] invitationDigest(UUID organizationId, String email, String displayName, String role) {
        String normalizedEmail = email == null ? "" : email.trim().toLowerCase();
        return sha256(
                "CREATE_INVITATION|"
                        + organizationId
                        + '|'
                        + len(normalizedEmail)
                        + '|'
                        + len(displayName)
                        + '|'
                        + len(role));
    }

    public static String provisionCanonical(
            UUID organizationId,
            String email,
            String username,
            String password,
            String firstName,
            String lastName,
            List<String> assignmentParts) {
        StringBuilder canonical = new StringBuilder();
        canonical.append("PROVISION_USER|").append(organizationId).append('|');
        canonical.append(len(email)).append('|');
        canonical.append(len(username)).append('|');
        canonical.append(len(password)).append('|');
        canonical.append(len(firstName)).append('|');
        canonical.append(len(lastName)).append('|');
        List<String> sorted = assignmentParts == null ? List.of() : assignmentParts.stream().sorted().toList();
        canonical.append(sorted.size()).append('|');
        sorted.forEach(part -> canonical.append(part).append(';'));
        return canonical.toString();
    }

    public static byte[] ledgerAccessDigest(
            UUID organizationId, UUID userId, UUID businessId, List<UUID> ledgerIds) {
        List<String> sorted =
                ledgerIds == null ? List.of() : ledgerIds.stream().map(UUID::toString).distinct().sorted().toList();
        StringBuilder canonical = new StringBuilder();
        canonical.append("REPLACE_LEDGER_ACCESS|").append(organizationId).append('|');
        canonical.append(userId).append('|').append(businessId).append('|');
        canonical.append(sorted.size()).append('|');
        sorted.forEach(id -> canonical.append(id).append(';'));
        return sha256(canonical.toString());
    }

    private static String len(String value) {
        String text = value == null ? "" : value.trim();
        return text.length() + ":" + text;
    }

    private static byte[] sha256(String payload) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
