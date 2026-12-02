package com.loctell.businessledger.server.notification;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Test/local delivery recorder. Confirms a URL was handed to the gateway without logging the token.
 */
@Component
@Profile({"local", "test"})
public class RecordingEmailDeliveryGateway implements EmailDeliveryGateway {

    private final AtomicReference<InvitationEmailDeliveryRequest> lastRequest = new AtomicReference<>();

    @Override
    public EmailDeliveryResult deliverInvitation(InvitationEmailDeliveryRequest request) {
        lastRequest.set(request);
        return EmailDeliveryResult.DELIVERED;
    }

    public Optional<InvitationEmailDeliveryRequest> lastRequest() {
        return Optional.ofNullable(lastRequest.get());
    }

    public void reset() {
        lastRequest.set(null);
    }
}