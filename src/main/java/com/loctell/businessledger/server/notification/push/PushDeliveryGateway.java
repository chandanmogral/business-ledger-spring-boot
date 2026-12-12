package com.loctell.businessledger.server.notification.push;

/** Sends pushes to devices. Called outside any database transaction. */
public interface PushDeliveryGateway {

    /** Whether pushes can be sent at all. When false, nothing is queued. */
    boolean isConfigured();

    PushResult send(PushMessage message);
}
