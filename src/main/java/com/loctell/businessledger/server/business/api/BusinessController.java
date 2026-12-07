package com.loctell.businessledger.server.business.api;

import com.loctell.businessledger.server.business.BusinessAdministrationService;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.MembershipRow;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/businesses")
public class BusinessController {

    private final CurrentUserProvider currentUserProvider;
    private final OrganizationMembershipRepository membershipRepository;
    private final AuthorizationService authorizationService;
    private final BusinessRepository businessRepository;
    private final BusinessAdministrationService businessAdministrationService;

    public BusinessController(
            CurrentUserProvider currentUserProvider,
            OrganizationMembershipRepository membershipRepository,
            AuthorizationService authorizationService,
            BusinessRepository businessRepository,
            BusinessAdministrationService businessAdministrationService) {
        this.currentUserProvider = currentUserProvider;
        this.membershipRepository = membershipRepository;
        this.authorizationService = authorizationService;
        this.businessRepository = businessRepository;
        this.businessAdministrationService = businessAdministrationService;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<BusinessView> list(@PathVariable UUID organizationId) {
        UUID userId = currentUserProvider.requireUserId();
        authorizationService.requireActiveMembership(userId, organizationId);
        MembershipRow membership = membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        boolean orgAdmin = membership.orgRole() == OrgRole.ORG_ADMIN;
        return businessRepository.listAccessibleToUser(organizationId, userId, orgAdmin).stream()
                .map(b -> new BusinessView(b.id(), b.name(), b.status().name()))
                .toList();
    }

    @GetMapping(path = "/managed", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<BusinessView> listManaged(@PathVariable UUID organizationId) {
        UUID userId = currentUserProvider.requireUserId();
        if (!businessAdministrationService.canAccessAdministration(userId, organizationId)) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        return businessAdministrationService.listManagedBusinesses(userId, organizationId).stream()
                .map(b -> new BusinessView(b.id(), b.name(), b.status().name()))
                .toList();
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public BusinessView create(
            @PathVariable UUID organizationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateBusinessRequest body) {
        UUID userId = currentUserProvider.requireUserId();
        var created =
                businessAdministrationService.createBusiness(
                        userId, organizationId, body.name(), requireIdempotencyKey(idempotencyKey));
        return new BusinessView(created.id(), created.name(), created.status().name());
    }

    @GetMapping(path = "/{businessId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public BusinessView get(@PathVariable UUID organizationId, @PathVariable UUID businessId) {
        UUID userId = currentUserProvider.requireUserId();
        authorizationService.requireBusinessRead(userId, organizationId, businessId);
        var business = businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        return new BusinessView(business.id(), business.name(), business.status().name());
    }

    @PatchMapping(path = "/{businessId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public BusinessView patch(
            @PathVariable UUID organizationId,
            @PathVariable UUID businessId,
            @Valid @RequestBody PatchBusinessRequest body) {
        UUID userId = currentUserProvider.requireUserId();
        if (body.name() != null && !body.name().isBlank()) {
            var updated =
                    businessAdministrationService.updateBusinessName(userId, organizationId, businessId, body.name());
            return new BusinessView(updated.id(), updated.name(), updated.status().name());
        }
        if (body.archive() != null && body.archive()) {
            var archived =
                    businessAdministrationService.archiveBusiness(
                            userId, organizationId, businessId, body.archiveReason());
            return new BusinessView(archived.id(), archived.name(), archived.status().name());
        }
        throw com.loctell.businessledger.server.ledger.LedgerValidationException.badRequest("No supported changes");
    }

    public record BusinessView(UUID businessId, String name, String status) {}

    public record CreateBusinessRequest(@NotBlank String name) {}

    public record PatchBusinessRequest(String name, Boolean archive, String archiveReason) {}

    public static String requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw com.loctell.businessledger.server.ledger.LedgerValidationException.badRequest(
                    "Idempotency-Key required");
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.length() < 8 || trimmed.length() > 200) {
            throw com.loctell.businessledger.server.ledger.LedgerValidationException.badRequest(
                    "Idempotency-Key required");
        }
        return trimmed;
    }
}