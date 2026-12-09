package com.loctell.businessledger.server.ledgers;

import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.ledger.MoneyPaise;
import com.loctell.businessledger.server.ledger.domain.JournalEntryLine;
import com.loctell.businessledger.server.ledgers.domain.EntryEventType;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import com.loctell.businessledger.server.ledgers.domain.LedgerDirection;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Server-side posting lines mirroring demo `posting.dart` using resolved role accounts. */
public final class LedgerEventPostingRules {

    private LedgerEventPostingRules() {}

    public record PaiseLine(UUID accountId, boolean debit, long amountPaise) {}

    public static List<PaiseLine> buildEventLines(
            EntryEventType event, LedgerDirection direction, long amountPaise, Map<LedgerAccountRole, UUID> roles) {
        MoneyPaise.requirePositivePaise(amountPaise);
        UUID primary = requireRole(roles, LedgerAccountRole.PRIMARY);
        if (event == EntryEventType.OPENING) {
            if (direction == LedgerDirection.RECEIVABLE) {
                return List.of(
                        debit(primary, amountPaise),
                        credit(requireRole(roles, LedgerAccountRole.OPENING_BALANCE), amountPaise));
            }
            return List.of(
                    debit(requireRole(roles, LedgerAccountRole.OPENING_BALANCE), amountPaise),
                    credit(primary, amountPaise));
        }
        return switch (event) {
            case INVOICE -> List.of(
                    debit(primary, amountPaise), credit(requireRole(roles, LedgerAccountRole.SALES), amountPaise));
            case RECEIPT -> List.of(
                    debit(requireRole(roles, LedgerAccountRole.OPENING_BALANCE), amountPaise),
                    credit(primary, amountPaise));
            case CREDIT_NOTE -> List.of(
                    debit(requireRole(roles, LedgerAccountRole.RETURNS), amountPaise),
                    credit(primary, amountPaise));
            case BILL -> List.of(
                    debit(requireRole(roles, LedgerAccountRole.EXPENSE), amountPaise),
                    credit(primary, amountPaise));
            case PAYMENT -> List.of(
                    debit(primary, amountPaise),
                    credit(requireRole(roles, LedgerAccountRole.OPENING_BALANCE), amountPaise));
            case DEBIT_NOTE -> List.of(
                    debit(primary, amountPaise), credit(requireRole(roles, LedgerAccountRole.EXPENSE), amountPaise));
            case TRANSFER_OUT -> {
                if (direction == LedgerDirection.RECEIVABLE) {
                    yield List.of(
                            debit(requireRole(roles, LedgerAccountRole.CLEARING), amountPaise),
                            credit(primary, amountPaise));
                }
                yield List.of(
                        debit(primary, amountPaise),
                        credit(requireRole(roles, LedgerAccountRole.CLEARING), amountPaise));
            }
            case TRANSFER_IN -> {
                if (direction == LedgerDirection.RECEIVABLE) {
                    yield List.of(
                            debit(primary, amountPaise),
                            credit(requireRole(roles, LedgerAccountRole.CLEARING), amountPaise));
                }
                yield List.of(
                        debit(requireRole(roles, LedgerAccountRole.CLEARING), amountPaise),
                        credit(primary, amountPaise));
            }
            case OPENING -> throw new IllegalStateException("handled above");
        };
    }

    public static List<JournalEntryLine> toJournalLines(
            UUID organizationId, UUID journalEntryId, List<PaiseLine> paiseLines) {
        List<JournalEntryLine> lines = new ArrayList<>();
        int lineNo = 1;
        for (PaiseLine line : paiseLines) {
            BigDecimal major = MoneyPaise.toMajor(line.amountPaise());
            BigDecimal debit = line.debit() ? major : BigDecimal.ZERO.setScale(2);
            BigDecimal credit = line.debit() ? BigDecimal.ZERO.setScale(2) : major;
            long debitPaise = line.debit() ? line.amountPaise() : 0L;
            long creditPaise = line.debit() ? 0L : line.amountPaise();
            lines.add(
                    new JournalEntryLine(
                            UUID.randomUUID(),
                            organizationId,
                            journalEntryId,
                            lineNo++,
                            line.accountId(),
                            debit,
                            credit,
                            debitPaise,
                            creditPaise,
                            Instant.now()));
        }
        return lines;
    }

    private static PaiseLine debit(UUID accountId, long amountPaise) {
        return new PaiseLine(accountId, true, amountPaise);
    }

    private static PaiseLine credit(UUID accountId, long amountPaise) {
        return new PaiseLine(accountId, false, amountPaise);
    }

    private static UUID requireRole(Map<LedgerAccountRole, UUID> roles, LedgerAccountRole role) {
        UUID id = roles.get(role);
        if (id == null) {
            throw LedgerValidationException.badRequest("Ledger account role not configured: " + role.name());
        }
        return id;
    }
}