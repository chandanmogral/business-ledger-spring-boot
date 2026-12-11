package com.loctell.businessledger.server.platform;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.password.PasswordAuthenticationService;
import com.loctell.businessledger.server.identity.password.PasswordCredentialRepository;
import com.loctell.businessledger.server.identity.password.PasswordHasher;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.JwtTokenService;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.invitations.InvitationException;
import com.loctell.businessledger.server.organizations.invitations.OrganizationInvitationService;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.platform.persistence.PlatformAdminGrantRepository;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PlatformOrganizationRegistrationIntegrationTest extends PostgresIntegrationSupport {

    @Autowired PlatformOrganizationService platformOrganizationService;
    @Autowired PasswordAuthenticationService passwordAuthenticationService;
    @Autowired PasswordCredentialRepository passwordCredentialRepository;
    @Autowired PasswordHasher passwordHasher;
    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired PlatformAdminGrantRepository platformAdminGrantRepository;
    @Autowired OrganizationInvitationService invitationService;
    @Autowired SessionTokenService sessionTokenService;
    @Autowired JwtTokenService jwtTokenService;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mockMvc;

    private String run;
    private UUID platformAdmin;

    @BeforeEach
    void setUp() {
        run = UUID.randomUUID().toString().substring(0, 8);
        var platform = appUserRepository.insert("platform-" + run + "@loctell.invalid", "Platform", UserStatus.ACTIVE);
        platformAdminGrantRepository.grant(platform.id());
        platformAdmin = platform.id();
    }

    @Test
    void createProvisionsOrganizationMetadataAndFirstAdminAtomicallyWithHashedMustChangePassword() {
        var created = platformOrganizationService.create(platformAdmin, PlatformRegistrationFixtures.command(run));

        var org = created.organization();
        assertThat(org.status()).isEqualTo("ACTIVE");
        assertThat(org.address().city()).isEqualTo("Bengaluru");
        assertThat(org.billing().billingAmountMinor()).isEqualTo(1_250_000L);
        assertThat(org.billing().pendingAmountMinor()).isEqualTo(250_000L);
        assertThat(org.billing().currency()).isEqualTo("INR");
        assertThat(org.billing().billingEmail()).isEqualTo("billing@example.com");
        assertThat(org.billing().paidThroughDate()).isEqualTo(LocalDate.of(2027, 11, 30));
        assertThat(created.firstAdmin().username()).isEqualTo("admin-" + run);
        assertThat(created.firstAdmin().passwordChangeRequired()).isTrue();
        assertThat(created.toString()).doesNotContain(PlatformRegistrationFixtures.ADMIN_PASSWORD);

        UUID adminId = created.firstAdmin().userId();
        var membership = membershipRepository.findActiveMembership(org.id(), adminId).orElseThrow();
        assertThat(membership.orgRole()).isEqualTo(OrgRole.ORG_ADMIN);
        var credential = passwordCredentialRepository.findByUserId(adminId).orElseThrow();
        assertThat(credential.mustChange()).isTrue();
        assertThat(credential.passwordHash()).doesNotContain(PlatformRegistrationFixtures.ADMIN_PASSWORD);
        assertThat(passwordHasher.matches(PlatformRegistrationFixtures.ADMIN_PASSWORD, credential.passwordHash())).isTrue();
        assertThat(pendingInvitations(org.id())).isZero();

        var login = passwordAuthenticationService.authenticate(
                "admin-" + run, "customer-" + run, PlatformRegistrationFixtures.ADMIN_PASSWORD);
        assertThat(login.realm()).isEqualTo("tenant");
        assertThat(login.passwordChangeRequired()).isTrue();
    }

    @Test
    void duplicateEmailRollsBackTheWholeRegistration() {
        appUserRepository.insert("taken-" + run + "@example.com", "Taken", UserStatus.ACTIVE);

        assertThatThrownBy(() -> platformOrganizationService.create(
                        platformAdmin,
                        PlatformRegistrationFixtures.command(run, "fresh-" + run, "TAKEN-" + run + "@example.com")))
                .isInstanceOfSatisfying(PlatformOrganizationException.class,
                        ex -> assertThat(ex.code()).isEqualTo("ADMIN_IDENTITY_TAKEN"));

        assertThat(organizationRepository.findBySlug("customer-" + run)).isEmpty();
        assertThat(appUserRepository.findByLoginEmailNormalized("fresh-" + run + "@example.com")).isEmpty();
    }

    @Test
    void usernamesAreUniquePerOrganizationButMayRepeatAcrossOrganizations() {
        String shared = "admin-" + run;
        var first = platformOrganizationService.create(
                platformAdmin, PlatformRegistrationFixtures.command("a" + run, shared, "first-" + run + "@example.com"));
        var second = platformOrganizationService.create(
                platformAdmin, PlatformRegistrationFixtures.command("b" + run, shared, "second-" + run + "@example.com"));
        assertThat(first.firstAdmin().userId()).isNotEqualTo(second.firstAdmin().userId());

        // Each organization's sign-in resolves its own "admin-<run>".
        String secondPassword = "second-admin-secret-2";
        passwordCredentialRepository.upsert(second.firstAdmin().userId(), passwordHasher.hash(secondPassword), true);
        assertThat(passwordAuthenticationService
                        .authenticate(shared, "customer-a" + run, PlatformRegistrationFixtures.ADMIN_PASSWORD)
                        .realm())
                .isEqualTo("tenant");
        assertThat(passwordAuthenticationService.authenticate(shared, "customer-b" + run, secondPassword).realm())
                .isEqualTo("tenant");
        assertThatThrownBy(() -> passwordAuthenticationService.authenticate(
                        shared, "customer-b" + run, PlatformRegistrationFixtures.ADMIN_PASSWORD))
                .isInstanceOf(SessionTokenService.SessionException.class);

        // Inside one organization the username cannot repeat, whichever way the second user arrives.
        var intruder = appUserRepository.insert("intruder-" + run + "@example.com", "Intruder", UserStatus.ACTIVE);
        appUserRepository.setLoginUsername(intruder.id(), shared.toUpperCase());
        assertThat(appUserRepository.isUsernameTakenInOrganization(first.organization().id(), shared.toUpperCase())).isTrue();
        assertThatThrownBy(() -> membershipRepository.insert(
                        first.organization().id(), intruder.id(), OrgRole.MEMBER,
                        com.loctell.businessledger.server.organizations.domain.MembershipStatus.ACTIVE))
                .hasMessageContaining("organization_username_unique");

        var member = appUserRepository.insert("member-" + run + "@example.com", "Member", UserStatus.ACTIVE);
        appUserRepository.setLoginUsername(member.id(), "member-" + run);
        membershipRepository.insert(
                first.organization().id(), member.id(), OrgRole.MEMBER,
                com.loctell.businessledger.server.organizations.domain.MembershipStatus.ACTIVE);
        assertThatThrownBy(() -> appUserRepository.setLoginUsername(member.id(), shared))
                .hasMessageContaining("organization_username_unique");
    }

    @Test
    void tenantUsernameMayEqualAPlatformAdminUsernameWithoutAffectingPlatformSignIn() {
        String platformPassword = "platform-admin-secret-9";
        appUserRepository.setLoginUsername(platformAdmin, "boss-" + run);
        passwordCredentialRepository.upsert(platformAdmin, passwordHasher.hash(platformPassword), false);

        platformOrganizationService.create(
                platformAdmin, PlatformRegistrationFixtures.command(run, "boss-" + run, "boss-" + run + "@example.com"));

        assertThat(passwordAuthenticationService.authenticate("boss-" + run, "loctell", platformPassword).realm())
                .isEqualTo("platform");
        assertThat(passwordAuthenticationService
                        .authenticate("boss-" + run, "customer-" + run, PlatformRegistrationFixtures.ADMIN_PASSWORD)
                        .realm())
                .isEqualTo("tenant");
    }

    @Test
    void slugReuseIsAConflictAndCreatesNoSecondAdmin() {
        platformOrganizationService.create(platformAdmin, PlatformRegistrationFixtures.command(run));
        assertThatThrownBy(() -> platformOrganizationService.create(
                        platformAdmin,
                        PlatformRegistrationFixtures.command(run, "other-" + run, "other-" + run + "@example.com")))
                .isInstanceOfSatisfying(PlatformOrganizationException.class,
                        ex -> assertThat(ex.code()).isEqualTo("SLUG_TAKEN"));
        assertThat(appUserRepository.findByLoginEmailNormalized("other-" + run + "@example.com")).isEmpty();
    }

    @Test
    void validationRejectsPasswordPolicyDatesAmountsAndCurrency() {
        var base = PlatformRegistrationFixtures.command(run);
        assertCode(withAdmin(base, PlatformRegistrationFixtures.admin("admin-" + run, "admin-" + run + "@example.com", "short")),
                "PASSWORD_POLICY");
        assertCode(withBilling(base, PlatformRegistrationFixtures.billing(
                        LocalDate.of(2026, 12, 1), LocalDate.of(2026, 11, 30), 100L, 0L)), "VALIDATION_FAILED");
        assertCode(withBilling(base, PlatformRegistrationFixtures.billing(
                        LocalDate.of(2026, 12, 1), null, -1L, 0L)), "VALIDATION_FAILED");
        assertCode(withBilling(base, PlatformRegistrationFixtures.billing(
                        LocalDate.of(2026, 12, 1), null, 100L, -5L)), "VALIDATION_FAILED");
        assertCode(withBilling(base, new PlatformOrganizationService.BillingInput(
                        LocalDate.of(2026, 12, 1), "billing@example.com", null, 1L, 0L, "JPY", "M")), "VALIDATION_FAILED");
        assertThat(organizationRepository.findBySlug("customer-" + run)).isEmpty();
    }

    @Test
    void everyBillingFieldIsOptionalButAmountsNeedACurrency() {
        var base = PlatformRegistrationFixtures.command(run);
        var empty = new PlatformOrganizationService.BillingInput(null, " ", null, null, null, null, "");
        var created = platformOrganizationService.create(platformAdmin, withBilling(base, empty));
        var billing = created.organization().billing();
        assertThat(billing.billDate()).isNull();
        assertThat(billing.billingEmail()).isNull();
        assertThat(billing.billingAmountMinor()).isNull();
        assertThat(billing.pendingAmountMinor()).isNull();
        assertThat(billing.currency()).isNull();
        assertThat(billing.managerName()).isNull();

        String other = "n" + run;
        var noBilling = new PlatformOrganizationService.RegistrationCommand(
                "Customer " + other, "customer-" + other, PlatformRegistrationFixtures.address(), null,
                PlatformRegistrationFixtures.admin("admin-" + other, "admin-" + other + "@example.com",
                        PlatformRegistrationFixtures.ADMIN_PASSWORD));
        assertThat(platformOrganizationService.create(platformAdmin, noBilling).organization().billing().currency()).isNull();

        String third = "c" + run;
        var amountOnly = new PlatformOrganizationService.BillingInput(null, null, null, 500L, null, null, null);
        assertThatThrownBy(() -> platformOrganizationService.create(platformAdmin, new PlatformOrganizationService.RegistrationCommand(
                        "Customer " + third, "customer-" + third, PlatformRegistrationFixtures.address(), amountOnly,
                        PlatformRegistrationFixtures.admin("admin-" + third, "admin-" + third + "@example.com",
                                PlatformRegistrationFixtures.ADMIN_PASSWORD))))
                .isInstanceOfSatisfying(PlatformOrganizationException.class,
                        ex -> assertThat(ex.code()).isEqualTo("VALIDATION_FAILED"));

        // Billing can be cleared again on edit.
        var cleared = platformOrganizationService.updateDetails(platformAdmin, created.organization().id(),
                new PlatformOrganizationService.DetailsCommand(PlatformRegistrationFixtures.address(), empty,
                        new PlatformOrganizationService.AdminContactInput("Asha", "Iyer", "+91 98450 12345", "admin-" + run + "@example.com")));
        assertThat(cleared.organization().billing().billingEmail()).isNull();
    }

    @Test
    void apiReturnsCreatedMetadataWithoutPasswordOrHashAndMapsErrorCodes() throws Exception {
        String token = jwtTokenService.issueAccessToken(platformAdmin).token();
        String body = mockMvc.perform(post("/api/v1/platform/organizations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PlatformRegistrationFixtures.json(run, PlatformRegistrationFixtures.ADMIN_PASSWORD)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.organization.status").value("ACTIVE"))
                .andExpect(jsonPath("$.organization.billing.billingAmountMinor").value(1_250_000))
                .andExpect(jsonPath("$.firstAdmin.username").value("admin-" + run))
                .andExpect(jsonPath("$.firstAdmin.passwordChangeRequired").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(PlatformRegistrationFixtures.ADMIN_PASSWORD).doesNotContainIgnoringCase("hash")
                .doesNotContain("acceptancePath").doesNotContain("invitation");

        mockMvc.perform(post("/api/v1/platform/organizations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PlatformRegistrationFixtures.json(run, PlatformRegistrationFixtures.ADMIN_PASSWORD)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLUG_TAKEN"));
        mockMvc.perform(post("/api/v1/platform/organizations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PlatformRegistrationFixtures.json("p" + run, "too-short")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PASSWORD_POLICY"));
    }

    @Test
    void suspendAndReactivateStillControlTenantAccess() {
        var created = platformOrganizationService.create(platformAdmin, PlatformRegistrationFixtures.command(run));
        UUID orgId = created.organization().id();

        var suspended = platformOrganizationService.updateStatus(platformAdmin, orgId, OrganizationStatus.SUSPENDED);
        assertThat(suspended.status()).isEqualTo("SUSPENDED");
        assertThat(suspended.name()).isEqualTo("Customer " + run);
        assertThatThrownBy(() -> login())
                .isInstanceOf(SessionTokenService.SessionException.class);

        var active = platformOrganizationService.updateStatus(platformAdmin, orgId, OrganizationStatus.ACTIVE);
        assertThat(active.status()).isEqualTo("ACTIVE");
        assertThat(login().realm()).isEqualTo("tenant");
    }

    @Test
    void permanentBlockEndsTenantAccessEverywhereAndCannotBeReversed() throws Exception {
        var created = platformOrganizationService.create(platformAdmin, PlatformRegistrationFixtures.command(run));
        UUID orgId = created.organization().id();
        UUID adminId = created.firstAdmin().userId();
        var invitation = invitationService.createInvitation(
                adminId, orgId, "invitee-" + run + "@example.com", "Invitee", OrgRole.MEMBER);
        var refresh = sessionTokenService.issueForUser(adminId);
        String tenantToken = jwtTokenService.issueAccessToken(adminId).token();
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/settings/timezone")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isOk());

        assertThatThrownBy(() -> platformOrganizationService.permanentlyBlock(platformAdmin, orgId, "Fraud", "wrong-slug"))
                .isInstanceOfSatisfying(PlatformOrganizationException.class,
                        ex -> assertThat(ex.code()).isEqualTo("CONFIRMATION_MISMATCH"));
        assertThatThrownBy(() -> platformOrganizationService.permanentlyBlock(adminId, orgId, "Fraud", "customer-" + run))
                .isInstanceOf(AuthorizationService.AuthorizationException.class);
        assertThat(organizationRepository.findById(orgId).orElseThrow().status()).isEqualTo(OrganizationStatus.ACTIVE);

        var blocked = platformOrganizationService.permanentlyBlock(platformAdmin, orgId, "Chargeback fraud", "Customer-" + run);
        assertThat(blocked.status()).isEqualTo("PERMANENTLY_BLOCKED");
        assertThat(blocked.permanentlyBlockedAt()).isNotNull();
        assertThat(blocked.permanentBlockReason()).isEqualTo("Chargeback fraud");

        // Authentication, refresh, membership, invitations and protected tenant APIs are all denied.
        assertThatThrownBy(() -> login()).isInstanceOf(SessionTokenService.SessionException.class);
        assertThatThrownBy(() -> sessionTokenService.rotateRefreshToken(refresh.refreshToken()))
                .isInstanceOf(SessionTokenService.SessionException.class);
        assertThat(membershipRepository.findActiveMembership(orgId, adminId)).isEmpty();
        assertThat(membershipRepository.findActiveMembershipsForUser(adminId)).isEmpty();
        assertThatThrownBy(() -> invitationService.requireUsableByRawToken(invitation.invitationToken()))
                .isInstanceOf(InvitationException.class);
        assertThat(pendingInvitations(orgId)).isZero();
        assertThatThrownBy(() -> invitationService.createInvitation(
                        adminId, orgId, "late-" + run + "@example.com", "Late", OrgRole.MEMBER))
                .isInstanceOf(RuntimeException.class);
        mockMvc.perform(get("/api/v1/organizations/" + orgId + "/settings/timezone")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isForbidden());

        // Irreversible through the service, the API, and the database itself.
        for (OrganizationStatus target : new OrganizationStatus[] {OrganizationStatus.ACTIVE, OrganizationStatus.SUSPENDED}) {
            assertThatThrownBy(() -> platformOrganizationService.updateStatus(platformAdmin, orgId, target))
                    .isInstanceOfSatisfying(PlatformOrganizationException.class,
                            ex -> assertThat(ex.code()).isEqualTo("ORGANIZATION_PERMANENTLY_BLOCKED"));
        }
        assertThatThrownBy(() -> platformOrganizationService.permanentlyBlock(platformAdmin, orgId, "Again", "customer-" + run))
                .isInstanceOfSatisfying(PlatformOrganizationException.class,
                        ex -> assertThat(ex.code()).isEqualTo("ORGANIZATION_PERMANENTLY_BLOCKED"));
        String platformToken = jwtTokenService.issueAccessToken(platformAdmin).token();
        mockMvc.perform(patch("/api/v1/platform/organizations/" + orgId)
                        .header("Authorization", "Bearer " + platformToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORGANIZATION_PERMANENTLY_BLOCKED"));
        assertThatThrownBy(() -> platformOrganizationService.updateDetails(platformAdmin, orgId, details(run, "Asha")))
                .isInstanceOfSatisfying(PlatformOrganizationException.class,
                        ex -> assertThat(ex.code()).isEqualTo("ORGANIZATION_PERMANENTLY_BLOCKED"));
        assertThatThrownBy(() -> jdbc.sql("UPDATE app.organization SET status = 'ACTIVE', permanently_blocked_at = NULL WHERE id = :id")
                        .param("id", orgId)
                        .update())
                .hasMessageContaining("permanently blocked");
        assertThat(organizationRepository.findById(orgId).orElseThrow().status())
                .isEqualTo(OrganizationStatus.PERMANENTLY_BLOCKED);

        var audit = jdbc.sql("""
                        SELECT actor_user_id, metadata_json ->> 'reason' AS reason FROM app.audit_event
                        WHERE organization_id = :org AND action = 'PLATFORM_ORGANIZATION_PERMANENTLY_BLOCKED'
                        """)
                .param("org", orgId)
                .query((rs, n) -> new Object[] {rs.getObject("actor_user_id", UUID.class), rs.getString("reason")})
                .single();
        assertThat(audit[0]).isEqualTo(platformAdmin);
        assertThat(audit[1]).isEqualTo("Chargeback fraud");
    }

    @Test
    void statusUpdateCannotSetPermanentBlockAndRegistrationIgnoresBlockFields() throws Exception {
        var created = platformOrganizationService.create(platformAdmin, PlatformRegistrationFixtures.command(run));
        assertThatThrownBy(() -> platformOrganizationService.updateStatus(
                        platformAdmin, created.organization().id(), OrganizationStatus.PERMANENTLY_BLOCKED))
                .isInstanceOfSatisfying(PlatformOrganizationException.class,
                        ex -> assertThat(ex.code()).isEqualTo("VALIDATION_FAILED"));
        assertThat(created.organization().status()).isEqualTo("ACTIVE");

        // A client that still sends the removed block fields gets an ACTIVE organization.
        String blockedRun = "b" + run;
        String body = PlatformRegistrationFixtures.json(blockedRun, PlatformRegistrationFixtures.ADMIN_PASSWORD)
                .replaceFirst("\\{", "{\"permanentlyBlock\": true, \"permanentBlockReason\": \"x\",");
        mockMvc.perform(post("/api/v1/platform/organizations")
                        .header("Authorization", "Bearer " + jwtTokenService.issueAccessToken(platformAdmin).token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.organization.status").value("ACTIVE"));
    }

    @Test
    void detailShowsPrimaryAdminAndEditChangesOnlyEditableFields() throws Exception {
        var created = platformOrganizationService.create(platformAdmin, PlatformRegistrationFixtures.command(run));
        UUID orgId = created.organization().id();
        UUID adminId = created.firstAdmin().userId();

        var detail = platformOrganizationService.detail(platformAdmin, orgId);
        assertThat(detail.primaryAdmin().userId()).isEqualTo(adminId);
        assertThat(detail.primaryAdmin().username()).isEqualTo("admin-" + run);
        assertThat(detail.primaryAdmin().firstName()).isEqualTo("Asha");
        assertThat(detail.primaryAdmin().phone()).isEqualTo("+91 98450 12345");

        var updated = platformOrganizationService.updateDetails(platformAdmin, orgId, details(run, "Asha K"));
        var org = updated.organization();
        assertThat(org.name()).isEqualTo("Customer " + run);
        assertThat(org.slug()).isEqualTo("customer-" + run);
        assertThat(org.address().city()).isEqualTo("Mysuru");
        assertThat(org.billing().currency()).isEqualTo("USD");
        assertThat(org.billing().billingAmountMinor()).isEqualTo(999L);
        assertThat(org.billing().managerName()).isEqualTo("Ravi Sen");
        assertThat(updated.primaryAdmin().firstName()).isEqualTo("Asha K");
        assertThat(updated.primaryAdmin().email()).isEqualTo("new-admin-" + run + "@example.com");
        assertThat(updated.primaryAdmin().username()).isEqualTo("admin-" + run);
        assertThat(appUserRepository.findByLoginEmailNormalized("new-admin-" + run + "@example.com")).isPresent();
        // The username and password still sign in after the email changed.
        assertThat(login().realm()).isEqualTo("tenant");
        assertThat(countAudit(orgId, "PLATFORM_ORGANIZATION_DETAILS_UPDATED")).isEqualTo(1);
        assertThat(countAudit(orgId, "PLATFORM_PRIMARY_ADMIN_CONTACT_UPDATED")).isEqualTo(1);

        // Saving the same contact again records no contact change.
        platformOrganizationService.updateDetails(platformAdmin, orgId, details(run, "Asha K"));
        assertThat(countAudit(orgId, "PLATFORM_PRIMARY_ADMIN_CONTACT_UPDATED")).isEqualTo(1);

        // Another account's email is a conflict and changes nothing.
        appUserRepository.insert("taken-" + run + "@example.com", "Taken", UserStatus.ACTIVE);
        var clash = new PlatformOrganizationService.DetailsCommand(
                PlatformRegistrationFixtures.address(),
                PlatformRegistrationFixtures.billing(LocalDate.of(2026, 12, 1), null, 1L, 0L),
                new PlatformOrganizationService.AdminContactInput("Asha", "Iyer", "+91 98450 12345", "Taken-" + run + "@example.com"));
        assertThatThrownBy(() -> platformOrganizationService.updateDetails(platformAdmin, orgId, clash))
                .isInstanceOfSatisfying(PlatformOrganizationException.class,
                        ex -> assertThat(ex.code()).isEqualTo("ADMIN_IDENTITY_TAKEN"));
        assertThat(platformOrganizationService.detail(platformAdmin, orgId).organization().address().city()).isEqualTo("Mysuru");

        // Over HTTP, name, slug and username in the body are ignored.
        String token = jwtTokenService.issueAccessToken(platformAdmin).token();
        mockMvc.perform(put("/api/v1/platform/organizations/" + orgId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Hijack", "slug": "hijack",
                                 "address": {"addressLine1": "1 Road", "city": "Pune", "stateRegion": "MH",
                                             "postalCode": "411001", "country": "India"},
                                 "billing": {"billDate": "2026-12-01", "billingEmail": "b@example.com",
                                             "billingAmountMinor": "500", "pendingAmountMinor": 0,
                                             "currency": "INR", "managerName": "M"},
                                 "primaryAdmin": {"firstName": "Asha", "lastName": "Iyer", "phone": "+91 98450 12345",
                                                  "email": "new-admin-%1$s@example.com", "username": "hijack"}}
                                """.formatted(run)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organization.name").value("Customer " + run))
                .andExpect(jsonPath("$.organization.slug").value("customer-" + run))
                .andExpect(jsonPath("$.organization.address.city").value("Pune"))
                .andExpect(jsonPath("$.primaryAdmin.username").value("admin-" + run));
        mockMvc.perform(get("/api/v1/platform/organizations/" + orgId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primaryAdmin.lastName").value("Iyer"));
        // A tenant admin cannot read or edit platform details.
        String tenantToken = jwtTokenService.issueAccessToken(adminId).token();
        mockMvc.perform(get("/api/v1/platform/organizations/" + orgId).header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isForbidden());
    }

    private static PlatformOrganizationService.DetailsCommand details(String run, String firstName) {
        return new PlatformOrganizationService.DetailsCommand(
                new PlatformOrganizationService.AddressInput("4 Palace Road", null, "Mysuru", "Karnataka", "570001", "India"),
                new PlatformOrganizationService.BillingInput(
                        LocalDate.of(2027, 1, 1), "accounts@example.com", null, 999L, 0L, "USD", "Ravi Sen"),
                new PlatformOrganizationService.AdminContactInput(
                        firstName, "Iyer", "+91 98450 12345", "new-admin-" + run + "@example.com"));
    }

    private int countAudit(UUID organizationId, String action) {
        return jdbc.sql("SELECT COUNT(*) FROM app.audit_event WHERE organization_id = :org AND action = :action")
                .param("org", organizationId)
                .param("action", action)
                .query(Integer.class)
                .single();
    }

    private PasswordAuthenticationService.PasswordLoginResult login() {
        return passwordAuthenticationService.authenticate(
                "admin-" + run, "customer-" + run, PlatformRegistrationFixtures.ADMIN_PASSWORD);
    }

    private int pendingInvitations(UUID organizationId) {
        return jdbc.sql("SELECT COUNT(*) FROM app.organization_invitation WHERE organization_id = :org AND status = 'PENDING'")
                .param("org", organizationId)
                .query(Integer.class)
                .single();
    }

    private void assertCode(PlatformOrganizationService.RegistrationCommand command, String code) {
        assertThatThrownBy(() -> platformOrganizationService.create(platformAdmin, command))
                .isInstanceOfSatisfying(PlatformOrganizationException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }

    private static PlatformOrganizationService.RegistrationCommand withAdmin(
            PlatformOrganizationService.RegistrationCommand base, PlatformOrganizationService.FirstAdminInput admin) {
        return new PlatformOrganizationService.RegistrationCommand(
                base.name(), base.slug(), base.address(), base.billing(), admin);
    }

    private static PlatformOrganizationService.RegistrationCommand withBilling(
            PlatformOrganizationService.RegistrationCommand base, PlatformOrganizationService.BillingInput billing) {
        return new PlatformOrganizationService.RegistrationCommand(
                base.name(), base.slug(), base.address(), billing, base.firstAdmin());
    }
}
