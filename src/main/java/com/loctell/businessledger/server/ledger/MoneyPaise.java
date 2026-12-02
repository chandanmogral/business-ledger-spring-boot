package com.loctell.businessledger.server.ledger;

import java.math.BigDecimal;

public final class MoneyPaise {

    public static final long MAX_PAISE = 9_223_372_036_854_775_807L; // practical bound below Long.MAX

    private MoneyPaise() {}

    public static long fromAmount(BigDecimal amount) {
        BigDecimal validated = MonetaryAmount.validatePositiveLineAmount(amount);
        BigDecimal paise = validated.movePointRight(2);
        if (paise.scale() > 0) {
            throw LedgerValidationException.badRequest("Amount is not representable as whole paise");
        }
        long value = paise.longValueExact();
        if (value < 0) {
            throw LedgerValidationException.badRequest("Invalid paise value");
        }
        return value;
    }

    public static long fromZero() {
        return 0L;
    }

    public static long fromDebitOrZero(BigDecimal debit) {
        return debit == null || debit.signum() == 0 ? 0L : fromAmount(debit);
    }

    public static long fromCreditOrZero(BigDecimal credit) {
        return credit == null || credit.signum() == 0 ? 0L : fromAmount(credit);
    }

    public static long requirePositivePaise(Long amountPaise) {
        if (amountPaise == null || amountPaise <= 0) {
            throw LedgerValidationException.badRequest("amountPaise must be a positive integer");
        }
        if (amountPaise > MAX_PAISE) {
            throw LedgerValidationException.badRequest("amountPaise exceeds maximum");
        }
        return amountPaise;
    }

    public static BigDecimal toMajor(long paise) {
        return BigDecimal.valueOf(paise, 2);
    }
}