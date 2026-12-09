package com.loctell.businessledger.server.ledgers;

import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class LedgerEventPostingRulesTest {

  @Test
  void receivableAndPayableEventsPostBalancedLinesOnThePrimaryAccount() {
    Map<LedgerAccountRole, UUID> roles = roles();
    UUID primary = roles.get(LedgerAccountRole.PRIMARY);
    long amount = 1_500L;

    assertPrimarySide(EntryEventType.OPENING, LedgerDirection.RECEIVABLE, amount, roles, primary, true);
    assertPrimarySide(EntryEventType.INVOICE, LedgerDirection.RECEIVABLE, amount, roles, primary, true);
    assertPrimarySide(EntryEventType.RECEIPT, LedgerDirection.RECEIVABLE, amount, roles, primary, false);
    assertPrimarySide(EntryEventType.CREDIT_NOTE, LedgerDirection.RECEIVABLE, amount, roles, primary, false);

    assertPrimarySide(EntryEventType.OPENING, LedgerDirection.PAYABLE, amount, roles, primary, false);
    assertPrimarySide(EntryEventType.BILL, LedgerDirection.PAYABLE, amount, roles, primary, false);
    assertPrimarySide(EntryEventType.PAYMENT, LedgerDirection.PAYABLE, amount, roles, primary, true);
    assertPrimarySide(EntryEventType.DEBIT_NOTE, LedgerDirection.PAYABLE, amount, roles, primary, true);
  }

  private static void assertPrimarySide(
      EntryEventType event,
      LedgerDirection direction,
      long amount,
      Map<LedgerAccountRole, UUID> roles,
      UUID primary,
      boolean primaryIsDebit) {
    List<LedgerEventPostingRules.PaiseLine> lines =
        LedgerEventPostingRules.buildEventLines(event, direction, amount, roles);
    assertThat(lines).hasSize(2);
    long debit = 0L;
    long credit = 0L;
    LedgerEventPostingRules.PaiseLine primaryLine = null;
    for (LedgerEventPostingRules.PaiseLine line : lines) {
      assertThat(line.amountPaise()).isEqualTo(amount);
      if (line.debit()) {
        debit += line.amountPaise();
      } else {
        credit += line.amountPaise();
      }
      if (line.accountId().equals(primary)) {
        primaryLine = line;
      }
    }
    assertThat(debit).isEqualTo(credit).isEqualTo(amount);
    assertThat(primaryLine).isNotNull();
    assertThat(primaryLine.debit()).isEqualTo(primaryIsDebit);
  }

  private static Map<LedgerAccountRole, UUID> roles() {
    Map<LedgerAccountRole, UUID> roles = new EnumMap<>(LedgerAccountRole.class);
    for (LedgerAccountRole role : LedgerAccountRole.values()) {
      roles.put(role, UUID.randomUUID());
    }
    return roles;
  }
}
