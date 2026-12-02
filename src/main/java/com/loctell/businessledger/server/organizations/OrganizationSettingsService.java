package com.loctell.businessledger.server.organizations;

import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.reports.OrganizationTimezoneSupport;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class OrganizationSettingsService {

    private final AuthorizationService authorizationService;
    private final OrganizationRepository organizationRepository;

    public OrganizationSettingsService(
            AuthorizationService authorizationService, OrganizationRepository organizationRepository) {
        this.authorizationService = authorizationService;
        this.organizationRepository = organizationRepository;
    }

    public OrganizationTimezoneView getTimezone(UUID callerId, UUID organizationId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        return new OrganizationTimezoneView(organizationRepository.findTimezoneOrDefault(organizationId));
    }

    public OrganizationTimezoneView updateTimezone(UUID callerId, UUID organizationId, String timezone) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        var org =
                organizationRepository
                        .findById(organizationId)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (org.status() != OrganizationStatus.ACTIVE) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        String canonical = OrganizationTimezoneSupport.parseZoneId(timezone).getId();
        organizationRepository.updateTimezone(organizationId, canonical);
        return new OrganizationTimezoneView(canonical);
    }

    public record OrganizationTimezoneView(String timezone) {}
}