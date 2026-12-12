package com.loctell.businessledger.server.organizations.api;

import com.loctell.businessledger.server.organizations.OrganizationConfigurationService;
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
    private final OrganizationConfigurationService configurationService;
    private final CurrentUserProvider currentUserProvider;

    public OrganizationSettingsController(
            OrganizationSettingsService settingsService,
            OrganizationConfigurationService configurationService,
            CurrentUserProvider currentUserProvider) {
        this.settingsService = settingsService;
        this.configurationService = configurationService;
        this.currentUserProvider = currentUserProvider;
    }

    /** Organization configuration for the Settings page. Organization admins only. */
    @GetMapping(path = "/configuration", produces = MediaType.APPLICATION_JSON_VALUE)
    public OrganizationConfigurationService.ConfigurationView getConfiguration(@PathVariable UUID organizationId) {
        return configurationService.get(currentUserProvider.requireUserId(), organizationId);
    }

    /** Changes the fields that are present. Organization admins only; every change is audited. */
    @PatchMapping(path = "/configuration", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public OrganizationConfigurationService.ConfigurationView updateConfiguration(
            @PathVariable UUID organizationId, @RequestBody UpdateConfigurationRequest body) {
        return configurationService.update(
                currentUserProvider.requireUserId(),
                organizationId,
                new OrganizationConfigurationService.ConfigurationChange(
                        body.timezone(),
                        body.ledgerLoggerEntryApprovalRequired(),
                        body.approvalApproverSource(),
                        body.approvalQuorum(),
                        body.approvalOrgAdminRequired(),
                        body.approvalOrgAdminOverride()));
    }

    public record UpdateConfigurationRequest(
            String timezone,
            Boolean ledgerLoggerEntryApprovalRequired,
            String approvalApproverSource,
            String approvalQuorum,
            Boolean approvalOrgAdminRequired,
            Boolean approvalOrgAdminOverride) {}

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