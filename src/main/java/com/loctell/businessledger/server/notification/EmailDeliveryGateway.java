package com.loctell.businessledger.server.notification;

/** Vendor-neutral invitation email delivery boundary. */
public interface EmailDeliveryGateway {

    EmailDeliveryResult deliverInvitation(InvitationEmailDeliveryRequest request);
}