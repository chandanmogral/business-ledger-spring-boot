package com.loctell.businessledger.server.organizations.api;

import com.loctell.businessledger.server.identity.webauthn.WebAuthnOriginResolver;
import com.loctell.businessledger.server.identity.api.TokenResponse;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.organizations.invitations.InvitationOnboardingService;
import com.loctell.businessledger.server.organizations.invitations.OrganizationInvitationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth/invitation/onboard")
public class InvitationOnboardingController {

    private final InvitationOnboardingService onboardingService;

    public InvitationOnboardingController(InvitationOnboardingService onboardingService) {
        this.onboardingService = onboardingService;
    }

    @PostMapping(path = "/register/options", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> options(HttpServletRequest request, @Valid @RequestBody(required = false) OptionsBody body) {
        String token = requireToken(request);
        return onboardingService.beginOnboarding(token, WebAuthnOriginResolver.ceremonyOriginHeader(request), body == null ? null : body.label());
    }

    @PostMapping(path = "/register/verify", produces = MediaType.APPLICATION_JSON_VALUE)
    public TokenResponse verify(HttpServletRequest request, @Valid @RequestBody VerifyBody body) {
        String token = requireToken(request);
        return TokenResponse.from(onboardingService.finishOnboarding(token, body.challengeId(), body.attestation()));
    }

    private static String requireToken(HttpServletRequest request) {
        String token = request.getHeader(OrganizationInvitationService.INVITATION_TOKEN_HEADER);
        if (token == null || token.isBlank()) {
            throw com.loctell.businessledger.server.organizations.invitations.InvitationException.failed();
        }
        return token.trim();
    }

    public record OptionsBody(String label) {}

    public record VerifyBody(
            @NotNull UUID challengeId, @NotNull WebAuthnPasskeyService.RegistrationVerifyRequest attestation) {}
}