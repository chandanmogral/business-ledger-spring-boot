package com.loctell.businessledger.server.settings;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.JwtTokenService;
import com.loctell.businessledger.server.organizations.domain.MembershipStatus;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationConfigurationRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SettingsIntegrationTest extends PostgresIntegrationSupport {

    @Autowired AppUserRepository appUserRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired OrganizationMembershipRepository membershipRepository;
    @Autowired OrganizationConfigurationRepository configurationRepository;
    @Autowired JwtTokenService jwtTokenService;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mockMvc;

    private String run;
    private UUID organizationId;
    private UUID adminId;
    private UUID memberId;

    @BeforeEach
    void setUp() {
        run = UUID.randomUUID().toString().substring(0, 8);
        organizationId = organizationRepository.insert("Settings " + run, "settings-" + run, OrganizationStatus.ACTIVE);
        adminId = appUserRepository.insert("admin-" + run + "@example.com", "Ada Admin", UserStatus.ACTIVE).id();
        appUserRepository.setLoginUsername(adminId, "ada");
        memberId = appUserRepository.insert("member-" + run + "@example.com", "Max", UserStatus.ACTIVE).id();
        membershipRepository.insert(organizationId, adminId, OrgRole.ORG_ADMIN, MembershipStatus.ACTIVE);
        membershipRepository.insert(organizationId, memberId, OrgRole.MEMBER, MembershipStatus.ACTIVE);
    }

    @Test
    void anyoneReadsAndEditsOnlyTheirOwnProfileWithEmailAndUsernameFixed() throws Exception {
        String token = token(memberId);
        mockMvc.perform(get("/api/v1/me/profile").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Max"))
                .andExpect(jsonPath("$.lastName").value(""))
                .andExpect(jsonPath("$.loginEmail").value("member-" + run + "@example.com"))
                .andExpect(jsonPath("$.hasPassword").value(false))
                .andExpect(jsonPath("$.passkeyCount").value(0));

        mockMvc.perform(put("/api/v1/me/profile")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": " Max ", "lastName": "Moreno", "phonePrimary": "+91 98450 12345",
                                 "city": "Pune", "postalCode": "411001",
                                 "loginEmail": "stolen@example.com", "username": "hijack", "userId": "%s"}
                                """.formatted(adminId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(memberId.toString()))
                .andExpect(jsonPath("$.displayName").value("Max Moreno"))
                .andExpect(jsonPath("$.city").value("Pune"))
                .andExpect(jsonPath("$.addressLine1").doesNotExist())
                .andExpect(jsonPath("$.loginEmail").value("member-" + run + "@example.com"))
                .andExpect(jsonPath("$.username").doesNotExist());

        assertThat(appUserRepository.findById(memberId).orElseThrow().displayName()).isEqualTo("Max Moreno");
        assertThat(appUserRepository.findById(adminId).orElseThrow().displayName()).isEqualTo("Ada Admin");
        assertThat(audit("ACCOUNT_PROFILE_UPDATED", null)).isEqualTo(1);

        for (String bad : new String[] {
            "{\"firstName\": \"\", \"lastName\": \"M\", \"phonePrimary\": \"+91 98450 12345\"}",
            "{\"firstName\": \"M\", \"lastName\": \"M\", \"phonePrimary\": \"12\"}",
            "{\"firstName\": \"M\", \"lastName\": \"M\", \"phonePrimary\": \"+91 98450 12345\", \"postalCode\": \"!\"}"
        }) {
            mockMvc.perform(put("/api/v1/me/profile")
                            .header("Authorization", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(bad))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(get("/api/v1/me/profile").header("Authorization", token(adminId)))
                .andExpect(jsonPath("$.username").value("ada"))
                .andExpect(jsonPath("$.firstName").value("Ada"))
                .andExpect(jsonPath("$.lastName").value("Admin"));
    }

    @Test
    void organizationConfigurationIsForOrganizationAdminsOnlyAndAudited() throws Exception {
        String path = "/api/v1/organizations/" + organizationId + "/settings/configuration";
        String admin = token(adminId);
        mockMvc.perform(get(path).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ledgerLoggerEntryApprovalRequired").value(false))
                .andExpect(jsonPath("$.entryApprovalEnforced").value(true))
                .andExpect(jsonPath("$.approvalApproverSource").value("BUSINESS_ADMINS"))
                .andExpect(jsonPath("$.approvalOrgAdminOverride").value(true))
                .andExpect(jsonPath("$.timezone").isString());

        mockMvc.perform(patch(path)
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ledgerLoggerEntryApprovalRequired\": true, \"timezone\": \"Asia/Kolkata\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ledgerLoggerEntryApprovalRequired").value(true))
                .andExpect(jsonPath("$.timezone").value("Asia/Kolkata"));
        assertThat(configurationRepository.isLedgerLoggerEntryApprovalRequired(organizationId)).isTrue();
        assertThat(audit("ORGANIZATION_ENTRY_APPROVAL_UPDATED", organizationId)).isEqualTo(1);

        // Absent fields keep their value; saving the same value records nothing new.
        mockMvc.perform(patch(path)
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ledgerLoggerEntryApprovalRequired\": true}"))
                .andExpect(jsonPath("$.timezone").value("Asia/Kolkata"));
        assertThat(audit("ORGANIZATION_ENTRY_APPROVAL_UPDATED", organizationId)).isEqualTo(1);

        mockMvc.perform(patch(path)
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"timezone\": \"Mars/Olympus\"}"))
                .andExpect(status().isBadRequest());

        // Members can neither see nor change organization configuration.
        String member = token(memberId);
        mockMvc.perform(get(path).header("Authorization", member)).andExpect(status().isForbidden());
        mockMvc.perform(patch(path)
                        .header("Authorization", member)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ledgerLoggerEntryApprovalRequired\": false}"))
                .andExpect(status().isForbidden());
        assertThat(configurationRepository.isLedgerLoggerEntryApprovalRequired(organizationId)).isTrue();
    }

    private String token(UUID userId) {
        return "Bearer " + jwtTokenService.issueAccessToken(userId).token();
    }

    private int audit(String action, UUID organization) {
        return jdbc.sql("""
                        SELECT COUNT(*) FROM app.audit_event
                        WHERE action = :action AND (CAST(:org AS uuid) IS NULL OR organization_id = :org)
                          AND (actor_user_id = :member OR actor_user_id = :admin)
                        """)
                .param("action", action)
                .param("org", organization)
                .param("member", memberId)
                .param("admin", adminId)
                .query(Integer.class)
                .single();
    }
}
