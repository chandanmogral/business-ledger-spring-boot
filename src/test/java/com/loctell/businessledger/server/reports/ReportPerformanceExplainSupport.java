package com.loctell.businessledger.server.reports;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ReportPerformanceExplainSupport {

    private static final Pattern INDEX_NAME =
            Pattern.compile("(?:Index Scan|Index Only Scan|Bitmap Index Scan) using ([\\w_]+)");
    private static final Pattern SEQ_SCAN = Pattern.compile("Seq Scan on (\\S+)");

    private ReportPerformanceExplainSupport() {}

    static String formatPlan(List<String> lines) {
        return String.join(" | ", lines);
    }

    static Optional<String> primaryIndexFromPlan(List<String> lines) {
        for (String line : lines) {
            Matcher matcher = INDEX_NAME.matcher(line);
            if (matcher.find()) {
                return Optional.of(matcher.group(1));
            }
            Matcher seq = SEQ_SCAN.matcher(line);
            if (seq.find()) {
                return Optional.of("Seq Scan on " + seq.group(1));
            }
        }
        return Optional.empty();
    }
}