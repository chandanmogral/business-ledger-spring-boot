package com.loctell.businessledger.server.ledger.idempotency;

public class IdempotencyConflictException extends RuntimeException {

    public IdempotencyConflictException() {
        super("Idempotency key conflict");
    }
}