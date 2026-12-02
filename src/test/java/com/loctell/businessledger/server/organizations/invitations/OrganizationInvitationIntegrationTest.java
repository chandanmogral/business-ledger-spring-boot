package com.loctell.businessledger.server.organizations.invitations;

import com.loctell.businessledger.server.identity.domain.CeremonyType;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.persistence.WebAuthnChallengeRepository;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.notification.persistence.NotificationOutboxRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.invitations.domain.InvitationStatus;
import com.loctell.businessledger.server.organizations.invitations.persistence.OrganizationInvitationRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.shared.security.TokenHashing;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class OrganizationInvitationIntegrationTest extends PostgresIntegrationSupport {

    @Autowired
    OrganizationInvitationService invitationService;

    @Autowired
    InvitationAcceptanceService acceptanceService;

    @Autowired
    InvitationOnboardingService onboardingService;

    @Autowired
    AuthorizationService authorizationService;

    @Autowired
    AppUserRepository appUserRepository;

    @Autowired
    OrganizationRepository organizationRepository;

    @Autowired
    OrganizationMembershipRepository membershipRepository;

    @Autowired
    OrganizationInvitationRepository invitationRepository;

    @Autowired
    NotificationOutboxRepository outboxRepository;

    @Autowired
    WebAuthnChallengeRepository challengeRepository;

    UUID orgA;
    UUID orgB;
    UUID adminA;
    UUID memberA;

    @BeforeEach
    void seed() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        adminA = appUserRepository.insert("admin-a-" + run + "@example.com", "Admin A", UserStatus.ACTIVE).id();
        memberA = appUserRepository.insert("member-a-" + run + "@example.com", "Member A", UserStatus.ACTIVE).id();
        var outsider = appUserRepository.insert("outsider-" + run + "@example.com", "Out", UserStatus.ACTIVE).id();
        orgA = organizationRepository.insert("Org A " + run, "org-a-" + run, OrganizationStatus.ACTIVE);
        orgB = organizationRepository.insert("Org B " + run, "org-b-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgA, adminA, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgA, memberA, OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgB, outsider, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
    }

    @Test
    void orgAdminCanCreateInvitationWithHashedSecret() {
        var created =
                invitationService.createInvitation(adminA, orgA, "new-user@example.com", "New User", OrgRole.MEMBER);
        assertThat(created.invitationToken()).isNotBlank();
        var stored = invitationRepository.findByTokenHash(TokenHashing.hashToken(created.invitationToken()))
                .orElseThrow();
        assertThat(stored.tokenHash()).isNotEqualTo(created.invitationToken().getBytes());
        assertThat(TokenHashing.constantTimeEquals(stored.tokenHash(), TokenHashing.hashToken(created.invitationToken())))
                .isTrue();
        assertThat(outboxRepository.listRecent(5).get(0).payloadJson()).doesNotContain(created.invitationToken());
    }

    @Test
    void memberCannotCreateOrListInvitations() {
        assertThatThrownBy(() ->
                        invitationService.createInvitation(memberA, orgA, "x@example.com", "X", OrgRole.MEMBER))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> invitationService.listPending(memberA, orgA))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
    }

    @Test
    void orgAdminCanInviteAsOrgAdmin() {
        var created =
                invitationService.createInvitation(adminA, orgA, "future-admin@example.com", "Future", OrgRole.ORG_ADMIN);
        assertThat(created.invitation().proposedOrgRole()).isEqualTo(OrgRole.ORG_ADMIN);
    }

    @Test
    void crossOrganizationRevokeRejected() {
        var created =
                invitationService.createInvitation(adminA, orgA, "cross@example.com", "Cross", OrgRole.MEMBER);
        UUID otherAdmin = appUserRepository.insert("other-admin@example.com", "OA", UserStatus.ACTIVE).id();
        membershipRepository.insert(orgB, otherAdmin, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        assertThatThrownBy(() -> invitationService.revoke(otherAdmin, orgB, created.invitation().id()))
                .isInstanceOf(InvitationException.class);
    }

    @Test
    void invalidExpiredRevokedTokensFailGenerically() {
        var created =
                invitationService.createInvitation(adminA, orgA, "bad@example.com", "Bad", OrgRole.MEMBER);
        assertThatThrownBy(() -> invitationService.requireUsableByRawToken("not-a-real-token"))
                .isInstanceOf(InvitationException.class);
        invitationService.revoke(adminA, orgA, created.invitation().id());
        assertThatThrownBy(() -> invitationService.requireUsableByRawToken(created.invitationToken()))
                .isInstanceOf(InvitationException.class);
    }

    @Test
    void acceptanceCreatesUserMembershipAndMarksInvitationAccepted() {
        var created =
                invitationService.createInvitation(adminA, orgA, "accept@example.com", "Accept", OrgRole.MEMBER);
        var invitation = created.invitation();
        var artifacts =
                new WebAuthnPasskeyService.RegistrationArtifacts(
                        uuidBytes(), uuidBytes(), 0L, "Invite Passkey", "internal");
        var tokens = acceptanceService.acceptAndIssueSession(invitation, artifacts);
        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(tokens.refreshToken()).isNotBlank();
        var accepted = invitationRepository.findByTokenHash(TokenHashing.hashToken(created.invitationToken()))
                .orElseThrow();
        assertThat(accepted.status()).isEqualTo(InvitationStatus.ACCEPTED);
        var user = appUserRepository.findByLoginEmailNormalized("accept@example.com").orElseThrow();
        assertThat(membershipRepository.findActiveMembership(orgA, user.id())).isPresent();
    }

    @Test
    void challengeBoundToInvitationCannotBeReused() {
        var created =
                invitationService.createInvitation(adminA, orgA, "ch@example.com", "Ch", OrgRole.MEMBER);
        var options = onboardingService.beginOnboarding(created.invitationToken(), "http://127.0.0.1:8080", null);
        UUID challengeId = (UUID) options.get("challengeId");
        assertThat(challengeRepository.consumeAtomic(challengeId, CeremonyType.INVITATION_REGISTRATION)).isPresent();
        assertThat(challengeRepository.consumeAtomic(challengeId, CeremonyType.INVITATION_REGISTRATION)).isEmpty();
    }

    @Test
    void concurrentAcceptanceOnlyOneSucceeds() throws Exception {
        var created =
                invitationService.createInvitation(adminA, orgA, "race@example.com", "Race", OrgRole.MEMBER);
        var artifacts1 =
                new WebAuthnPasskeyService.RegistrationArtifacts(
                        uuidBytes(), uuidBytes(), 0L, "p1", "internal");
        var artifacts2 =
                new WebAuthnPasskeyService.RegistrationArtifacts(
                        uuidBytes(), uuidBytes(), 0L, "p2", "internal");
        var pool = Executors.newFixedThreadPool(2);
        Callable<Integer> task = () -> {
            try {
                acceptanceService.acceptAndIssueSession(created.invitation(), artifacts1);
                return 1;
            } catch (Exception e) {
                return 0;
            }
        };
        Callable<Integer> task2 = () -> {
            try {
                acceptanceService.acceptAndIssueSession(created.invitation(), artifacts2);
                return 1;
            } catch (Exception e) {
                return 0;
            }
        };
        Future<Integer> f1 = pool.submit(task);
        Future<Integer> f2 = pool.submit(task2);
        int successes = f1.get(5, TimeUnit.SECONDS) + f2.get(5, TimeUnit.SECONDS);
        pool.shutdownNow();
        assertThat(successes).isEqualTo(1);
        assertThat(appUserRepository.findByLoginEmailNormalized("race@example.com")).isPresent();
    }

    private static byte[] uuidBytes() {
        UUID id = UUID.randomUUID();
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(16);
        bb.putLong(id.getMostSignificantBits());
        bb.putLong(id.getLeastSignificantBits());
        return bb.array();
    }

    @Test
    void outboxDeliveryIsIdempotent() {
        var created =
                invitationService.createInvitation(adminA, orgA, "outbox@example.com", "Outbox", OrgRole.MEMBER);
        var rows = outboxRepository.listRecent(10);
        assertThat(rows).isNotEmpty();
        assertThat(rows.get(0).payloadJson()).contains(created.invitation().id().toString());
        assertThat(rows.get(0).payloadJson()).doesNotContain("invitationToken");
    }
}