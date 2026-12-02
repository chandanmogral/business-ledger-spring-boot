package com.loctell.businessledger.server.ledger.domain;

import com.loctell.businessledger.server.ledger.LedgerValidationException;

public enum GlAccountType {
    ASSET(NormalBalance.DEBIT),
    LIABILITY(NormalBalance.CREDIT),
    EQUITY(NormalBalance.CREDIT),
    REVENUE(NormalBalance.CREDIT),
    EXPENSE(NormalBalance.DEBIT);

    private final NormalBalance defaultNormalBalance;

    GlAccountType(NormalBalance defaultNormalBalance) {
        this.defaultNormalBalance = defaultNormalBalance;
    }

    public NormalBalance defaultNormalBalance() {
        return defaultNormalBalance;
    }

    public void assertCompatibleNormalBalance(NormalBalance normalBalance) {
        if (normalBalance != defaultNormalBalance) {
            throw LedgerValidationException.badRequest("Account type and normal balance are incompatible");
        }
    }
}