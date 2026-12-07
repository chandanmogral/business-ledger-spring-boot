package com.loctell.businessledger.server.notification;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationAcceptUrlBuilder;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliveryCipher;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliveryDecryptionException;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliverySecretRepository;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationIdempotencyReplayRepository;
import com.loctell.businessledger.server.organizations.invitations.domain.InvitationStatus;
import com.loctell.businessledger.server.organizations.invitations.domain.OrganizationInvitation;
import com.loctell.businessledger.server.organizations.invitations.persistence.OrganizationInvitationRepository;
import com.loctell.businessledger.server.shared.config.InvitationProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.UUID;

/**
 * Durable outbox worker: short DB transactions; provider call happens outside any DB transaction.
 */
@Component
public class NotificationOutboxProcessor {

    private final NotificationOutboxRepository outboxRepository;
    private final OrganizationInvitationRepository invitationRepository;
    private final InvitationDeliverySecretRepository secretRepository;
    private final InvitationIdempotencyReplayRepository replayRepository;
    private final InvitationDeliveryCipher cipher;
    private final InvitationAcceptUrlBuilder acceptUrlBuilder;
    private final EmailDeliveryGateway emailDeliveryGateway;
    private final ObjectMapper objectMapper;
    private final InvitationProperties invitationProperties;
    private final TransactionTemplate txTemplate;

    public NotificationOutboxProcessor(
            NotificationOutboxRepository outboxRepository,
            OrganizationInvitationRepository invitationRepository,
            InvitationDeliverySecretRepository secretRepository,
            InvitationIdempotencyReplayRepository replayRepository,
            InvitationDeliveryCipher cipher,
            InvitationAcceptUrlBuilder acceptUrlBuilder,
            EmailDeliveryGateway emailDeliveryGateway,
            ObjectMapper objectMapper,
            InvitationProperties invitationProperties,
            PlatformTransactionManager transactionManager) {
        this.outboxRepository = outboxRepository;
        this.invitationRepository = invitationRepository;
        this.secretRepository = secretRepository;
        this.replayRepository = replayRepository;
        this.cipher = cipher;
        this.acceptUrlBuilder = acceptUrlBuilder;
        this.emailDeliveryGateway = emailDeliveryGateway;
        this.objectMapper = objectMapper;
        this.invitationProperties = invitationProperties;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    public void processSingleMessage() {
        txTemplate.executeWithoutResult(
                status -> outboxRepository.recoverStaleProcessing(invitationProperties.delivery().processingLeaseSeconds()));
        NotificationOutboxRepository.OutboxRow row =
                txTemplate.execute(status -> outboxRepository.claimNextPending().orElse(null));
        if (row == null) {
            return;
        }
        DeliveryPlan plan = buildDeliveryPlan(row);
        EmailDeliveryResult result =
                emailDeliveryGateway.deliverInvitation(
                        new InvitationEmailDeliveryRequest(plan.invitationId(), plan.recipientEmail(), plan.acceptUrl()));
        txTemplate.executeWithoutResult(status -> finalizeDelivery(row.id(), plan, result));
    }

    private DeliveryPlan buildDeliveryPlan(NotificationOutboxRepository.OutboxRow row) {
        try {
            if (!"INVITATION_CREATED".equals(row.messageType())) {
                return DeliveryPlan.skip(row.id());
            }
            Map<String, String> payload = objectMapper.readValue(row.payloadJson(), new TypeReference<>() {});
            UUID invitationId = UUID.fromString(payload.get("invitationId"));
            OrganizationInvitation invitation =
                    invitationRepository.findById(invitationId).orElse(null);
            if (invitation == null || invitation.status() != InvitationStatus.PENDING || !invitation.isUsable()) {
                return DeliveryPlan.terminal(invitationId, row.id(), "invitation not deliverable");
            }
            var secret = secretRepository
                    .findByInvitationId(invitationId)
                    .orElseThrow(() -> new IllegalStateException("delivery secret missing"));
            String rawToken = cipher.decrypt(secret.ciphertext(), secret.keyId());
            String acceptUrl = acceptUrlBuilder.build(rawToken);
            return DeliveryPlan.deliver(row.id(), invitationId, payload.get("inviteeEmail"), acceptUrl);
        } catch (InvitationDeliveryDecryptionException e) {
            return DeliveryPlan.failure(row.id(), InvitationDeliveryDecryptionException.RETRYABLE_MESSAGE);
        } catch (Exception e) {
            return DeliveryPlan.failure(row.id(), "delivery preparation failed");
        }
    }

    private void finalizeDelivery(UUID outboxId, DeliveryPlan plan, EmailDeliveryResult result) {
        if (plan.terminal()) {
            if (plan.invitationId() != null) {
                secretRepository.deleteByInvitationId(plan.invitationId());
                replayRepository.deleteByInvitationId(plan.invitationId());
            }
            outboxRepository.markCancelled(outboxId, plan.terminalReason());
            return;
        }
        if (plan.failure()) {
            outboxRepository.markFailed(outboxId, plan.error());
            return;
        }
        if (result == EmailDeliveryResult.DELIVERED) {
            secretRepository.deleteByInvitationId(plan.invitationId());
            outboxRepository.markSent(outboxId);
            return;
        }
        if (result == EmailDeliveryResult.UNAVAILABLE) {
            outboxRepository.markFailed(outboxId, "email delivery unavailable");
            return;
        }
        outboxRepository.markFailed(outboxId, "transient email delivery failure");
    }

    private record DeliveryPlan(
            UUID outboxId,
            UUID invitationId,
            String recipientEmail,
            String acceptUrl,
            boolean terminal,
            String terminalReason,
            boolean failure,
            String error) {

        static DeliveryPlan deliver(UUID outboxId, UUID invitationId, String email, String acceptUrl) {
            return new DeliveryPlan(outboxId, invitationId, email, acceptUrl, false, null, false, null);
        }

        static DeliveryPlan terminal(UUID invitationId, UUID outboxId, String reason) {
            return new DeliveryPlan(outboxId, invitationId, null, null, true, reason, false, null);
        }

        static DeliveryPlan failure(UUID outboxId, String error) {
            return new DeliveryPlan(outboxId, null, null, null, false, null, true, error);
        }

        static DeliveryPlan skip(UUID outboxId) {
            return new DeliveryPlan(outboxId, null, null, null, true, "unsupported message", false, null);
        }

        public boolean terminal() {
            return terminal;
        }

        public boolean failure() {
            return failure;
        }
    }
}