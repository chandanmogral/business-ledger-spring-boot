package com.loctell.businessledger.server.reports;

import com.loctell.businessledger.server.ledger.LedgerValidationException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportPaiseMathTest {

    @Test
    void sumExactAddsNormalBalances() {
        assertThat(ReportPaiseMath.sumExact(List.of(20_000L, 30_000L), "Overview total balance")).isEqualTo(50_000L);
    }

    @Test
    void sumExactRejectsOverflow() {
        assertThatThrownBy(() -> ReportPaiseMath.sumExact(List.of(Long.MAX_VALUE, 1L), "Overview total balance"))
                .isInstanceOf(LedgerValidationException.class)
                .hasMessageContaining("Overview total balance");
    }

    @Test
    void addExactRejectsOverflow() {
        assertThatThrownBy(() -> ReportPaiseMath.addExact(Long.MAX_VALUE, 1L, "Organization activity net movement"))
                .isInstanceOf(LedgerValidationException.class);
    }
}