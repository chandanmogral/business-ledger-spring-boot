package com.loctell.businessledger.server.identity.password;

import com.loctell.businessledger.server.business.AccessContextService;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.JwtTokenService;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.invitations.InvitationAcceptanceService;
import com.loctell.businessledger.server.organizations.invitations.OrganizationInvitationService;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.platform.PlatformOrganizationService;
import com.loctell.businessledger.server.platform.persistence.PlatformAdminGrantRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PasswordAndPlatformIntegrationTest extends PostgresIntegrationSupport {

    @Autowired PasswordAuthenticationService passwordAuthenticationService;
    @Autowired PasswordChangeService passwordChangeService;
    @Autowired PasswordHasher passwordHasher;
    @Autowired PasswordCredentialRepository passwordCredentialRepository;
    @Autowired PasswordLoginThrottle throttle;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired PlatformAdminGrantRepository platformAdminGrantRepository;
    @Autowired PlatformOrganizationService platformOrganizationService;
    @Autowired OrganizationInvitationService invitationService;
    @Autowired InvitationAcceptanceService invitationAcceptanceService;
    @Autowired AuthorizationService authorizationService;
    @Autowired AccessContextService accessContextService;
    @Autowired JwtTokenService jwtTokenService;
    @Autowired MockMvc mockMvc;

    @Test
    void tenantLoginRequiresActiveMembershipAndFailsGenericallyAcrossOrganizations() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        var user = appUserRepository.insert("member-" + run + "@example.com", "Member", UserStatus.ACTIVE);
        var outsider = appUserRepository.insert("other-" + run + "@example.com", "Other", UserStatus.ACTIVE);
        UUID orgA = organizationRepository.insert("Org A " + run, "orga-" + run, OrganizationStatus.ACTIVE);
        UUID orgB = organizationRepository.insert("Org B " + run, "orgb-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(orgA, user.id(), OrgRole.MEMBER, MembershipStatus.ACTIVE);
        membershipRepository.insert(orgB, outsider.id(), OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        passwordCredentialRepository.upsert(user.id(), passwordHasher.hash("correct-horse-1"), false);

        var success = passwordAuthenticationService.authenticate("member-" + run + "@example.com", "orga-" + run, "correct-horse-1");
        assertThat(success.realm()).isEqualTo("tenant");
        assertThat(success.tokens().accessToken()).isNotBlank();
        assertThat(success.passwordChangeRequired()).isFalse();

        assertThatThrownBy(() -> passwordAuthenticationService.authenticate("member-" + run + "@example.com", "orgb-" + run, "correct-horse-1"))
                .isInstanceOf(SessionTokenService.SessionException.class)
                .hasMessage("Authentication failed");
        assertThatThrownBy(() -> passwordAuthenticationService.authenticate("nobody-" + run + "@example.com", "missing-" + run, "correct-horse-1"))
                .isInstanceOf(SessionTokenService.SessionException.class)
                .hasMessage("Authentication failed");
    }

    @Test
    void passwordHashIsStoredAndDefaultCredentialIsRejectedOutsideLocal() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        var user = appUserRepository.insert("hash-" + run + "@example.com", "Hash", UserStatus.ACTIVE);
        appUserRepository.setLoginUsername(user.id(), "hash-" + run);
        UUID org = organizationRepository.insert("Hash Org " + run, "hash-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(org, user.id(), OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        passwordCredentialRepository.upsert(user.id(), passwordHasher.hash(PasswordPolicy.LOCAL_BOOTSTRAP_PASSWORD), true);
        var stored = passwordCredentialRepository.findByUserId(user.id()).orElseThrow();
        assertThat(stored.passwordHash()).doesNotContain(PasswordPolicy.LOCAL_BOOTSTRAP_PASSWORD);
        assertThat(stored.mustChange()).isTrue();
        assertThatThrownBy(
                        () ->
                                passwordAuthenticationService.authenticate(
                                        "hash-" + run, "hash-" + run, PasswordPolicy.LOCAL_BOOTSTRAP_PASSWORD))
                .isInstanceOf(SessionTokenService.SessionException.class);
    }

    @Test
    void repeatedFailuresLockTheSubjectWithoutNamingTheAccount() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        String slug = "lock-" + run;
        for (int i = 0; i < PasswordLoginThrottle.MAX_FAILURES; i++) {
            assertThatThrownBy(() -> passwordAuthenticationService.authenticate("missing-" + run, slug, "not-the-password"))
                    .isInstanceOf(SessionTokenService.SessionException.class);
        }
        assertThatThrownBy(() -> passwordAuthenticationService.authenticate("missing-" + run, slug, "not-the-password"))
                .isInstanceOf(PasswordLoginLockedException.class)
                .hasMessage("Authentication failed");
    }

    @Test
    void platformLoginUsesTheLoctellRealmWithoutTenantMembership() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        organizationRepository.insertReserved("Loctell", PasswordPolicy.PLATFORM_REALM + "-" + run);
        var platform = appUserRepository.insert("platform-" + run + "@loctell.invalid", "Platform", UserStatus.ACTIVE);
        appUserRepository.setLoginUsername(platform.id(), "platform-" + run);
        passwordCredentialRepository.upsert(platform.id(), passwordHasher.hash("platform-secret-1"), true);
        platformAdminGrantRepository.grant(platform.id());

        var login = passwordAuthenticationService.authenticate("platform-" + run, "loctell", "platform-secret-1");
        assertThat(login.realm()).isEqualTo("platform");
        assertThat(login.passwordChangeRequired()).isTrue();
        assertThat(membershipRepository.findActiveMembershipsForUser(platform.id())).isEmpty();
        assertThat(accessContextService.buildForUser(platform.id()).organizations()).isEmpty();
    }

    @Test
    void platformAdminCreatesAnOrganizationAndInvitationThatGrantsOrgAdminOnlyThere() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        var platform = appUserRepository.insert("creator-" + run + "@loctell.invalid", "Creator", UserStatus.ACTIVE);
        platformAdminGrantRepository.grant(platform.id());
        var created =
                platformOrganizationService.create(
                        platform.id(), "Customer " + run, "customer-" + run, "first-" + run + "@example.com", "First Admin");
        assertThat(created.acceptancePath()).startsWith("/invite/accept#t=");
        assertThat(created.acceptancePath()).doesNotContain("password");
        assertThat(platformOrganizationService.list(platform.id()))
                .anyMatch(row -> row.slug().equals("customer-" + run) && row.name().equals("Customer " + run));

        String token = created.acceptancePath().substring(created.acceptancePath().indexOf("#t=") + 3);
        var invitation = invitationService.requireUsableByRawToken(java.net.URLDecoder.decode(token, java.nio.charset.StandardCharsets.UTF_8));
        invitationAcceptanceService.acceptAndIssueSession(
                invitation,
                new WebAuthnPasskeyService.RegistrationArtifacts(
                        ("cred-" + run).getBytes(java.nio.charset.StandardCharsets.UTF_8), new byte[] {9}, 0, "device", null));
        var accepted = appUserRepository.findByLoginEmailNormalized("first-" + run + "@example.com").orElseThrow();
        var membership = membershipRepository.findActiveMembership(created.id(), accepted.id()).orElseThrow();
        assertThat(membership.orgRole()).isEqualTo(OrgRole.ORG_ADMIN);
        assertThat(membershipRepository.findActiveMembershipsForUser(accepted.id())).hasSize(1);
    }

    @Test
    void platformAdminCannotUseTenantRoutesAndTenantAdminCannotUsePlatformRoutes() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 8);
        var platform = appUserRepository.insert("gate-" + run + "@loctell.invalid", "Gate", UserStatus.ACTIVE);
        platformAdminGrantRepository.grant(platform.id());
        var tenantAdmin = appUserRepository.insert("tenant-" + run + "@example.com", "Tenant", UserStatus.ACTIVE);
        UUID org = organizationRepository.insert("Tenant " + run, "tenant-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(org, tenantAdmin.id(), OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);

        assertThatThrownBy(() -> authorizationService.requireLedgerRead(platform.id(), org, UUID.randomUUID()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThatThrownBy(() -> platformOrganizationService.list(tenantAdmin.id()))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);

        String platformToken = jwtTokenService.issueAccessToken(platform.id()).token();
        String tenantToken = jwtTokenService.issueAccessToken(tenantAdmin.id()).token();
        mockMvc.perform(get("/api/v1/organizations/" + org + "/ledgers").header("Authorization", "Bearer " + platformToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/organizations/" + org + "/reports/overview").header("Authorization", "Bearer " + platformToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/organizations/" + org + "/ledgers/" + UUID.randomUUID() + "/events")
                                .header("Authorization", "Bearer " + platformToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().is4xxClientError());
        mockMvc.perform(
                        post("/api/v1/platform/organizations")
                                .header("Authorization", "Bearer " + tenantToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Nope\",\"slug\":\"nope-" + run + "\",\"adminEmail\":\"a@example.com\",\"adminDisplayName\":\"A\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/platform/organizations").header("Authorization", "Bearer " + platformToken))
                .andExpect(status().isOk());
    }

    @Test
    void forcedPasswordChangeReplacesTheHash() {
        String run = UUID.randomUUID().toString().substring(0, 8);
        var user = appUserRepository.insert("change-" + run + "@example.com", "Change", UserStatus.ACTIVE);
        UUID organizationId = organizationRepository.insert("Change " + run, "change-" + run, OrganizationStatus.ACTIVE);
        membershipRepository.insert(organizationId, user.id(), OrgRole.MEMBER, MembershipStatus.ACTIVE);
        passwordCredentialRepository.upsert(user.id(), passwordHasher.hash("current-secret-1"), true);
        var login = passwordAuthenticationService.authenticate("change-" + run + "@example.com", "change-" + run, "current-secret-1");
        assertThat(login.passwordChangeRequired()).isTrue();

        var issued = jwtTokenService.issueAccessToken(user.id());
        org.springframework.security.core.context.SecurityContextHolder.getContext()
                .setAuthentication(
                        new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                                new com.loctell.businessledger.server.shared.security.AuthenticatedUser(user.id()),
                                issued.token(),
                                java.util.List.of()));
        try {
            passwordChangeService.changePassword("current-secret-1", "replacement-secret-1", null, null);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        var updated = passwordCredentialRepository.findByUserId(user.id()).orElseThrow();
        assertThat(updated.mustChange()).isFalse();
        assertThat(passwordHasher.matches("replacement-secret-1", updated.passwordHash())).isTrue();
        assertThat(updated.passwordHash()).doesNotContain("replacement-secret-1");
    }
}
