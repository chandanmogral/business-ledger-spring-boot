package com.loctell.businessledger.server.organizations.invitations;

import com.loctell.businessledger.server.notification.NotificationOutboxProcessor;
import com.loctell.businessledger.server.shared.config.InvitationProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class InvitationOutboxDispatchListener {

    private final NotificationOutboxProcessor outboxProcessor;
    private final InvitationProperties invitationProperties;

    public InvitationOutboxDispatchListener(
            NotificationOutboxProcessor outboxProcessor, InvitationProperties invitationProperties) {
        this.outboxProcessor = outboxProcessor;
        this.invitationProperties = invitationProperties;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onInvitationOutboxReady(OrganizationInvitationService.InvitationOutboxReadyEvent event) {
        if (!invitationProperties.delivery().autoDispatchAfterCommit()) {
            return;
        }
        outboxProcessor.processSingleMessage();
    }
}