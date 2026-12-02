package com.loctell.businessledger.server.ledger;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MonetaryAmountTest {

  @Test
  void rejectsMoreThanTwoDecimalPlaces() {
    assertThatThrownBy(() -> MonetaryAmount.validatePositiveLineAmount(new BigDecimal("1.234")))
        .isInstanceOf(LedgerValidationException.class);
  }

  @Test
  void exactDecimalArithmeticAvoidsFloatingPointIssues() {
    BigDecimal a = MonetaryAmount.validatePositiveLineAmount(new BigDecimal("0.10"));
    BigDecimal b = MonetaryAmount.validatePositiveLineAmount(new BigDecimal("0.20"));
    assertThat(a.add(b)).isEqualByComparingTo(new BigDecimal("0.30"));
  }
}