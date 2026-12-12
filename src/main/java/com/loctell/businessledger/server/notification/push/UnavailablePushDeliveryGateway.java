package com.loctell.businessledger.server.notification.push;

/** Push is switched off on this server: nothing is queued and nothing reports success. */
public class UnavailablePushDeliveryGateway implements PushDeliveryGateway {

    @Override
    public boolean isConfigured() {
        return false;
    }

    @Override
    public PushResult send(PushMessage message) {
        return PushResult.UNAVAILABLE;
    }
}
