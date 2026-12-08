package com.loctell.businessledger.server.reports.export;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReportExportParameters(
        LocalDate fromDate,
        LocalDate toDate,
        UUID ledgerId,
        String entryEvent,
        String textQuery,
        List<UUID> businessIds) {

    public ReportExportParameters(
            LocalDate fromDate, LocalDate toDate, UUID ledgerId, String entryEvent, String textQuery) {
        this(fromDate, toDate, ledgerId, entryEvent, textQuery, null);
    }

    public ReportExportParameters {
        if (businessIds == null || businessIds.isEmpty()) {
            businessIds = null;
        } else {
            businessIds = businessIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
            if (businessIds.isEmpty()) {
                businessIds = null;
            }
        }
    }
}