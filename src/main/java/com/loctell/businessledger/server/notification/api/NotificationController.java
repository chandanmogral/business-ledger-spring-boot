package com.loctell.businessledger.server.notification.api;

import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.notification.NotificationService;
import com.loctell.businessledger.server.notification.persistence.NotificationRepository;
import com.loctell.businessledger.server.notification.NotificationSettingsService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** The caller's notification inbox, and the organization's notification switches (ADR-0005). */
@RestController
@RequestMapping("/api/v1/organizations/{organizationId}")
public class NotificationController {

    private final NotificationService notificationService;
    private final NotificationSettingsService settingsService;
    private final CurrentUserProvider currentUserProvider;

    public NotificationController(
            NotificationService notificationService,
            NotificationSettingsService settingsService,
            CurrentUserProvider currentUserProvider) {
        this.notificationService = notificationService;
        this.settingsService = settingsService;
        this.currentUserProvider = currentUserProvider;
    }

    /**
     * The caller's notifications, newest first, with the unread count. {@code view}: {@code active} (default, not
     * cleared: the bell), {@code cleared}, or {@code all}. {@code before} pages back.
     */
    @GetMapping(path = "/notifications", produces = MediaType.APPLICATION_JSON_VALUE)
    public NotificationService.Inbox recent(
            @PathVariable UUID organizationId,
            @RequestParam(required = false) String view,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant before,
            @RequestParam(required = false) Integer limit) {
        return notificationService.list(currentUserProvider.requireUserId(), organizationId, parseView(view), before, limit);
    }

    @PostMapping(path = "/notifications/{notificationId}/clear", produces = MediaType.APPLICATION_JSON_VALUE)
    public NotificationService.Inbox clear(@PathVariable UUID organizationId, @PathVariable UUID notificationId) {
        return notificationService.clear(currentUserProvider.requireUserId(), organizationId, notificationId);
    }

    @PostMapping(path = "/notifications/clear-all", produces = MediaType.APPLICATION_JSON_VALUE)
    public NotificationService.Inbox clearAll(@PathVariable UUID organizationId) {
        return notificationService.clearAll(currentUserProvider.requireUserId(), organizationId);
    }

    private static NotificationRepository.View parseView(String view) {
        if (view == null || view.isBlank() || view.equalsIgnoreCase("active")) {
            return NotificationRepository.View.ACTIVE;
        }
        if (view.equalsIgnoreCase("cleared")) {
            return NotificationRepository.View.CLEARED;
        }
        if (view.equalsIgnoreCase("all")) {
            return NotificationRepository.View.ALL;
        }
        throw LedgerValidationException.badRequest("Unknown notification view");
    }

    @PostMapping(path = "/notifications/{notificationId}/read", produces = MediaType.APPLICATION_JSON_VALUE)
    public NotificationService.Inbox markRead(@PathVariable UUID organizationId, @PathVariable UUID notificationId) {
        return notificationService.markRead(currentUserProvider.requireUserId(), organizationId, notificationId);
    }

    @PostMapping(path = "/notifications/read-all", produces = MediaType.APPLICATION_JSON_VALUE)
    public NotificationService.Inbox markAllRead(@PathVariable UUID organizationId) {
        return notificationService.markAllRead(currentUserProvider.requireUserId(), organizationId);
    }

    /** Organization admins only. */
    @GetMapping(path = "/settings/notifications", produces = MediaType.APPLICATION_JSON_VALUE)
    public NotificationSettingsService.SettingsView settings(@PathVariable UUID organizationId) {
        return settingsService.get(currentUserProvider.requireUserId(), organizationId);
    }

    /** Organization admins only. Every field is optional; absent ones keep their value. */
    @PatchMapping(
            path = "/settings/notifications",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public NotificationSettingsService.SettingsView updateSettings(
            @PathVariable UUID organizationId, @RequestBody UpdateSettingsRequest body) {
        return settingsService.update(currentUserProvider.requireUserId(), organizationId, body.enabled(), body.types());
    }

    public record UpdateSettingsRequest(Boolean enabled, Map<String, Boolean> types) {}
}
