package com.loctell.businessledger.server.organizations.authorization;

import com.loctell.businessledger.server.identity.domain.UserStatus;
import com.loctell.businessledger.server.identity.persistence.AppUserRepository;
import com.loctell.businessledger.server.ledgers.domain.LedgerAccessLevel;
import com.loctell.businessledger.server.ledgers.persistence.LedgerAccessGrantRepository;
import com.loctell.businessledger.server.ledgers.persistence.LedgerRepository;
import com.loctell.businessledger.server.organizations.domain.OrgRole;
import com.loctell.businessledger.server.organizations.persistence.OrganizationMembershipRepository;
import com.loctell.businessledger.server.platform.persistence.PlatformAdminGrantRepository;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class AuthorizationService {

    private final AppUserRepository appUserRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final PlatformAdminGrantRepository platformAdminGrantRepository;
    private final LedgerRepository ledgerRepository;
    private final LedgerAccessGrantRepository ledgerAccessGrantRepository;

    public AuthorizationService(
            AppUserRepository appUserRepository,
            OrganizationMembershipRepository membershipRepository,
            PlatformAdminGrantRepository platformAdminGrantRepository,
            LedgerRepository ledgerRepository,
            LedgerAccessGrantRepository ledgerAccessGrantRepository) {
        this.appUserRepository = appUserRepository;
        this.membershipRepository = membershipRepository;
        this.platformAdminGrantRepository = platformAdminGrantRepository;
        this.ledgerRepository = ledgerRepository;
        this.ledgerAccessGrantRepository = ledgerAccessGrantRepository;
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
        ensureLedgerInOrganization(organizationId, ledgerId);
        var membership = membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationException::forbidden);
        if (membership.orgRole() == OrgRole.ORG_ADMIN) {
            return;
        }
        ledgerAccessGrantRepository
                .findActiveGrant(organizationId, userId, ledgerId)
                .orElseThrow(AuthorizationException::forbidden);
    }

    public void requireLedgerManage(UUID userId, UUID organizationId, UUID ledgerId) {
        requireActiveUser(userId);
        ensureLedgerInOrganization(organizationId, ledgerId);
        var membership = membershipRepository
                .findActiveMembership(organizationId, userId)
                .orElseThrow(AuthorizationException::forbidden);
        if (membership.orgRole() == OrgRole.ORG_ADMIN) {
            return;
        }
        LedgerAccessLevel level = ledgerAccessGrantRepository
                .findActiveGrant(organizationId, userId, ledgerId)
                .orElseThrow(AuthorizationException::forbidden);
        if (level != LedgerAccessLevel.MANAGER) {
            throw AuthorizationException.forbidden();
        }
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

    private void ensureLedgerInOrganization(UUID organizationId, UUID ledgerId) {
        var ledger = ledgerRepository
                .findByOrganizationAndId(organizationId, ledgerId)
                .orElseThrow(AuthorizationException::forbidden);
        if (!"ACTIVE".equals(ledger.status())) {
            throw AuthorizationException.forbidden();
        }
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