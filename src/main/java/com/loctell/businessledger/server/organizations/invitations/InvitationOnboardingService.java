package com.loctell.businessledger.server.organizations.invitations;

import com.loctell.businessledger.server.identity.domain.CeremonyType;
import com.loctell.businessledger.server.identity.persistence.WebAuthnChallengeRepository;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnChallengeConsumptionService;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.organizations.invitations.domain.OrganizationInvitation;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

@Service
public class InvitationOnboardingService {

    private final OrganizationInvitationService invitationService;
    private final WebAuthnPasskeyService webAuthnPasskeyService;
    private final WebAuthnChallengeConsumptionService challengeConsumptionService;
    private final WebAuthnChallengeRepository challengeRepository;
    private final InvitationAcceptanceService acceptanceService;

    public InvitationOnboardingService(
            OrganizationInvitationService invitationService,
            WebAuthnPasskeyService webAuthnPasskeyService,
            WebAuthnChallengeConsumptionService challengeConsumptionService,
            WebAuthnChallengeRepository challengeRepository,
            InvitationAcceptanceService acceptanceService) {
        this.invitationService = invitationService;
        this.webAuthnPasskeyService = webAuthnPasskeyService;
        this.challengeConsumptionService = challengeConsumptionService;
        this.challengeRepository = challengeRepository;
        this.acceptanceService = acceptanceService;
    }

    public Map<String, Object> beginOnboarding(String rawToken, String originHeader, String label) {
        OrganizationInvitation invitation = invitationService.requireUsableByRawToken(rawToken);
        return webAuthnPasskeyService.beginInvitationRegistration(invitation, originHeader, label);
    }

    public SessionTokenService.SessionTokens finishOnboarding(
            String rawToken, UUID challengeId, WebAuthnPasskeyService.RegistrationVerifyRequest attestation) {
        OrganizationInvitation invitation = invitationService.requireUsableByRawToken(rawToken);
        var consumed = challengeConsumptionService.consumeCommitted(challengeId, CeremonyType.INVITATION_REGISTRATION);
        if (consumed.invitationId() == null || !consumed.invitationId().equals(invitation.id())) {
            throw InvitationException.failed();
        }
        var challenge = challengeRepository.findById(challengeId).orElseThrow(InvitationException::failed);
        WebAuthnPasskeyService.ValidatedInvitationRegistration validated =
                webAuthnPasskeyService.validateInvitationRegistrationAttestation(challenge, attestation);
        if (!validated.invitationId().equals(invitation.id())) {
            throw InvitationException.failed();
        }
        return acceptanceService.acceptAndIssueSession(invitation, validated.artifacts());
    }
}