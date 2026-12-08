package com.loctell.businessledger.server.platform;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.identity.password.PasswordPolicy;
import com.loctell.businessledger.server.ledger.LedgerValidationException;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import com.loctell.businessledger.server.organizations.invitations.OrganizationInvitationService;
import com.loctell.businessledger.server.organizations.persistence.OrganizationRepository;
import com.loctell.businessledger.server.shared.config.InvitationProperties;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@Service
public class PlatformOrganizationService {

    private final AuthorizationService authorizationService;
    private final OrganizationRepository organizationRepository;
    private final OrganizationInvitationService invitationService;
    private final AuditEventRepository auditEventRepository;
    private final InvitationProperties invitationProperties;

    public PlatformOrganizationService(
            AuthorizationService authorizationService,
            OrganizationRepository organizationRepository,
            OrganizationInvitationService invitationService,
            AuditEventRepository auditEventRepository,
            InvitationProperties invitationProperties) {
        this.authorizationService = authorizationService;
        this.organizationRepository = organizationRepository;
        this.invitationService = invitationService;
        this.auditEventRepository = auditEventRepository;
        this.invitationProperties = invitationProperties;
    }

    public List<OrganizationMetadata> list(UUID callerId) {
        authorizationService.requirePlatformAdmin(callerId);
        return organizationRepository.listCustomerOrganizations().stream()
                .map(row -> new OrganizationMetadata(row.id(), row.name(), row.slug(), row.status().name()))
                .toList();
    }

    @Transactional
    public CreatedOrganization create(
            UUID callerId, String name, String slug, String adminEmail, String adminDisplayName) {
        authorizationService.requirePlatformAdmin(callerId);
        String normalizedSlug = normalizeSlug(slug);
        if (name == null || name.isBlank() || adminEmail == null || adminEmail.isBlank() || adminDisplayName == null || adminDisplayName.isBlank()) {
            throw LedgerValidationException.badRequest("Organization details are incomplete");
        }
        UUID organizationId;
        try {
            organizationId = organizationRepository.insert(name.trim(), normalizedSlug, OrganizationStatus.ACTIVE);
        } catch (DuplicateKeyException ex) {
            throw LedgerValidationException.badRequest("Organization slug is already in use");
        }
        var invitation =
                invitationService.createInitialAdminInvitation(
                        callerId, organizationId, adminEmail.trim(), adminDisplayName.trim());
        auditEventRepository.record(
                callerId, organizationId, "PLATFORM_ORGANIZATION_CREATED", "organization", organizationId.toString(), null);
        String token = invitation.invitationToken();
        return new CreatedOrganization(
                organizationId,
                name.trim(),
                normalizedSlug,
                OrganizationStatus.ACTIVE.name(),
                invitation.invitation().id(),
                acceptancePath(token));
    }

    @Transactional
    public OrganizationMetadata update(UUID callerId, UUID organizationId, String name, OrganizationStatus status) {
        authorizationService.requirePlatformAdmin(callerId);
        if (name == null || name.isBlank() || status == null) {
            throw LedgerValidationException.badRequest("Organization details are incomplete");
        }
        var existing = organizationRepository.findById(organizationId).orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        if (organizationRepository.updateCustomerMetadata(organizationId, name.trim(), status) != 1) {
            throw AuthorizationService.AuthorizationException.forbidden();
        }
        auditEventRepository.record(
                callerId, organizationId, "PLATFORM_ORGANIZATION_UPDATED", "organization", organizationId.toString(), null);
        var slug = organizationRepository.findSlug(organizationId);
        return new OrganizationMetadata(existing.id(), name.trim(), slug, status.name());
    }

    private String normalizeSlug(String slug) {
        if (slug == null) {
            throw LedgerValidationException.badRequest("Organization slug is invalid");
        }
        String normalized = slug.trim().toLowerCase();
        if (!normalized.matches("[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?") || PasswordPolicy.isPlatformRealm(normalized)) {
            throw LedgerValidationException.badRequest("Organization slug is invalid");
        }
        return normalized;
    }

    private String acceptancePath(String token) {
        String encoded = URLEncoder.encode(token, StandardCharsets.UTF_8);
        String base = invitationProperties.delivery().acceptBaseUrl();
        if (base == null || base.isBlank()) {
            return "/invite/accept#t=" + encoded;
        }
        return "/invite/accept#t=" + encoded;
    }

    public record OrganizationMetadata(UUID id, String name, String slug, String status) {}

    public record CreatedOrganization(
            UUID id, String name, String slug, String status, UUID invitationId, String acceptancePath) {}
}
