package com.loctell.businessledger.server.business.api;

import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.MembershipRow;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.shared.security.CurrentUserProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

    public BusinessController(
            CurrentUserProvider currentUserProvider,
            OrganizationMembershipRepository membershipRepository,
            AuthorizationService authorizationService,
            BusinessRepository businessRepository) {
        this.currentUserProvider = currentUserProvider;
        this.membershipRepository = membershipRepository;
        this.authorizationService = authorizationService;
        this.businessRepository = businessRepository;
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

  @GetMapping(path = "/{businessId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public BusinessView get(@PathVariable UUID organizationId, @PathVariable UUID businessId) {
        UUID userId = currentUserProvider.requireUserId();
        authorizationService.requireBusinessRead(userId, organizationId, businessId);
        var business = businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        return new BusinessView(business.id(), business.name(), business.status().name());
    }

    public record BusinessView(UUID businessId, String name, String status) {}
}