package com.loctell.businessledger.server.identity.api;

import com.loctell.businessledger.server.identity.session.SessionTokenService;
import com.loctell.businessledger.server.notification.DeviceRegistrationService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthTokenController {

    private final SessionTokenService sessionTokenService;
    private final CurrentUserProvider currentUserProvider;
    private final DeviceRegistrationService deviceRegistrationService;

    public AuthTokenController(
            SessionTokenService sessionTokenService,
            CurrentUserProvider currentUserProvider,
            DeviceRegistrationService deviceRegistrationService) {
        this.sessionTokenService = sessionTokenService;
        this.currentUserProvider = currentUserProvider;
        this.deviceRegistrationService = deviceRegistrationService;
    }

    @PostMapping(path = "/token/refresh", produces = MediaType.APPLICATION_JSON_VALUE)
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        SessionTokenService.SessionTokens tokens = sessionTokenService.rotateRefreshToken(request.refreshToken());
        return TokenResponse.from(tokens);
    }

    /**
     * Ends this session. A phone also sends the device id it got from {@code PUT /api/v1/me/devices}, so it stops
     * receiving push notifications for the person who signed out.
     */
    @PostMapping(path = "/logout", produces = MediaType.APPLICATION_JSON_VALUE)
    public TokenResponse logout(@Valid @RequestBody LogoutRequest request) {
        UUID userId = currentUserProvider.requireUserId();
        sessionTokenService.revokeCurrentRefreshToken(request.refreshToken());
        if (request.deviceId() != null) {
            deviceRegistrationService.remove(userId, request.deviceId(), "signed out");
        }
        return new TokenResponse(null, null, null, null, null);
    }

    public record RefreshRequest(@NotBlank String refreshToken) {}

    public record LogoutRequest(@NotBlank String refreshToken, UUID deviceId) {}
}
