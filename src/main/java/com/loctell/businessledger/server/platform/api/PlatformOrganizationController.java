package com.loctell.businessledger.server.platform.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.platform.PlatformOrganizationService;
import com.loctell.businessledger.server.shared.json.ExactLongPaiseDeserializer;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Platform-admin organization management. Name, slug and the first administrator's username are fixed after
 * registration. There is deliberately no endpoint that reverses a permanent block.
 */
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
    public List<PlatformOrganizationService.PlatformOrganization> list() {
        return platformOrganizationService.list(currentUserProvider.requireUserId());
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public PlatformOrganizationService.CreatedOrganization create(@Valid @RequestBody CreateOrganizationRequest body) {
        return platformOrganizationService.create(currentUserProvider.requireUserId(), body.toCommand());
    }

    @GetMapping(path = "/{organizationId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public PlatformOrganizationService.PlatformOrganizationDetail detail(@PathVariable UUID organizationId) {
        return platformOrganizationService.detail(currentUserProvider.requireUserId(), organizationId);
    }

    /** Replaces the editable details. Name, slug and the administrator's username cannot be sent or changed. */
    @PutMapping(path = "/{organizationId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public PlatformOrganizationService.PlatformOrganizationDetail updateDetails(
            @PathVariable UUID organizationId, @Valid @RequestBody UpdateDetailsRequest body) {
        return platformOrganizationService.updateDetails(
                currentUserProvider.requireUserId(), organizationId, body.toCommand());
    }

    /** Suspend or reactivate (reversible). */
    @PatchMapping(path = "/{organizationId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public PlatformOrganizationService.PlatformOrganization updateStatus(
            @PathVariable UUID organizationId, @Valid @RequestBody UpdateStatusRequest body) {
        return platformOrganizationService.updateStatus(currentUserProvider.requireUserId(), organizationId, body.status());
    }

    @PostMapping(path = "/{organizationId}/permanent-block", produces = MediaType.APPLICATION_JSON_VALUE)
    public PlatformOrganizationService.PlatformOrganization permanentlyBlock(
            @PathVariable UUID organizationId, @Valid @RequestBody PermanentBlockRequest body) {
        return platformOrganizationService.permanentlyBlock(
                currentUserProvider.requireUserId(), organizationId, body.reason(), body.confirmSlug());
    }

    public record AddressRequest(
            String addressLine1, String addressLine2, String city, String stateRegion, String postalCode, String country) {

        PlatformOrganizationService.AddressInput toInput() {
            return new PlatformOrganizationService.AddressInput(
                    addressLine1, addressLine2, city, stateRegion, postalCode, country);
        }
    }

    public record BillingRequest(
            LocalDate billDate,
            String billingEmail,
            LocalDate paidThroughDate,
            @JsonDeserialize(using = ExactLongPaiseDeserializer.class) Long billingAmountMinor,
            @JsonDeserialize(using = ExactLongPaiseDeserializer.class) Long pendingAmountMinor,
            String currency,
            String managerName) {

        PlatformOrganizationService.BillingInput toInput() {
            return new PlatformOrganizationService.BillingInput(
                    billDate, billingEmail, paidThroughDate, billingAmountMinor, pendingAmountMinor, currency, managerName);
        }
    }

    /** {@link #toString()} is redacted: the password must never reach a log line. */
    public record FirstAdminRequest(
            String firstName, String lastName, String phone, String email, String username, String password) {
        @Override
        public String toString() {
            return "FirstAdminRequest[username=" + username + ", password=<redacted>]";
        }
    }

    public record AdminContactRequest(String firstName, String lastName, String phone, String email) {}

    /**
     * Password confirmation is a browser-only check and has no field here. The BFF forwards only allowlisted
     * fields; anything else that reaches this API is ignored by deserialization and never stored or echoed.
     */
    public record CreateOrganizationRequest(
            @NotBlank String name,
            @NotBlank String slug,
            @NotNull AddressRequest address,
            BillingRequest billing,
            @NotNull FirstAdminRequest firstAdmin) {

        PlatformOrganizationService.RegistrationCommand toCommand() {
            return new PlatformOrganizationService.RegistrationCommand(
                    name,
                    slug,
                    address.toInput(),
                    billing == null ? null : billing.toInput(),
                    new PlatformOrganizationService.FirstAdminInput(
                            firstAdmin.firstName(),
                            firstAdmin.lastName(),
                            firstAdmin.phone(),
                            firstAdmin.email(),
                            firstAdmin.username(),
                            firstAdmin.password()));
        }
    }

    public record UpdateDetailsRequest(
            @NotNull AddressRequest address, BillingRequest billing, AdminContactRequest primaryAdmin) {

        PlatformOrganizationService.DetailsCommand toCommand() {
            return new PlatformOrganizationService.DetailsCommand(
                    address.toInput(),
                    billing == null ? null : billing.toInput(),
                    primaryAdmin == null
                            ? null
                            : new PlatformOrganizationService.AdminContactInput(
                                    primaryAdmin.firstName(), primaryAdmin.lastName(), primaryAdmin.phone(), primaryAdmin.email()));
        }
    }

    public record UpdateStatusRequest(@NotNull OrganizationStatus status) {}

    public record PermanentBlockRequest(@NotBlank String reason, @NotBlank String confirmSlug) {}
}
