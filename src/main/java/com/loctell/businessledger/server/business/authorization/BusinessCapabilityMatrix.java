package com.loctell.businessledger.server.business.authorization;

import com.loctell.businessledger.server.business.domain.BusinessRole;
import com.loctell.businessledger.server.organizations.domain.OrgRole;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * UI-facing capability tokens only; every API action is still authorized in {@code AuthorizationService}.
 */
public final class BusinessCapabilityMatrix {

    private BusinessCapabilityMatrix() {}

    public static final String NAV_OVERVIEW = "nav.overview";
    public static final String NAV_LEDGERS = "nav.ledgers";
    public static final String NAV_NEW_ENTRY = "nav.new_entry";
    public static final String NAV_ACTIVITY = "nav.activity";
    public static final String NAV_ADMIN = "nav.admin";
    /** Approvals page (pending queue and history). Org admins, business admins and named approvers. */
    public static final String NAV_APPROVALS = "nav.approvals";
    public static final String NAV_MORE = "nav.more";
    /** Reminders page (list and add). Organization admins only. */
    public static final String NAV_REMINDERS = "nav.reminders";
    public static final String WRITE_LEDGER_ENTRY = "write.ledger_entry";
    public static final String WRITE_TRANSFER = "write.transfer";
    public static final String WRITE_REVERSAL = "write.reversal";
    public static final String READ_REPORTS = "read.reports";
    public static final String ADMIN_ORGANIZATION = "admin.organization";
    public static final String ADMIN_BUSINESS = "admin.business";
    public static final String ADMIN_INVITATIONS = "admin.invitations";

    public static List<String> capabilitiesForOrgAdmin() {
        return List.of(
                NAV_OVERVIEW,
                NAV_LEDGERS,
                NAV_NEW_ENTRY,
                NAV_ACTIVITY,
                NAV_ADMIN,
                NAV_APPROVALS,
                NAV_REMINDERS,
                NAV_MORE,
                WRITE_LEDGER_ENTRY,
                WRITE_TRANSFER,
                WRITE_REVERSAL,
                READ_REPORTS,
                ADMIN_ORGANIZATION,
                ADMIN_BUSINESS,
                ADMIN_INVITATIONS);
    }

    public static List<String> capabilitiesForBusinessRole(BusinessRole role) {
        Set<String> caps = new LinkedHashSet<>();
        caps.add(NAV_OVERVIEW);
        caps.add(NAV_LEDGERS);
        caps.add(NAV_ACTIVITY);
        caps.add(NAV_MORE);
        caps.add(READ_REPORTS);
        switch (role) {
            case BUSINESS_ADMIN -> {
                caps.add(NAV_NEW_ENTRY);
                caps.add(NAV_ADMIN);
                caps.add(NAV_APPROVALS);
                caps.add(WRITE_LEDGER_ENTRY);
                caps.add(WRITE_TRANSFER);
                caps.add(WRITE_REVERSAL);
                caps.add(ADMIN_BUSINESS);
            }
            case LEDGER_LOGGER -> {
                caps.add(NAV_NEW_ENTRY);
                caps.add(WRITE_LEDGER_ENTRY);
            }
            case LEDGER_VIEWER -> {
                // read-only navigation
            }
        }
        return List.copyOf(caps);
    }

    public static List<String> mergeOrganizationCapabilities(OrgRole orgRole, List<String> businessCaps) {
        if (orgRole == OrgRole.ORG_ADMIN) {
            return capabilitiesForOrgAdmin();
        }
        Set<String> merged = new LinkedHashSet<>(businessCaps);
        if (merged.isEmpty()) {
            merged.add(NAV_MORE);
        }
        return List.copyOf(merged);
    }

    /** Full ledger management (transfer/reversal) from business assignment — not LEDGER_LOGGER. */
    public static EnumSet<BusinessRole> rolesGrantingLedgerManage() {
        return EnumSet.of(BusinessRole.BUSINESS_ADMIN);
    }

    /** Posting ledger entries from business assignment when no per-ledger grant applies. */
    public static EnumSet<BusinessRole> rolesGrantingLedgerPost() {
        return EnumSet.of(BusinessRole.BUSINESS_ADMIN, BusinessRole.LEDGER_LOGGER);
    }

    public static EnumSet<BusinessRole> rolesGrantingLedgerRead() {
        return EnumSet.of(BusinessRole.BUSINESS_ADMIN, BusinessRole.LEDGER_LOGGER, BusinessRole.LEDGER_VIEWER);
    }

    /**
     * Union of presentation capabilities for selected businesses. Empty {@code selectedBusinessIds} includes all
     * accessible businesses in the organization.
     */
    public static List<String> effectiveCapabilitiesForSelection(
            OrgRole orgRole, List<String> organizationCapabilities, Map<UUID, List<String>> capabilitiesByBusinessId, List<UUID> selectedBusinessIds) {
        if (orgRole == OrgRole.ORG_ADMIN) {
            return organizationCapabilities;
        }
        Set<String> merged = new LinkedHashSet<>();
        if (selectedBusinessIds == null || selectedBusinessIds.isEmpty()) {
            for (List<String> caps : capabilitiesByBusinessId.values()) {
                merged.addAll(caps);
            }
        } else {
            for (UUID businessId : selectedBusinessIds) {
                List<String> caps = capabilitiesByBusinessId.get(businessId);
                if (caps != null) {
                    merged.addAll(caps);
                }
            }
        }
        if (merged.isEmpty()) {
            merged.add(NAV_MORE);
        }
        return List.copyOf(merged);
    }
}