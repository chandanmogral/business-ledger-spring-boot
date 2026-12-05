package com.loctell.businessledger.server.organizations.invitations;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.invitations.domain.OrganizationInvitation;
import com.loctell.businessledger.server.organizations.invitations.persistence.OrganizationInvitationRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliveryCipher;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliveryKeyMaterial;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliverySecretRepository;
import com.loctell.businessledger.server.shared.config.InvitationProperties;
import com.loctell.businessledger.server.shared.security.TokenHashing;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class OrganizationInvitationService {

    public static final String INVITATION_TOKEN_HEADER = "X-Invitation-Token";

    private final AuthorizationService authorizationService;
    private final OrganizationInvitationRepository invitationRepository;
    private final OrganizationRepository organizationRepository;
    private final NotificationOutboxRepository outboxRepository;
    private final InvitationProperties invitationProperties;
    private final AuditEventRepository auditEventRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final InvitationDeliveryCipher deliveryCipher;
    private final InvitationDeliverySecretRepository deliverySecretRepository;
    private final InvitationDeliveryKeyMaterial deliveryKeyMaterial;

    public OrganizationInvitationService(
            AuthorizationService authorizationService,
            OrganizationInvitationRepository invitationRepository,
            OrganizationRepository organizationRepository,
            NotificationOutboxRepository outboxRepository,
            InvitationProperties invitationProperties,
            AuditEventRepository auditEventRepository,
            ApplicationEventPublisher eventPublisher,
            InvitationDeliveryCipher deliveryCipher,
            InvitationDeliverySecretRepository deliverySecretRepository,
            InvitationDeliveryKeyMaterial deliveryKeyMaterial) {
        this.authorizationService = authorizationService;
        this.invitationRepository = invitationRepository;
        this.organizationRepository = organizationRepository;
        this.outboxRepository = outboxRepository;
        this.invitationProperties = invitationProperties;
        this.auditEventRepository = auditEventRepository;
        this.eventPublisher = eventPublisher;
        this.deliveryCipher = deliveryCipher;
        this.deliverySecretRepository = deliverySecretRepository;
        this.deliveryKeyMaterial = deliveryKeyMaterial;
    }

    @Transactional
    public CreatedInvitation createInvitation(
            UUID callerId, UUID organizationId, String inviteeEmail, String displayName, OrgRole proposedRole) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        ensureAssignableRole(proposedRole);
        var org = organizationRepository
                .findById(organizationId)
                .orElseThrow(InvitationException::failed);
        if (org.status() != OrganizationStatus.ACTIVE) {
            throw InvitationException.failed();
        }
        if (!deliveryKeyMaterial.isConfigured()) {
            throw InvitationException.failed();
        }
        String rawToken = TokenHashing.newOpaqueToken();
        Instant expiresAt = Instant.now().plus(invitationProperties.defaultTtl());
        OrganizationInvitation invitation = invitationRepository.insert(
                organizationId,
                inviteeEmail,
                displayName,
                proposedRole,
                callerId,
                TokenHashing.hashToken(rawToken),
                expiresAt);
        for (UUID supersededId :
                invitationRepository.revokeOtherPendingForEmail(
                        organizationId, invitation.inviteeEmail(), invitation.id(), Instant.now())) {
            deliverySecretRepository.deleteByInvitationId(supersededId);
            outboxRepository.cancelPendingInvitation(supersededId, "superseded by new invitation");
        }
        String keyId = deliveryKeyMaterial.activeKeyId();
        deliverySecretRepository.insert(invitation.id(), keyId, deliveryCipher.encrypt(rawToken));
        outboxRepository.enqueueInvitationCreated(invitation.id(), invitation.inviteeEmail(), org.name());
        auditEventRepository.record(
                callerId,
                organizationId,
                "ORG_INVITATION_CREATED",
                "organization_invitation",
                invitation.id().toString(),
                null);
        eventPublisher.publishEvent(new InvitationOutboxReadyEvent());
        return new CreatedInvitation(invitation, rawToken);
    }

    public List<InvitationListItem> listPending(UUID callerId, UUID organizationId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        return invitationRepository.listPendingByOrganization(organizationId).stream()
                .map(inv -> new InvitationListItem(
                        inv.id(),
                        inv.inviteeEmail(),
                        inv.inviteeDisplayName(),
                        inv.proposedOrgRole(),
                        inv.expiresAt(),
                        inv.createdAt(),
                        outboxRepository
                                .findInvitationDeliveryStatus(inv.id())
                                .orElse("PENDING")))
                .toList();
    }

    @Transactional
    public void revoke(UUID callerId, UUID organizationId, UUID invitationId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        int updated = invitationRepository.revokePending(invitationId, organizationId, callerId, Instant.now());
        if (updated != 1) {
            throw InvitationException.failed();
        }
        deliverySecretRepository.deleteByInvitationId(invitationId);
        outboxRepository.cancelPendingInvitation(invitationId, "invitation revoked");
        auditEventRepository.record(
                callerId, organizationId, "ORG_INVITATION_REVOKED", "organization_invitation", invitationId.toString(), null);
    }

    public OrganizationInvitation requireUsableByRawToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw InvitationException.failed();
        }
        OrganizationInvitation invitation = invitationRepository
                .findByTokenHash(TokenHashing.hashToken(rawToken.trim()))
                .orElseThrow(InvitationException::failed);
        if (!invitation.isUsable()) {
            throw InvitationException.failed();
        }
        var org = organizationRepository
                .findById(invitation.organizationId())
                .orElseThrow(InvitationException::failed);
        if (org.status() != OrganizationStatus.ACTIVE) {
            throw InvitationException.failed();
        }
        return invitation;
    }

    private static void ensureAssignableRole(OrgRole proposedRole) {
        if (proposedRole != OrgRole.MEMBER && proposedRole != OrgRole.ORG_ADMIN) {
            throw InvitationException.failed();
        }
    }

    public record CreatedInvitation(OrganizationInvitation invitation, String invitationToken) {}

    public record InvitationListItem(
            UUID id,
            String inviteeEmail,
            String inviteeDisplayName,
            OrgRole proposedRole,
            java.time.Instant expiresAt,
            java.time.Instant createdAt,
            String deliveryStatus) {}

    public static final class InvitationOutboxReadyEvent {}
}