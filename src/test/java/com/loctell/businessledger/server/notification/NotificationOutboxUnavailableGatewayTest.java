package com.loctell.businessledger.server.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationAcceptUrlBuilder;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliveryCipher;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliverySecretRepository;
import com.loctell.businessledger.server.organizations.invitations.persistence.OrganizationInvitationRepository;
import com.loctell.businessledger.server.shared.config.InvitationProperties;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationOutboxUnavailableGatewayTest {

  @Test
  void unavailableGatewayLeavesMessageRetryableNotSent() {
    var outbox = mock(NotificationOutboxRepository.class);
    var invitations = mock(OrganizationInvitationRepository.class);
    var secrets = mock(InvitationDeliverySecretRepository.class);
    var cipher = mock(InvitationDeliveryCipher.class);
    var urlBuilder = mock(InvitationAcceptUrlBuilder.class);
    var txManager = mock(PlatformTransactionManager.class);
    when(txManager.getTransaction(any())).thenReturn(null);

    var props =
        new InvitationProperties(
            168L,
            new InvitationProperties.Delivery(
                    "http://example/invite", "dGVzdA==", "kid", null, null, 60L, false));

    UUID invitationId = UUID.randomUUID();
    UUID outboxId = UUID.randomUUID();
    when(outbox.claimNextPending())
        .thenReturn(
            Optional.of(
                new NotificationOutboxRepository.OutboxRow(
                    outboxId,
                    "INVITATION_CREATED",
                    "{\"invitationId\":\""
                            + invitationId
                            + "\",\"inviteeEmail\":\"a@b.com\",\"organizationName\":\"Org\"}",
                    "PROCESSING",
                    1,
                    Instant.now(),
                    null)));
    when(invitations.findById(invitationId))
        .thenReturn(
                Optional.of(
                        new com.loctell.businessledger.server.organizations.invitations.domain
                                .OrganizationInvitation(
                                invitationId,
                                UUID.randomUUID(),
                                "a@b.com",
                                "A",
                                com.loctell.businessledger.server.organizations.domain.OrgRole.MEMBER,
                                UUID.randomUUID(),
                                new byte[] {1},
                                com.loctell.businessledger.server.organizations.invitations.domain
                                        .InvitationStatus.PENDING,
                                Instant.now().plusSeconds(3600),
                                null,
                                null,
                                null,
                                null,
                                Instant.now(),
                                Instant.now())));
    when(secrets.findByInvitationId(invitationId))
        .thenReturn(
            Optional.of(
                new InvitationDeliverySecretRepository.DeliverySecretRow(
                    invitationId, "kid", new byte[] {1, 2})));
    when(cipher.decrypt(any(), any())).thenReturn("opaque-token-value");
    when(urlBuilder.build(any())).thenReturn("http://example/invite?t=opaque");

    var processor =
        new NotificationOutboxProcessor(
            outbox,
            invitations,
            secrets,
            org.mockito.Mockito.mock(
                    com.loctell.businessledger.server.organizations.invitations.delivery
                            .InvitationIdempotencyReplayRepository.class),
            cipher,
            urlBuilder,
            new UnavailableEmailDeliveryGateway(),
            new ObjectMapper(),
            props,
            txManager);
    new TransactionTemplate(txManager).executeWithoutResult(status -> processor.processSingleMessage());

    verify(outbox, never()).markSent(outboxId);
    verify(outbox).markFailed(outboxId, "email delivery unavailable");
  }
}