package com.loctell.businessledger.server.notification.push;

/** What happened to one push. */
public enum PushResult {
    /** Handed to Firebase. */
    DELIVERED,
    /** The token is no longer valid (app uninstalled, token rotated): stop pushing to this device. */
    INVALID_TOKEN,
    /** Refused for a reason retrying will not fix; the device stays registered. */
    REJECTED,
    /** A passing problem (network, rate limit, Firebase down): try again later. */
    RETRY,
    /** Push is not configured on this server. */
    UNAVAILABLE
}
