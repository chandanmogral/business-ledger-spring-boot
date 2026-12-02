package com.loctell.businessledger.server.reports.export.csv;

public final class ReportCsvEscaping {

    private ReportCsvEscaping() {}

    public static String cell(String value) {
        if (value == null) {
            return "";
        }
        String safe = defendFormulaInjection(value);
        if (safe.indexOf('"') >= 0 || safe.indexOf(',') >= 0 || safe.indexOf('\n') >= 0 || safe.indexOf('\r') >= 0) {
            return '"' + safe.replace("\"", "\"\"") + '"';
        }
        return safe;
    }

    static String defendFormulaInjection(String value) {
        if (value.isEmpty()) {
            return value;
        }
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t') {
            return "'" + value;
        }
        return value;
    }
}