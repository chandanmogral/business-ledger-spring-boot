package com.loctell.businessledger.server.organizations.invitations.delivery;

/** Delivery worker retryable failure; message is safe for outbox {@code last_error} and logs. */
public final class InvitationDeliveryDecryptionException extends RuntimeException {

    public static final String RETRYABLE_MESSAGE = "invitation delivery decryption unavailable";

    private InvitationDeliveryDecryptionException() {
        super(RETRYABLE_MESSAGE);
    }

    public static InvitationDeliveryDecryptionException missingKey() {
        return new InvitationDeliveryDecryptionException();
    }
}