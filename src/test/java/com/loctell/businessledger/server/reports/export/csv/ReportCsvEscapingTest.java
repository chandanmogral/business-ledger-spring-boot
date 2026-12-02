package com.loctell.businessledger.server.reports.export.csv;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReportCsvEscapingTest {

    @Test
    void quotesAndEscapesCommas() {
        assertThat(ReportCsvEscaping.cell("a,b")).isEqualTo("\"a,b\"");
    }

    @Test
    void defendsFormulaInjection() {
        assertThat(ReportCsvEscaping.cell("=1+1")).isEqualTo("'=1+1");
        assertThat(ReportCsvEscaping.cell("+cmd")).isEqualTo("'+cmd");
    }
}