package com.loctell.businessledger.server.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.identity.session.JwtTokenService;
import com.loctell.businessledger.server.support.PostgresIntegrationSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Onboarding choices (walkthrough done, reminders muted) are per user and survive new sessions. */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OnboardingPreferenceIntegrationTest extends PostgresIntegrationSupport {

    @Autowired AppUserRepository appUserRepository;
    @Autowired JwtTokenService jwtTokenService;
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void choicesStartUnsetAreSavedPerUserAndCanBeCleared() throws Exception {
        UUID alice = user("alice");
        UUID bob = user("bob");
        JsonNode initial = me(alice).get("onboarding");
        assertThat(initial.get("tourCompleted").asBoolean()).isFalse();
        assertThat(initial.get("passwordReminderMuted").asBoolean()).isFalse();
        assertThat(initial.get("passkeyReminderMuted").asBoolean()).isFalse();
        assertThat(initial.get("hasPasskey").asBoolean()).isFalse();

        JsonNode saved = update(alice, "{\"tourCompleted\":true,\"passkeyReminderMuted\":true}");
        assertThat(saved.get("tourCompleted").asBoolean()).isTrue();
        assertThat(saved.get("passkeyReminderMuted").asBoolean()).isTrue();
        assertThat(saved.get("passwordReminderMuted").asBoolean()).isFalse();

        // A new token stands in for a later sign-in.
        JsonNode later = me(alice).get("onboarding");
        assertThat(later.get("tourCompleted").asBoolean()).isTrue();
        assertThat(later.get("passkeyReminderMuted").asBoolean()).isTrue();
        assertThat(me(bob).get("onboarding").get("tourCompleted").asBoolean()).as("other users unaffected").isFalse();

        JsonNode cleared = update(alice, "{\"passkeyReminderMuted\":false,\"passwordReminderMuted\":true}");
        assertThat(cleared.get("passkeyReminderMuted").asBoolean()).isFalse();
        assertThat(cleared.get("passwordReminderMuted").asBoolean()).isTrue();
        assertThat(cleared.get("tourCompleted").asBoolean()).as("absent flag kept").isTrue();
    }

    @Test
    void requiresSignIn() throws Exception {
        mockMvc.perform(post("/api/v1/me/onboarding").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    private JsonNode me(UUID userId) throws Exception {
        String json = mockMvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + token(userId)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(json);
    }

    private JsonNode update(UUID userId, String body) throws Exception {
        String json = mockMvc.perform(post("/api/v1/me/onboarding")
                        .header("Authorization", "Bearer " + token(userId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(json);
    }

    private String token(UUID userId) {
        return jwtTokenService.issueAccessToken(userId).token();
    }

    private UUID user(String prefix) {
        String run = UUID.randomUUID().toString().substring(0, 8);
        return appUserRepository.insert(prefix + "-" + run + "@example.com", prefix, UserStatus.ACTIVE).id();
    }
}
