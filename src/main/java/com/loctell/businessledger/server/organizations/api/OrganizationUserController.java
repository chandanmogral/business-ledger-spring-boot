package com.loctell.businessledger.server.organizations.api;

import com.loctell.businessledger.server.business.api.BusinessController;
import com.loctell.businessledger.server.organizations.OrganizationUserService;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/users")
public class OrganizationUserController {

    private final OrganizationUserService organizationUserService;
    private final CurrentUserProvider currentUserProvider;

    public OrganizationUserController(
            OrganizationUserService organizationUserService, CurrentUserProvider currentUserProvider) {
        this.organizationUserService = organizationUserService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<OrganizationUserService.DirectoryUser> list(@PathVariable UUID organizationId) {
        return organizationUserService.list(currentUserProvider.requireUserId(), organizationId);
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public OrganizationUserService.ProvisionedUser create(
            @PathVariable UUID organizationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ProvisionUserRequest body) {
        return organizationUserService.provision(
                currentUserProvider.requireUserId(),
                organizationId,
                new OrganizationUserService.ProvisionCommand(
                        body.firstName(),
                        body.lastName(),
                        body.phonePrimary(),
                        body.phoneSecondary(),
                        body.email(),
                        body.addressLine1(),
                        body.addressLine2(),
                        body.city(),
                        body.stateRegion(),
                        body.postalCode(),
                        body.username(),
                        body.password(),
                        body.assignments().stream()
                                .map(row -> new OrganizationUserService.AssignmentCommand(
                                        row.businessId(), row.role(), row.ledgerIds()))
                                .toList()),
                BusinessController.requireIdempotencyKey(idempotencyKey));
    }

    public record ProvisionUserRequest(
            @NotBlank String firstName,
            @NotBlank String lastName,
            @NotBlank String phonePrimary,
            String phoneSecondary,
            @NotBlank String email,
            @NotBlank String addressLine1,
            String addressLine2,
            @NotBlank String city,
            @NotBlank String stateRegion,
            @NotBlank String postalCode,
            @NotBlank String username,
            @NotBlank String password,
            @NotEmpty List<@Valid AssignmentRequest> assignments) {}

    public record AssignmentRequest(
            @NotNull UUID businessId, @NotBlank String role, @NotEmpty List<UUID> ledgerIds) {}
}
