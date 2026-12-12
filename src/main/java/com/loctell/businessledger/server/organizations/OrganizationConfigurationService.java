package com.loctell.businessledger.server.organizations;

import com.loctell.businessledger.server.approvals.ApprovalPolicyService;
import com.loctell.businessledger.server.approvals.domain.ApprovalPolicy;
import com.loctell.businessledger.server.approvals.persistence.ApprovalPolicyRepository;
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
 * Holds the timezone, whether ledger-logger entries need approval, and the default approval rule (ADR-0004).
 */
@Service
public class OrganizationConfigurationService {

    private final AuthorizationService authorizationService;
    private final OrganizationRepository organizationRepository;
    private final OrganizationConfigurationRepository configurationRepository;
    private final OrganizationSettingsService settingsService;
    private final AuditEventRepository auditEventRepository;
    private final ApprovalPolicyService approvalPolicyService;
    private final ApprovalPolicyRepository approvalPolicyRepository;

    public OrganizationConfigurationService(
            AuthorizationService authorizationService,
            OrganizationRepository organizationRepository,
            OrganizationConfigurationRepository configurationRepository,
            OrganizationSettingsService settingsService,
            AuditEventRepository auditEventRepository,
            ApprovalPolicyService approvalPolicyService,
            ApprovalPolicyRepository approvalPolicyRepository) {
        this.authorizationService = authorizationService;
        this.organizationRepository = organizationRepository;
        this.configurationRepository = configurationRepository;
        this.settingsService = settingsService;
        this.auditEventRepository = auditEventRepository;
        this.approvalPolicyService = approvalPolicyService;
        this.approvalPolicyRepository = approvalPolicyRepository;
    }

    public ConfigurationView get(UUID callerId, UUID organizationId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        return view(organizationId);
    }

    /** Shorthand for a change to the timezone and the approval switch only. */
    @Transactional
    public ConfigurationView update(UUID callerId, UUID organizationId, String timezone, Boolean approvalRequired) {
        return update(callerId, organizationId, new ConfigurationChange(timezone, approvalRequired, null, null, null, null));
    }

    /** Applies each field that is present; absent fields keep their value. Every change is audited. */
    @Transactional
    public ConfigurationView update(UUID callerId, UUID organizationId, ConfigurationChange change) {
        String timezone = change.timezone();
        Boolean approvalRequired = change.ledgerLoggerEntryApprovalRequired();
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
        if (change.approvalApproverSource() != null
                || change.approvalQuorum() != null
                || change.approvalOrgAdminRequired() != null
                || change.approvalOrgAdminOverride() != null) {
            approvalPolicyService.updateOrganizationDefault(
                    callerId,
                    organizationId,
                    change.approvalApproverSource(),
                    change.approvalQuorum(),
                    change.approvalOrgAdminRequired(),
                    change.approvalOrgAdminOverride());
        }
        return view(organizationId);
    }

    private ConfigurationView view(UUID organizationId) {
        var configuration = configurationRepository.findOrDefault(organizationId);
        ApprovalPolicy policy = approvalPolicyRepository.findOrganizationDefault(organizationId);
        return new ConfigurationView(
                organizationRepository.findTimezoneOrDefault(organizationId),
                configuration.ledgerLoggerEntryApprovalRequired(),
                true,
                policy.approverSource().name(),
                policy.quorum().name(),
                policy.orgAdminRequired(),
                policy.orgAdminOverride(),
                configuration.updatedAt());
    }

    /**
     * {@code entryApprovalEnforced} is always true now that the posting path honours the flag; kept so older clients
     * stop showing their "not active yet" note. The approval fields are the organization default rule.
     */
    public record ConfigurationView(
            String timezone,
            boolean ledgerLoggerEntryApprovalRequired,
            boolean entryApprovalEnforced,
            String approvalApproverSource,
            String approvalQuorum,
            boolean approvalOrgAdminRequired,
            boolean approvalOrgAdminOverride,
            Instant updatedAt) {}

    public record ConfigurationChange(
            String timezone,
            Boolean ledgerLoggerEntryApprovalRequired,
            String approvalApproverSource,
            String approvalQuorum,
            Boolean approvalOrgAdminRequired,
            Boolean approvalOrgAdminOverride) {}
}
