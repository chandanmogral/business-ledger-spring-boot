package com.loctell.businessledger.server.reports;

import com.loctell.businessledger.server.ledger.LedgerValidationException;

public final class ReportPaiseMath {

    private ReportPaiseMath() {}

    public static long sumExact(Iterable<Long> paiseValues, String overflowContext) {
        long total = 0L;
        for (long value : paiseValues) {
            try {
                total = Math.addExact(total, value);
            } catch (ArithmeticException ex) {
                throw LedgerValidationException.badRequest(
                        overflowContext + " exceeds supported signed 64-bit aggregate range");
            }
        }
        return total;
    }

    public static long addExact(long left, long right, String overflowContext) {
        try {
            return Math.addExact(left, right);
        } catch (ArithmeticException ex) {
            throw LedgerValidationException.badRequest(
                    overflowContext + " exceeds supported signed 64-bit aggregate range");
        }
    }
}