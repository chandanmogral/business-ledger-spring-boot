package com.loctell.businessledger.server.business.idempotency;

public enum AdminWriteOperation {
    CREATE_BUSINESS,
    CREATE_LEDGER,
    CREATE_INVITATION,
    PROVISION_USER,
    REPLACE_LEDGER_ACCESS
}
