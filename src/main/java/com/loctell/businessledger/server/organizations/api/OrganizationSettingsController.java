package com.loctell.businessledger.server.organizations.api;

import com.loctell.businessledger.server.organizations.OrganizationSettingsService;
import com.loctell.businessledger.server.organizations.OrganizationSettingsService.OrganizationTimezoneView;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/settings")
public class OrganizationSettingsController {

    private final OrganizationSettingsService settingsService;
    private final CurrentUserProvider currentUserProvider;

    public OrganizationSettingsController(
            OrganizationSettingsService settingsService, CurrentUserProvider currentUserProvider) {
        this.settingsService = settingsService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(path = "/timezone", produces = MediaType.APPLICATION_JSON_VALUE)
    public TimezoneResponse getTimezone(@PathVariable UUID organizationId) {
        OrganizationTimezoneView view =
                settingsService.getTimezone(currentUserProvider.requireUserId(), organizationId);
        return new TimezoneResponse(view.timezone());
    }

    @PatchMapping(path = "/timezone", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public TimezoneResponse updateTimezone(
            @PathVariable UUID organizationId, @Valid @RequestBody UpdateTimezoneRequest body) {
        OrganizationTimezoneView view =
                settingsService.updateTimezone(
                        currentUserProvider.requireUserId(), organizationId, body.timezone());
        return new TimezoneResponse(view.timezone());
    }

    public record UpdateTimezoneRequest(@NotBlank String timezone) {}

    public record TimezoneResponse(String timezone) {}
}