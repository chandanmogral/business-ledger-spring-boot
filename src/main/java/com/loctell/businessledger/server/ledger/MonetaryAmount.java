package com.loctell.businessledger.server.ledger;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Exact decimal amounts: NUMERIC(19,2), no floating-point. */
public final class MonetaryAmount {

    public static final int SCALE = 2;
    public static final int PRECISION = 19;

    private MonetaryAmount() {}

    public static BigDecimal validatePositiveLineAmount(BigDecimal amount) {
        if (amount == null) {
            throw LedgerValidationException.badRequest("Amount is required");
        }
        if (amount.signum() <= 0) {
            throw LedgerValidationException.badRequest("Amount must be positive");
        }
        if (amount.scale() > SCALE) {
            throw LedgerValidationException.badRequest("Amount exceeds supported scale of " + SCALE);
        }
        BigDecimal normalized = amount.setScale(SCALE, RoundingMode.UNNECESSARY);
        if (normalized.precision() > PRECISION) {
            throw LedgerValidationException.badRequest("Amount exceeds supported precision");
        }
        return normalized;
    }

    public static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(SCALE);
    }
}