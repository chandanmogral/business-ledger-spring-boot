package com.loctell.businessledger.server.organizations.invitations;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.PasskeyCredentialRepository;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.invitations.domain.OrganizationInvitation;
import com.loctell.businessledger.server.notification.NotificationService;
import com.loctell.businessledger.server.notification.domain.NotificationType;
import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliverySecretRepository;
import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationIdempotencyReplayRepository;
import com.loctell.businessledger.server.organizations.invitations.persistence.OrganizationInvitationRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class InvitationAcceptanceService {

    private final OrganizationInvitationRepository invitationRepository;
    private final AppUserRepository appUserRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final PasskeyCredentialRepository passkeyCredentialRepository;
    private final SessionTokenService sessionTokenService;
    private final AuditEventRepository auditEventRepository;
    private final InvitationDeliverySecretRepository deliverySecretRepository;
    private final InvitationIdempotencyReplayRepository replayRepository;
    private final NotificationOutboxRepository outboxRepository;
    private final NotificationService notificationService;

    public InvitationAcceptanceService(
            OrganizationInvitationRepository invitationRepository,
            AppUserRepository appUserRepository,
            OrganizationMembershipRepository membershipRepository,
            PasskeyCredentialRepository passkeyCredentialRepository,
            SessionTokenService sessionTokenService,
            AuditEventRepository auditEventRepository,
            InvitationDeliverySecretRepository deliverySecretRepository,
            InvitationIdempotencyReplayRepository replayRepository,
            NotificationOutboxRepository outboxRepository,
            NotificationService notificationService) {
        this.invitationRepository = invitationRepository;
        this.appUserRepository = appUserRepository;
        this.membershipRepository = membershipRepository;
        this.passkeyCredentialRepository = passkeyCredentialRepository;
        this.sessionTokenService = sessionTokenService;
        this.auditEventRepository = auditEventRepository;
        this.deliverySecretRepository = deliverySecretRepository;
        this.replayRepository = replayRepository;
        this.outboxRepository = outboxRepository;
        this.notificationService = notificationService;
    }

    @Transactional
    public SessionTokenService.SessionTokens acceptAndIssueSession(
            OrganizationInvitation invitation, WebAuthnPasskeyService.RegistrationArtifacts artifacts) {
        OrganizationInvitation locked = invitationRepository
                .findByIdForUpdate(invitation.id())
                .orElseThrow(InvitationException::failed);
        if (!locked.isUsable()) {
            throw InvitationException.failed();
        }
        var existingUser = appUserRepository.findByLoginEmailNormalized(locked.inviteeEmail());
        UUID userId;
        if (existingUser.isPresent()) {
            userId = existingUser.get().id();
            if (existingUser.get().status() != UserStatus.ACTIVE) {
                throw InvitationException.failed();
            }
            if (membershipRepository
                    .findActiveMembership(locked.organizationId(), userId)
                    .isPresent()) {
                throw InvitationException.failed();
            }
        } else {
            var created =
                    appUserRepository.insert(locked.inviteeEmail(), locked.inviteeDisplayName(), UserStatus.ACTIVE);
            userId = created.id();
        }
        passkeyCredentialRepository.insert(
                userId,
                artifacts.credentialId(),
                artifacts.publicKeyCose(),
                artifacts.signatureCount(),
                artifacts.label(),
                artifacts.transports());
        try {
            membershipRepository.insert(
                    locked.organizationId(), userId, locked.proposedOrgRole(), MembershipStatus.ACTIVE);
        } catch (DataIntegrityViolationException ex) {
            // The existing account's username is already used by another member of this organization (V27).
            throw InvitationException.failed();
        }
        if (invitationRepository.acceptPending(locked.id(), userId, Instant.now()).isEmpty()) {
            throw InvitationException.failed();
        }
        auditEventRepository.record(
                userId,
                locked.organizationId(),
                "ORG_INVITATION_ACCEPTED",
                "organization_invitation",
                locked.id().toString(),
                null);
        auditEventRepository.record(userId, null, "PASSKEY_REGISTERED", "app_user", userId.toString(), null);
        String joinedName = appUserRepository.findById(userId).map(user -> user.displayName()).orElse(null);
        notificationService.publishToOrganizationAdmins(
                locked.organizationId(),
                userId,
                NotificationType.MEMBER_JOINED,
                new NotificationRepository.Content(
                        (joinedName == null || joinedName.isBlank() ? "Someone" : joinedName) + " joined the organization",
                        "Accepted an invitation as " + (locked.proposedOrgRole().name().equals("ORG_ADMIN")
                                ? "organization admin"
                                : "member"),
                        "/admin",
                        null,
                        userId));
        deliverySecretRepository.deleteByInvitationId(locked.id());
        replayRepository.deleteByInvitationId(locked.id());
        outboxRepository.cancelPendingInvitation(locked.id(), "invitation accepted");
        return sessionTokenService.issueForUser(userId);
    }
}