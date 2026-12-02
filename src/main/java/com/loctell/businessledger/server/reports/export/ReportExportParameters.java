package com.loctell.businessledger.server.reports.export;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDate;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReportExportParameters(
        LocalDate fromDate,
        LocalDate toDate,
        UUID ledgerId,
        String entryEvent,
        String textQuery) {}