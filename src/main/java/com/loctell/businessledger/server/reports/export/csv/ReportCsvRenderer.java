package com.loctell.businessledger.server.reports.export.csv;

import com.loctell.businessledger.server.reports.ReportService;
import com.loctell.businessledger.server.reports.ReportService.ActivitySummary;
import com.loctell.businessledger.server.reports.ReportService.EntrySearchRow;
import com.loctell.businessledger.server.reports.ReportService.OverviewReport;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ReportCsvRenderer {

    private ReportCsvRenderer() {}

    public static long renderOverview(OutputStream out, OverviewReport report) throws IOException {
        var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        writer.write("ledger_id,display_name,balance_paise\n");
        long rows = 0;
        for (var row : report.ledgers()) {
            writer.write(csvLine(row.ledgerId(), row.displayName(), row.balancePaise()));
            rows++;
        }
        writer.write(csvLine("TOTAL", "", report.totalBalancePaise()));
        rows++;
        writer.flush();
        return rows;
    }

    public static long renderActivity(
            OutputStream out, LocalDate from, LocalDate to, ActivitySummary summary) throws IOException {
        var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        writer.write("from_date,to_date,net_primary_paise_movement,entry_count\n");
        writer.write(
                csvLine(from.toString(), to.toString(), summary.netPrimaryPaiseMovement(), summary.entryCount()));
        writer.flush();
        return 1;
    }

    private static final String ENTRY_SEARCH_HEADER =
            "entry_id,ledger_id,entry_date,entry_event,reference,description,amount_paise,transfer_id,reverses_entry_id,reversed_by_entry_id\n";

    public static OutputStreamWriter beginEntrySearchCsv(OutputStream out) throws IOException {
        var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        writer.write(ENTRY_SEARCH_HEADER);
        return writer;
    }

    public static void writeEntrySearchRow(OutputStreamWriter writer, EntrySearchRow row) throws IOException {
        writer.write(
                csvLine(
                        row.entryId(),
                        row.ledgerId(),
                        row.entryDate(),
                        row.entryEvent(),
                        row.reference(),
                        row.description(),
                        row.amountPaise(),
                        row.transferId(),
                        row.reversesEntryId(),
                        row.reversedByEntryId()));
    }

    public static long renderEntrySearch(OutputStream out, List<EntrySearchRow> entries) throws IOException {
        var writer = beginEntrySearchCsv(out);
        long rows = 0;
        for (var row : entries) {
            writeEntrySearchRow(writer, row);
            rows++;
        }
        writer.flush();
        return rows;
    }

    public static void finishEntrySearchCsv(OutputStreamWriter writer) throws IOException {
        writer.flush();
    }

    private static String csvLine(Object... values) throws IOException {
        var sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(ReportCsvEscaping.cell(stringValue(values[i])));
        }
        sb.append('\n');
        return sb.toString();
    }

    private static String stringValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof LocalDate d) {
            return d.toString();
        }
        if (value instanceof UUID u) {
            return u.toString();
        }
        return String.valueOf(value);
    }
}