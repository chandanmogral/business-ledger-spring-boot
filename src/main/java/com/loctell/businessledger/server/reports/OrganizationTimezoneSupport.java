package com.loctell.businessledger.server.reports;

import com.loctell.businessledger.server.ledger.LedgerValidationException;

import java.time.ZoneId;

public final class OrganizationTimezoneSupport {

    public static final String DEFAULT_TIMEZONE = "Asia/Kolkata";

    private OrganizationTimezoneSupport() {}

    public static ZoneId parseZoneId(String timezone) {
        String id = timezone == null || timezone.isBlank() ? DEFAULT_TIMEZONE : timezone.trim();
        try {
            return ZoneId.of(id);
        } catch (Exception e) {
            throw LedgerValidationException.badRequest("Invalid organization timezone");
        }
    }
}