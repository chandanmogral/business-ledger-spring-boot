package com.loctell.businessledger.server.approvals.domain;

/** Who approves at the business level. */
public enum ApproverSource {
    /** The active business admins of the entry's business. */
    BUSINESS_ADMINS,
    /** People named for one business (business override only). */
    CUSTOM,
    /** No business level; an organization admin must approve. */
    NONE
}
