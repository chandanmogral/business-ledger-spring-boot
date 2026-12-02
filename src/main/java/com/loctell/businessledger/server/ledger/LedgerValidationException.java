package com.loctell.businessledger.server.ledger;

public class LedgerValidationException extends RuntimeException {

    private LedgerValidationException(String message) {
        super(message);
    }

    public static LedgerValidationException badRequest(String message) {
        return new LedgerValidationException(message);
    }
}