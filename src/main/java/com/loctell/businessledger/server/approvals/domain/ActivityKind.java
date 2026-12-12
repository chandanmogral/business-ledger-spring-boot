package com.loctell.businessledger.server.approvals.domain;

/** One step in a submission's timeline (V31 {@code ledger_entry_submission_activity}). */
public enum ActivityKind {
    SUBMITTED,
    REVIEWED,
    CHANGES_REQUESTED,
    RESUBMITTED,
    APPROVED,
    REJECTED,
    WITHDRAWN
}
