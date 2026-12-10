package com.loctell.businessledger.server.ledger.idempotency;

public enum JournalWriteOperation {
    CREATE_DRAFT,
    REVERSE,
    POST_EVENT,
    TRANSFER,
    REVERSE_TRANSFER
}