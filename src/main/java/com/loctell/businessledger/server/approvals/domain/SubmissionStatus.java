package com.loctell.businessledger.server.approvals.domain;

public enum SubmissionStatus {
    PENDING,
    /** An approver sent it back with a comment; the submitter edits and resends it, or withdraws it. */
    CHANGES_REQUESTED,
    APPROVED,
    REJECTED,
    WITHDRAWN
}
