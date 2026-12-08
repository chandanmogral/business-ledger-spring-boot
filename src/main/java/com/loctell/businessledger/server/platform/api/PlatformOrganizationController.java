package com.loctell.businessledger.server.platform.api;

import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.platform.PlatformOrganizationService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/platform/organizations")
public class PlatformOrganizationController {

    private final PlatformOrganizationService platformOrganizationService;
    private final CurrentUserProvider currentUserProvider;

    public PlatformOrganizationController(
            PlatformOrganizationService platformOrganizationService, CurrentUserProvider currentUserProvider) {
        this.platformOrganizationService = platformOrganizationService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<PlatformOrganizationService.OrganizationMetadata> list() {
        return platformOrganizationService.list(currentUserProvider.requireUserId());
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public PlatformOrganizationService.CreatedOrganization create(@Valid @RequestBody CreateOrganizationRequest body) {
        return platformOrganizationService.create(
                currentUserProvider.requireUserId(),
                body.name(),
                body.slug(),
                body.adminEmail(),
                body.adminDisplayName());
    }

    @PatchMapping(path = "/{organizationId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public PlatformOrganizationService.OrganizationMetadata update(
            @PathVariable UUID organizationId, @Valid @RequestBody UpdateOrganizationRequest body) {
        return platformOrganizationService.update(
                currentUserProvider.requireUserId(), organizationId, body.name(), body.status());
    }

    public record CreateOrganizationRequest(
            @NotBlank String name,
            @NotBlank String slug,
            @NotBlank String adminEmail,
            @NotBlank String adminDisplayName) {}

    public record UpdateOrganizationRequest(@NotBlank String name, @NotNull OrganizationStatus status) {}
}
