package com.loctell.businessledger.server.notification;

import java.util.UUID;

/** Delivery request; link must be built by the processor and never logged. */
public record InvitationEmailDeliveryRequest(UUID invitationId, String recipientEmail, String invitationAcceptUrl) {}