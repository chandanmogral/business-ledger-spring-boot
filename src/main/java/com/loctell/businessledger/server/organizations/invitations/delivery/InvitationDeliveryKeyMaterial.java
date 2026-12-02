package com.loctell.businessledger.server.organizations.invitations.delivery;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;

@Component
public class InvitationDeliveryKeyMaterial {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final InvitationDeliveryKeyRing keyRing;

    public InvitationDeliveryKeyMaterial(InvitationDeliveryKeyRing keyRing) {
        this.keyRing = keyRing;
    }

    public String activeKeyId() {
        return keyRing.activeKeyId();
    }

    /** @deprecated use {@link #activeKeyId()}; retained for callers migrating from single-key id. */
    public String keyId() {
        return activeKeyId();
    }

    public boolean isConfigured() {
        return keyRing.isConfigured();
    }

    public byte[] newIv() {
        byte[] iv = new byte[12];
        RANDOM.nextBytes(iv);
        return iv;
    }

    public InvitationDeliveryKeyRing keyRing() {
        return keyRing;
    }
}