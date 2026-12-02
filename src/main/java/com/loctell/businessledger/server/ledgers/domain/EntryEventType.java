package com.loctell.businessledger.server.ledgers.domain;

import java.util.EnumSet;
import java.util.Set;

public enum EntryEventType {
    OPENING,
    INVOICE,
    RECEIPT,
    CREDIT_NOTE,
    BILL,
    PAYMENT,
    DEBIT_NOTE,
    TRANSFER_OUT,
    TRANSFER_IN;

    private static final Set<EntryEventType> RECEIVABLE_EVENTS =
            EnumSet.of(OPENING, INVOICE, RECEIPT, CREDIT_NOTE, TRANSFER_OUT, TRANSFER_IN);
    private static final Set<EntryEventType> PAYABLE_EVENTS =
            EnumSet.of(OPENING, BILL, PAYMENT, DEBIT_NOTE, TRANSFER_OUT, TRANSFER_IN);

    public boolean allowedFor(LedgerDirection direction) {
        return switch (direction) {
            case RECEIVABLE -> RECEIVABLE_EVENTS.contains(this);
            case PAYABLE -> PAYABLE_EVENTS.contains(this);
        };
    }
}