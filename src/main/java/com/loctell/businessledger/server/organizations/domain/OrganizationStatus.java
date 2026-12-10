package com.loctell.businessledger.server.organizations.domain;

/**
 * Tenant access is granted only to {@link #ACTIVE} organizations. {@link #SUSPENDED} is reversible by a platform
 * admin. {@link #PERMANENTLY_BLOCKED} is one-way: the service refuses every transition out of it and a database
 * trigger (V25) rejects any UPDATE that would change it.
 */
public enum OrganizationStatus {
    ACTIVE,
    SUSPENDED,
    PERMANENTLY_BLOCKED
}
