package com.loctell.businessledger.server.identity.api;

import com.loctell.businessledger.server.identity.webauthn.WebAuthnOriginResolver;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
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
@RequestMapping("/api/v1/auth/passkey")
public class AuthPasskeyController {

    private final WebAuthnPasskeyService webAuthnPasskeyService;
    private final CurrentUserProvider currentUserProvider;

    public AuthPasskeyController(WebAuthnPasskeyService webAuthnPasskeyService, CurrentUserProvider currentUserProvider) {
        this.webAuthnPasskeyService = webAuthnPasskeyService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping(path = "/authenticate/options", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> authenticateOptions(HttpServletRequest request) {
        return webAuthnPasskeyService.beginAuthentication(WebAuthnOriginResolver.ceremonyOriginHeader(request));
    }

    @PostMapping(path = "/authenticate/verify", produces = MediaType.APPLICATION_JSON_VALUE)
    public TokenResponse authenticateVerify(@Valid @RequestBody AuthenticateVerifyRequest body) {
        SessionTokenService.SessionTokens tokens =
                webAuthnPasskeyService.finishAuthentication(body.challengeId(), body.assertion());
        return TokenResponse.from(tokens);
    }

    @PostMapping(path = "/register/options", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> registerOptions(
            HttpServletRequest request, @Valid @RequestBody(required = false) RegisterOptionsRequest body) {
        UUID userId = currentUserProvider.requireUserId();
        return webAuthnPasskeyService.beginRegistration(userId, WebAuthnOriginResolver.ceremonyOriginHeader(request), body == null ? null : body.label());
    }

    @PostMapping(path = "/register/verify", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, String> registerVerify(@Valid @RequestBody RegisterVerifyRequest body) {
        UUID userId = currentUserProvider.requireUserId();
        webAuthnPasskeyService.finishRegistration(userId, body.challengeId(), body.attestation());
        return Map.of("status", "REGISTERED");
    }

    public record AuthenticateVerifyRequest(
            @NotNull UUID challengeId, @NotNull WebAuthnPasskeyService.AuthenticationVerifyRequest assertion) {}

    public record RegisterOptionsRequest(String label) {}

    public record RegisterVerifyRequest(
            @NotNull UUID challengeId, @NotNull WebAuthnPasskeyService.RegistrationVerifyRequest attestation) {}
}