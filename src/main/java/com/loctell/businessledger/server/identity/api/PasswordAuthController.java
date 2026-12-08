package com.loctell.businessledger.server.identity.api;

import com.loctell.businessledger.server.identity.password.PasswordAuthenticationService;
import com.loctell.businessledger.server.identity.password.PasswordChangeService;
import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.identity.webauthn.WebAuthnPasskeyService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth/password")
public class PasswordAuthController {

    private final PasswordAuthenticationService passwordAuthenticationService;
    private final PasswordChangeService passwordChangeService;

    public PasswordAuthController(
            PasswordAuthenticationService passwordAuthenticationService, PasswordChangeService passwordChangeService) {
        this.passwordAuthenticationService = passwordAuthenticationService;
        this.passwordChangeService = passwordChangeService;
    }

    @PostMapping(path = "/login", produces = MediaType.APPLICATION_JSON_VALUE)
    public PasswordLoginResponse login(@Valid @RequestBody PasswordLoginRequest body) {
        var result =
                passwordAuthenticationService.authenticate(body.username(), body.organizationSlug(), body.password());
        SessionTokenService.SessionTokens tokens = result.tokens();
        return new PasswordLoginResponse(
                tokens.accessToken(),
                tokens.accessExpiresAt(),
                tokens.refreshToken(),
                tokens.refreshExpiresAt(),
                tokens.refreshTokenFamilyId(),
                result.passwordChangeRequired(),
                result.realm());
    }

    @PostMapping(path = "/change", produces = MediaType.APPLICATION_JSON_VALUE)
    public TokenResponse change(@Valid @RequestBody PasswordChangeRequest body) {
        var tokens =
                passwordChangeService.changePassword(
                        body.currentPassword(), body.newPassword(), body.passkeyChallengeId(), body.passkeyAssertion());
        return TokenResponse.from(tokens);
    }

    public record PasswordLoginRequest(@NotBlank String username, @NotBlank String organizationSlug, @NotBlank String password) {}

    public record PasswordChangeRequest(
            String currentPassword,
            @NotBlank String newPassword,
            UUID passkeyChallengeId,
            WebAuthnPasskeyService.AuthenticationVerifyRequest passkeyAssertion) {}

    public record PasswordLoginResponse(
            String accessToken,
            Instant accessExpiresAt,
            String refreshToken,
            Instant refreshExpiresAt,
            UUID refreshTokenFamilyId,
            boolean passwordChangeRequired,
            String realm) {}
}
