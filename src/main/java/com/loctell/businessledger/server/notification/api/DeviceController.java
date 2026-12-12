package com.loctell.businessledger.server.notification.api;

import com.loctell.businessledger.server.notification.DeviceRegistrationService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** The caller's devices for push notifications (ADR-0005, phase 3). */
@RestController
@RequestMapping("/api/v1/me/devices")
public class DeviceController {

    private final DeviceRegistrationService deviceService;
    private final CurrentUserProvider currentUserProvider;

    public DeviceController(DeviceRegistrationService deviceService, CurrentUserProvider currentUserProvider) {
        this.deviceService = deviceService;
        this.currentUserProvider = currentUserProvider;
    }

    /**
     * Registers this device's FCM token, or refreshes it. Call after sign-in and whenever FCM issues a new token. Keep
     * the returned id: send it on sign-out (or to {@code DELETE}) so this device stops receiving pushes.
     */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public DeviceRegistrationService.DeviceView register(@RequestBody RegisterDeviceRequest body) {
        return deviceService.register(
                currentUserProvider.requireUserId(), body.token(), body.platform(), body.appVersion(), body.label());
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<DeviceRegistrationService.DeviceView> list() {
        return deviceService.list(currentUserProvider.requireUserId());
    }

    @DeleteMapping("/{deviceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID deviceId) {
        deviceService.remove(currentUserProvider.requireUserId(), deviceId, "removed");
    }

    public record RegisterDeviceRequest(String token, String platform, String appVersion, String label) {}
}
