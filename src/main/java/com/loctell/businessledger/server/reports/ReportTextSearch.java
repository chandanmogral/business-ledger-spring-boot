package com.loctell.businessledger.server.reports;

import com.loctell.businessledger.server.ledger.LedgerValidationException;

public final class ReportTextSearch {

    private static final int MIN_QUERY_LENGTH = 2;
    private static final int MAX_QUERY_LENGTH = 200;

    private ReportTextSearch() {}

    /** Returns an ILIKE pattern with {@code %} wildcards, or {@code null} when query is blank. */
    public static String toIlikePattern(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String trimmed = query.trim();
        if (trimmed.length() < MIN_QUERY_LENGTH) {
            throw LedgerValidationException.badRequest("Search query must be at least " + MIN_QUERY_LENGTH + " characters");
        }
        if (trimmed.length() > MAX_QUERY_LENGTH) {
            throw LedgerValidationException.badRequest("Search query is too long");
        }
        String escaped = escapeIlike(trimmed);
        return "%" + escaped + "%";
    }

    private static String escapeIlike(String value) {
        var out = new StringBuilder(value.length() + 4);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%' || c == '_' || c == '\\') {
                out.append('\\');
            }
            out.append(c);
        }
        return out.toString();
    }
}