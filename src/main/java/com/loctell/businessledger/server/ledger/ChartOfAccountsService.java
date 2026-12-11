package com.loctell.businessledger.server.ledger;

import com.loctell.businessledger.server.audit.persistence.AuditEventRepository;
import com.loctell.businessledger.server.ledger.domain.GlAccount;
import com.loctell.businessledger.server.ledger.domain.GlAccountStatus;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
import com.loctell.businessledger.server.ledger.persistence.GlAccountRepository;
import com.loctell.businessledger.server.organizations.authorization.AuthorizationService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class ChartOfAccountsService {

    private static final int MAX_PARENT_DEPTH = 32;

    private final AuthorizationService authorizationService;
    private final GlAccountRepository accountRepository;
    private final AuditEventRepository auditEventRepository;

    public ChartOfAccountsService(
            AuthorizationService authorizationService,
            GlAccountRepository accountRepository,
            AuditEventRepository auditEventRepository) {
        this.authorizationService = authorizationService;
        this.accountRepository = accountRepository;
        this.auditEventRepository = auditEventRepository;
    }

    public List<GlAccount> listAccounts(UUID callerId, UUID organizationId, GlAccountStatus status) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        return accountRepository.listByOrganization(organizationId, status);
    }

    public GlAccount getAccount(UUID callerId, UUID organizationId, UUID accountId) {
        authorizationService.requireActiveMembership(callerId, organizationId);
        return accountRepository
                .findByOrganizationAndId(organizationId, accountId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
    }

    @Transactional
    public GlAccount createAccount(
            UUID callerId,
            UUID organizationId,
            String code,
            String name,
            GlAccountType accountType,
            NormalBalance normalBalance,
            UUID parentAccountId) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        accountType.assertCompatibleNormalBalance(normalBalance);
        validateParent(organizationId, null, parentAccountId);
        try {
            GlAccount created =
                    accountRepository.insert(
                            organizationId, normalizeCode(code), name.trim(), accountType, normalBalance, parentAccountId);
            auditEventRepository.record(
                    callerId,
                    organizationId,
                    "GL_ACCOUNT_CREATED",
                    "gl_account",
                    created.id().toString(),
                    null);
            return created;
        } catch (DuplicateKeyException e) {
            throw LedgerValidationException.badRequest("Account code already exists in this organization");
        }
    }

    @Transactional
    public GlAccount updateAccount(
            UUID callerId, UUID organizationId, UUID accountId, String name, GlAccountStatus status) {
        authorizationService.requireOrganizationAdmin(callerId, organizationId);
        GlAccount existing = getAccountInternal(organizationId, accountId);
        if (status == GlAccountStatus.ARCHIVED && existing.status() == GlAccountStatus.ACTIVE) {
            if (accountRepository.hasChildAccounts(organizationId, accountId)) {
                throw LedgerValidationException.badRequest("Archive child accounts before archiving parent");
            }
        }
        GlAccount updated =
                accountRepository
                        .updateMetadata(organizationId, accountId, name.trim(), status)
                        .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
        auditEventRepository.record(
                callerId,
                organizationId,
                status == GlAccountStatus.ARCHIVED ? "GL_ACCOUNT_ARCHIVED" : "GL_ACCOUNT_UPDATED",
                "gl_account",
                accountId.toString(),
                null);
        return updated;
    }

    /**
     * Returns the organization's built-in account with this code, creating it on first use. Built-in accounts
     * back ledgers created without an explicit account mapping, so admins never have to manage accounts.
     */
    public GlAccount ensureSystemAccount(UUID organizationId, String code, String name, GlAccountType accountType) {
        NormalBalance normalBalance = accountType.defaultNormalBalance();
        GlAccount account = accountRepository.findOrInsertByCode(organizationId, code, name, accountType, normalBalance);
        if (account.status() != GlAccountStatus.ACTIVE || account.accountType() != accountType) {
            throw LedgerValidationException.badRequest("Built-in account " + code + " is not usable");
        }
        return account;
    }

    public GlAccount requireActiveAccount(UUID organizationId, UUID accountId) {
        GlAccount account = getAccountInternal(organizationId, accountId);
        if (account.status() != GlAccountStatus.ACTIVE) {
            throw LedgerValidationException.badRequest("Account is archived");
        }
        return account;
    }

    GlAccount getAccountInternal(UUID organizationId, UUID accountId) {
        return accountRepository
                .findByOrganizationAndId(organizationId, accountId)
                .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
    }

    private void validateParent(UUID organizationId, UUID accountId, UUID parentAccountId) {
        if (parentAccountId == null) {
            return;
        }
        if (accountId != null && parentAccountId.equals(accountId)) {
            throw LedgerValidationException.badRequest("Account cannot be its own parent");
        }
        GlAccount parent = getAccountInternal(organizationId, parentAccountId);
        if (parent.status() != GlAccountStatus.ACTIVE) {
            throw LedgerValidationException.badRequest("Parent account must be active");
        }
        UUID cursor = parent.parentAccountId();
        int depth = 0;
        while (cursor != null && depth < MAX_PARENT_DEPTH) {
            if (accountId != null && cursor.equals(accountId)) {
                throw LedgerValidationException.badRequest("Parent link would create a cycle");
            }
            GlAccount ancestor =
                    accountRepository
                            .findByOrganizationAndId(organizationId, cursor)
                            .orElseThrow(AuthorizationService.AuthorizationException::forbidden);
            cursor = ancestor.parentAccountId();
            depth++;
        }
        if (depth >= MAX_PARENT_DEPTH) {
            throw LedgerValidationException.badRequest("Account hierarchy is too deep");
        }
    }

    private static String normalizeCode(String code) {
        if (code == null || code.isBlank()) {
            throw LedgerValidationException.badRequest("Account code is required");
        }
        String trimmed = code.trim();
        if (trimmed.length() > 32) {
            throw LedgerValidationException.badRequest("Account code is too long");
        }
        return trimmed;
    }
}