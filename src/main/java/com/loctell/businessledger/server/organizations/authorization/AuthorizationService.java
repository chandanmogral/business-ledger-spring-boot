package com.loctell.businessledger.server.organizations.authorization;

import com.loctell.businessledger.server.business.authorization.BusinessCapabilityMatrix;
import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.business.persistence.BusinessRepository;
import com.loctell.businessledger.server.business.persistence.BusinessUserAssignmentRepository;
import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccessGrantRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.platform.persistence.PlatformAdminGrantRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class AuthorizationService {

    private final AppUserRepository appUserRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final PlatformAdminGrantRepository platformAdminGrantRepository;
    private final LedgerRepository ledgerRepository;
    private final LedgerAccessGrantRepository ledgerAccessGrantRepository;
    private final BusinessRepository businessRepository;
    private final BusinessUserAssignmentRepository businessUserAssignmentRepository;

    public AuthorizationService(
            AppUserRepository appUserRepository,
            OrganizationMembershipRepository membershipRepository,
            PlatformAdminGrantRepository platformAdminGrantRepository,
            LedgerRepository ledgerRepository,
            LedgerAccessGrantRepository ledgerAccessGrantRepository,
            BusinessRepository businessRepository,
            BusinessUserAssignmentRepository businessUserAssignmentRepository) {
        this.appUserRepository = appUserRepository;
        this.membershipRepository = membershipRepository;
        this.platformAdminGrantRepository = platformAdminGrantRepository;
        this.ledgerRepository = ledgerRepository;
        this.ledgerAccessGrantRepository = ledgerAccessGrantRepository;
        this.businessRepository = businessRepository;
        this.businessUserAssignmentRepository = businessUserAssignmentRepository;
    }

    public void requireActiveUser(UUID userId) {
        var user = appUserRepository.findById(userId).orElseThrow(AuthorizationException::forbidden);
        if (user.status() != UserStatus.ACTIVE) {
            throw AuthorizationException.forbidden();
        }
    }

    public void requireActiveMembership(UUID userId, UUID organizationId) {
        requireActiveUser(userId);
        membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationException::forbidden);
    }

    public void requireOrganizationAdmin(UUID userId, UUID organizationId) {
        requireActiveUser(userId);
        var membership = membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationException::forbidden);
        if (membership.orgRole() != OrgRole.ORG_ADMIN) {
            throw AuthorizationException.forbidden();
        }
    }

    public void requirePlatformAdmin(UUID userId) {
        requireActiveUser(userId);
        if (!platformAdminGrantRepository.isActivePlatformAdmin(userId)) {
            throw AuthorizationException.forbidden();
        }
    }

    public void requireLedgerRead(UUID userId, UUID organizationId, UUID ledgerId) {
        requireActiveUser(userId);
        var ledger = ensureLedgerInOrganization(organizationId, ledgerId);
        var membership = membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationException::forbidden);
        if (membership.orgRole() == OrgRole.ORG_ADMIN) {
            return;
        }
        switch (selectedAssignmentDecision(
                organizationId, userId, ledger, BusinessCapabilityMatrix.rolesGrantingLedgerRead()::contains)) {
            case ALLOW -> {
                return;
            }
            case DENY -> throw AuthorizationException.forbidden();
            case INHERIT -> {
                // ALL assignments and users without a selected scope keep grant-or-role behavior.
            }
        }
        if (ledgerAccessGrantRepository.findActiveGrant(organizationId, userId, ledgerId).isPresent()) {
            return;
        }
        if (businessRoleGrantsLedgerRead(organizationId, userId, ledger)) {
            return;
        }
        throw AuthorizationException.forbidden();
    }

    public void requireLedgerPost(UUID userId, UUID organizationId, UUID ledgerId) {
        requireActiveUser(userId);
        var ledger = ensureLedgerInOrganization(organizationId, ledgerId);
        var membership = membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationException::forbidden);
        if (membership.orgRole() == OrgRole.ORG_ADMIN) {
            return;
        }
        switch (selectedAssignmentDecision(
                organizationId, userId, ledger, BusinessCapabilityMatrix.rolesGrantingLedgerPost()::contains)) {
            case ALLOW -> {
                return;
            }
            case DENY -> throw AuthorizationException.forbidden();
            case INHERIT -> {
                // fall through
            }
        }
        var grant = ledgerAccessGrantRepository.findActiveGrant(organizationId, userId, ledgerId);
        if (grant.isPresent()) {
            if (grant.get() == LedgerAccessLevel.VIEWER) {
                throw AuthorizationException.forbidden();
            }
            return;
        }
        if (businessRoleGrantsLedgerPost(organizationId, userId, ledger)) {
            return;
        }
        throw AuthorizationException.forbidden();
    }

    public void requireLedgerManage(UUID userId, UUID organizationId, UUID ledgerId) {
        requireActiveUser(userId);
        var ledger = ensureLedgerInOrganization(organizationId, ledgerId);
        var membership = membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationException::forbidden);
        if (membership.orgRole() == OrgRole.ORG_ADMIN) {
            return;
        }
        switch (selectedAssignmentDecision(
                organizationId, userId, ledger, BusinessCapabilityMatrix.rolesGrantingLedgerManage()::contains)) {
            case ALLOW -> {
                return;
            }
            case DENY -> throw AuthorizationException.forbidden();
            case INHERIT -> {
                // fall through
            }
        }
        var grant = ledgerAccessGrantRepository.findActiveGrant(organizationId, userId, ledgerId);
        if (grant.isPresent()) {
            if (grant.get() != LedgerAccessLevel.MANAGER) {
                throw AuthorizationException.forbidden();
            }
            return;
        }
        if (businessRoleGrantsLedgerManage(organizationId, userId, ledger)) {
            return;
        }
        throw AuthorizationException.forbidden();
    }

    public boolean isOrganizationAdmin(UUID userId, UUID organizationId) {
        requireActiveUser(userId);
        return membershipRepository
                .findActiveMembership(organizationId, userId)
                .map(m -> m.orgRole() == OrgRole.ORG_ADMIN)
                .orElse(false);
    }

    public void requireBusinessAdministration(UUID userId, UUID organizationId, UUID businessId) {
        requireActiveUser(userId);
        membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationException::forbidden);
        businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(AuthorizationException::forbidden);
        if (isOrganizationAdmin(userId, organizationId)) {
            return;
        }
        businessUserAssignmentRepository
                .findActiveRole(organizationId, userId, businessId)
                .filter(r -> r == BusinessRole.BUSINESS_ADMIN)
                .orElseThrow(AuthorizationException::forbidden);
    }

    public void requireLedgerSetup(UUID userId, UUID organizationId, UUID businessId) {
        requireBusinessAdministration(userId, organizationId, businessId);
        var business = businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(AuthorizationException::forbidden);
        if (business.status() != com.loctell.businessledger.server.business.domain.BusinessStatus.ACTIVE) {
            throw AuthorizationException.forbidden();
        }
    }

    public void requireAssignmentDirectoryRead(UUID userId, UUID organizationId) {
        requireActiveMembership(userId, organizationId);
        if (isOrganizationAdmin(userId, organizationId)) {
            return;
        }
        boolean businessAdmin =
                businessUserAssignmentRepository.listActiveForUser(organizationId, userId).stream()
                        .anyMatch(a -> a.businessRole() == BusinessRole.BUSINESS_ADMIN);
        if (!businessAdmin) {
            throw AuthorizationException.forbidden();
        }
    }

    public void requireManageBusinessAssignments(UUID userId, UUID organizationId, UUID businessId) {
        requireBusinessAdministration(userId, organizationId, businessId);
    }

    public void ensureCanAssignBusinessRole(
            UUID actorId, UUID organizationId, UUID businessId, BusinessRole targetRole) {
        if (targetRole == null) {
            throw AuthorizationException.forbidden();
        }
        if (isOrganizationAdmin(actorId, organizationId)) {
            return;
        }
        if (targetRole == BusinessRole.BUSINESS_ADMIN) {
            throw AuthorizationException.forbidden();
        }
        businessUserAssignmentRepository
                .findActiveRole(organizationId, actorId, businessId)
                .filter(r -> r == BusinessRole.BUSINESS_ADMIN)
                .orElseThrow(AuthorizationException::forbidden);
    }

    public void requireBusinessRead(UUID userId, UUID organizationId, UUID businessId) {
        requireActiveUser(userId);
        membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationException::forbidden);
        var business = businessRepository
                .findByOrganizationAndId(organizationId, businessId)
                .orElseThrow(AuthorizationException::forbidden);
        if (business.status() != com.loctell.businessledger.server.business.domain.BusinessStatus.ACTIVE) {
            throw AuthorizationException.forbidden();
        }
        var membership = membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationException::forbidden);
        if (membership.orgRole() == OrgRole.ORG_ADMIN) {
            return;
        }
        businessUserAssignmentRepository
                .findActiveRole(organizationId, userId, businessId)
                .filter(BusinessCapabilityMatrix.rolesGrantingLedgerRead()::contains)
                .orElseThrow(AuthorizationException::forbidden);
    }

    public boolean hasLedgerFinancialAccess(UUID userId, UUID organizationId, UUID ledgerId) {
        try {
            requireLedgerRead(userId, organizationId, ledgerId);
            return true;
        } catch (AuthorizationException e) {
            return false;
        }
    }

    public boolean platformAdminWithoutFinancialAccess(UUID userId) {
        return platformAdminGrantRepository.isActivePlatformAdmin(userId);
    }

    /** Presentation-only capabilities for a ledger; every write is still checked again on the server. */
    public List<String> ledgerPresentationCapabilities(UUID userId, UUID organizationId, UUID ledgerId) {
        List<String> caps = new ArrayList<>();
        try {
            requireLedgerPost(userId, organizationId, ledgerId);
            caps.add(BusinessCapabilityMatrix.WRITE_LEDGER_ENTRY);
        } catch (AuthorizationException ignored) {
            // no post
        }
        try {
            requireLedgerManage(userId, organizationId, ledgerId);
            caps.add(BusinessCapabilityMatrix.WRITE_TRANSFER);
            caps.add(BusinessCapabilityMatrix.WRITE_REVERSAL);
        } catch (AuthorizationException ignored) {
            // no manage
        }
        return List.copyOf(caps);
    }

    private LedgerRepository.LedgerRow ensureLedgerInOrganization(UUID organizationId, UUID ledgerId) {
        var ledger = ledgerRepository
                .findByOrganizationAndId(organizationId, ledgerId)
                .orElseThrow(AuthorizationException::forbidden);
        if (!"ACTIVE".equals(ledger.status())) {
            throw AuthorizationException.forbidden();
        }
        return ledger;
    }

    private enum ScopeDecision {
        ALLOW,
        DENY,
        INHERIT
    }

    /**
     * SELECTED assignments are a ceiling: the ledger must be listed and the business role must allow the action.
     * A legacy ledger grant cannot add another ledger or a stronger action. ALL assignments inherit the previous
     * grant-or-role rules.
     */
    private ScopeDecision selectedAssignmentDecision(
            UUID organizationId,
            UUID userId,
            LedgerRepository.LedgerRow ledger,
            java.util.function.Predicate<BusinessRole> roleAllows) {
        if (ledger.businessId() == null) {
            return ScopeDecision.INHERIT;
        }
        var scoped = businessUserAssignmentRepository.findActiveScoped(organizationId, userId, ledger.businessId());
        if (scoped.isEmpty() || !"SELECTED".equals(scoped.get().ledgerScope())) {
            return ScopeDecision.INHERIT;
        }
        if (!businessUserAssignmentRepository.selectedLedgerContains(
                organizationId, userId, ledger.businessId(), ledger.id())) {
            return ScopeDecision.DENY;
        }
        return roleAllows.test(scoped.get().businessRole()) ? ScopeDecision.ALLOW : ScopeDecision.DENY;
    }

    private boolean businessRoleGrantsLedgerRead(UUID organizationId, UUID userId, LedgerRepository.LedgerRow ledger) {
        if (ledger.businessId() == null) {
            return false;
        }
        return businessUserAssignmentRepository
                .findActiveRole(organizationId, userId, ledger.businessId())
                .filter(BusinessCapabilityMatrix.rolesGrantingLedgerRead()::contains)
                .isPresent();
    }

    private boolean businessRoleGrantsLedgerPost(UUID organizationId, UUID userId, LedgerRepository.LedgerRow ledger) {
        if (ledger.businessId() == null) {
            return false;
        }
        return businessUserAssignmentRepository
                .findActiveRole(organizationId, userId, ledger.businessId())
                .filter(BusinessCapabilityMatrix.rolesGrantingLedgerPost()::contains)
                .isPresent();
    }

    private boolean businessRoleGrantsLedgerManage(UUID organizationId, UUID userId, LedgerRepository.LedgerRow ledger) {
        if (ledger.businessId() == null) {
            return false;
        }
        return businessUserAssignmentRepository
                .findActiveRole(organizationId, userId, ledger.businessId())
                .filter(BusinessCapabilityMatrix.rolesGrantingLedgerManage()::contains)
                .isPresent();
    }

    public static class AuthorizationException extends RuntimeException {
        private AuthorizationException() {
            super("Forbidden");
        }

        public static AuthorizationException forbidden() {
            return new AuthorizationException();
        }
    }
}