package com.loctell.businessledger.server.organizations;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.persistence.OrganizationConfigurationRepository;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Organization configuration shown on the Settings page. Organization admins only: members never see or change it.
 * The timezone is enforced today; ledger-logger entry approval is stored and audited, with enforcement in the
 * posting path to follow.
 */
@Service
public class OrganizationConfigurationService {

    private final AuthorizationService authorizationService;
    private final OrganizationRepository organizationRepository;
    private final OrganizationConfigurationRepository configurationRepository;
    private final OrganizationSettingsService settingsService;
    private final AuditEventRepository auditEventRepository;

    public OrganizationConfigurationService(
            AuthorizationService authorizationService,
            OrganizationRepository organizationRepository,
            OrganizationConfigurationRepository configurationRepository,
            OrganizationSettingsService settingsService,
            AuditEventRepository auditEventRepository) {
        this.authorizationService = authorizationService;
        this.organizationRepository = organizationRepository;
        this.configurationRepository = configurationRepository;
        this.settingsService = settingsService;
        this.auditEventRepository = auditEventRepository;
    }

    public ConfigurationView get(UUID callerId, UUID organizationId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        return view(organizationId);
    }

    /** Applies each field that is present; absent fields keep their value. Every change is audited. */
    @Transactional
    public ConfigurationView update(UUID callerId, UUID organizationId, String timezone, Boolean approvalRequired) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        var org = organizationRepository
                .findById(organizationId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (org.status() != OrganizationStatus.ACTIVE) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        if (timezone != null) {
            String before = organizationRepository.findTimezoneOrDefault(organizationId);
            String after = settingsService.updateTimezone(callerId, organizationId, timezone).timezone();
            if (!after.equals(before)) {
                auditEventRepository.recordWithDetail(
                        callerId, organizationId, "ORGANIZATION_TIMEZONE_UPDATED", "organization",
                        organizationId.toString(), "timezone", before + "->" + after);
            }
        }
        if (approvalRequired != null) {
            boolean before = configurationRepository.isLedgerLoggerEntryApprovalRequired(organizationId);
            if (before != approvalRequired) {
                configurationRepository.saveLedgerLoggerEntryApprovalRequired(organizationId, approvalRequired, callerId);
                auditEventRepository.recordWithDetail(
                        callerId, organizationId, "ORGANIZATION_ENTRY_APPROVAL_UPDATED", "organization",
                        organizationId.toString(), "ledgerLoggerEntryApprovalRequired", before + "->" + approvalRequired);
            }
        }
        return view(organizationId);
    }

    private ConfigurationView view(UUID organizationId) {
        var configuration = configurationRepository.findOrDefault(organizationId);
        return new ConfigurationView(
                organizationRepository.findTimezoneOrDefault(organizationId),
                configuration.ledgerLoggerEntryApprovalRequired(),
                false,
                configuration.updatedAt());
    }

    /**
     * {@code entryApprovalEnforced} is false until the posting path honours the approval flag, so the page can say
     * plainly that the setting is saved but not yet applied.
     */
    public record ConfigurationView(
            String timezone,
            boolean ledgerLoggerEntryApprovalRequired,
            boolean entryApprovalEnforced,
            Instant updatedAt) {}
}
