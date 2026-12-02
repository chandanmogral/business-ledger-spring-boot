package com.loctell.businessledger.server.notification;

/** Truthful delivery outcome for outbox state transitions. */
public enum EmailDeliveryResult {
    DELIVERED,
    UNAVAILABLE,
    TRANSIENT_FAILURE
}