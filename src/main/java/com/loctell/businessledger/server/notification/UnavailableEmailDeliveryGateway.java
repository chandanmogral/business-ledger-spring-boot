package com.loctell.businessledger.server.notification;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Production default when no email provider is integrated — never reports success. */
@Component
@Profile("!local & !test")
public class UnavailableEmailDeliveryGateway implements EmailDeliveryGateway {

    @Override
    public EmailDeliveryResult deliverInvitation(InvitationEmailDeliveryRequest request) {
        return EmailDeliveryResult.UNAVAILABLE;
    }
}