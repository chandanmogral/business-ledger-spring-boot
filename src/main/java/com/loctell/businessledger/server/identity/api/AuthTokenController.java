package com.loctell.businessledger.server.identity.api;

import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthTokenController {

    private final SessionTokenService sessionTokenService;
    private final CurrentUserProvider currentUserProvider;

    public AuthTokenController(SessionTokenService sessionTokenService, CurrentUserProvider currentUserProvider) {
        this.sessionTokenService = sessionTokenService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping(path = "/token/refresh", produces = MediaType.APPLICATION_JSON_VALUE)
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        SessionTokenService.SessionTokens tokens = sessionTokenService.rotateRefreshToken(request.refreshToken());
        return TokenResponse.from(tokens);
    }

    @PostMapping(path = "/logout", produces = MediaType.APPLICATION_JSON_VALUE)
    public TokenResponse logout(@Valid @RequestBody LogoutRequest request) {
        currentUserProvider.requireUserId();
        sessionTokenService.revokeCurrentRefreshToken(request.refreshToken());
        return new TokenResponse(null, null, null, null, null);
    }

    public record RefreshRequest(@NotBlank String refreshToken) {}

    public record LogoutRequest(@NotBlank String refreshToken) {}
}