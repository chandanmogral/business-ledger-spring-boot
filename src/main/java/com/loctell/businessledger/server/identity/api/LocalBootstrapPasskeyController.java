package com.loctell.businessledger.server.identity.api;

import com.loctell.businessledger.server.identity.webauthn.WebAuthnOriginResolver;
import com.loctell.businessledger.server.identity.bootstrap.LocalBootstrapEnrollmentService;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@Profile("local")
@RequestMapping("/api/v1/auth/passkey/local-bootstrap")
public class LocalBootstrapPasskeyController {

    public static final String BOOTSTRAP_TOKEN_HEADER = "X-Local-Only-Bootstrap-Token";

    private final LocalBootstrapEnrollmentService enrollmentService;
    private final WebAuthnPasskeyService webAuthnPasskeyService;
    private final SessionTokenService sessionTokenService;

    public LocalBootstrapPasskeyController(
            LocalBootstrapEnrollmentService enrollmentService,
            WebAuthnPasskeyService webAuthnPasskeyService,
            SessionTokenService sessionTokenService) {
        this.enrollmentService = enrollmentService;
        this.webAuthnPasskeyService = webAuthnPasskeyService;
        this.sessionTokenService = sessionTokenService;
    }

    @PostMapping(path = "/register/options", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> bootstrapRegisterOptions(
            HttpServletRequest request,
            @RequestHeader(BOOTSTRAP_TOKEN_HEADER) String enrollmentToken,
            @Valid @RequestBody(required = false) RegisterOptionsRequest body) {
        UUID userId = enrollmentService.resolveBootstrapUserId(enrollmentToken);
        enrollmentService.assertEligibleForBootstrapRegistration(userId, enrollmentToken);
        return webAuthnPasskeyService.beginRegistration(
                userId, WebAuthnOriginResolver.ceremonyOriginHeader(request), body == null ? null : body.label());
    }

    @PostMapping(path = "/register/verify", produces = MediaType.APPLICATION_JSON_VALUE)
    public TokenResponse bootstrapRegisterVerify(
            @RequestHeader(BOOTSTRAP_TOKEN_HEADER) String enrollmentToken,
            @Valid @RequestBody RegisterVerifyRequest body) {
        UUID userId = enrollmentService.resolveBootstrapUserId(enrollmentToken);
        enrollmentService.assertEligibleForBootstrapRegistration(userId, enrollmentToken);
        webAuthnPasskeyService.finishRegistration(userId, body.challengeId(), body.attestation());
        enrollmentService.markEnrollmentConsumed(userId, enrollmentToken);
        return TokenResponse.from(sessionTokenService.issueForUser(userId));
    }

    public record RegisterOptionsRequest(String label) {}

    public record RegisterVerifyRequest(
            @NotNull UUID challengeId, @NotNull WebAuthnPasskeyService.RegistrationVerifyRequest attestation) {}
}