package com.loctell.businessledger.server.notification;

import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.notification.persistence.DevicePushTokenRepository;
import com.loctell.businessledger.server.notification.persistence.DevicePushTokenRepository.DeviceRow;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A signed-in person's devices for push notifications (ADR-0005, phase 3). The app registers its FCM token after
 * sign-in and on every token refresh, and removes it on sign-out. Tokens are never returned by the API.
 */
@Service
public class DeviceRegistrationService {

    static final int TOKEN_MAX = 4096;
    static final int TEXT_MAX = 100;
    static final Set<String> PLATFORMS = Set.of("ANDROID", "IOS", "WEB");

    private final DevicePushTokenRepository deviceRepository;
    private final AuthorizationService authorizationService;

    public DeviceRegistrationService(DevicePushTokenRepository deviceRepository, AuthorizationService authorizationService) {
        this.deviceRepository = deviceRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional
    public DeviceView register(UUID callerId, String token, String platform, String appVersion, String label) {
        authorizationService.requireActiveUser(callerId);
        String cleanToken = token == null ? "" : token.trim();
        if (cleanToken.isEmpty() || cleanToken.length() > TOKEN_MAX || cleanToken.chars().anyMatch(Character::isWhitespace)) {
            throw LedgerValidationException.badRequest("A valid push token is required");
        }
        String cleanPlatform = platform == null ? "" : platform.trim().toUpperCase(java.util.Locale.ROOT);
        if (!PLATFORMS.contains(cleanPlatform)) {
            throw LedgerValidationException.badRequest("Platform must be ANDROID, IOS or WEB");
        }
        return toView(deviceRepository.upsert(callerId, cleanToken, cleanPlatform, shortText(appVersion), shortText(label)));
    }

    public List<DeviceView> list(UUID callerId) {
        authorizationService.requireActiveUser(callerId);
        return deviceRepository.listActiveForUser(callerId).stream().map(DeviceRegistrationService::toView).toList();
    }

    /** Stops pushes to one of the caller's devices. Unknown or someone else's id: nothing changes. */
    @Transactional
    public void remove(UUID callerId, UUID deviceId, String reason) {
        deviceRepository.revokeForUser(callerId, deviceId, reason);
    }

    private static String shortText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim().replaceAll("[\\r\\n\\t]", " ");
        return trimmed.length() > TEXT_MAX ? trimmed.substring(0, TEXT_MAX) : trimmed;
    }

    private static DeviceView toView(DeviceRow row) {
        return new DeviceView(row.id(), row.platform(), row.appVersion(), row.label(), row.createdAt(), row.lastSeenAt());
    }

    /** Never includes the token itself. */
    public record DeviceView(UUID id, String platform, String appVersion, String label, Instant createdAt, Instant lastSeenAt) {}
}
