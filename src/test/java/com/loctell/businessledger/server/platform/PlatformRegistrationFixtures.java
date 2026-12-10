package com.loctell.businessledger.server.platform;

import java.time.LocalDate;

/** Valid platform organization registrations for tests. */
public final class PlatformRegistrationFixtures {

    public static final String ADMIN_PASSWORD = "first-admin-secret-1";

    private PlatformRegistrationFixtures() {}

    public static PlatformOrganizationService.RegistrationCommand command(String run) {
        return command(run, "admin-" + run, "admin-" + run + "@example.com");
    }

    public static PlatformOrganizationService.RegistrationCommand command(
            String run, String username, String email) {
        return new PlatformOrganizationService.RegistrationCommand(
                "Customer " + run,
                "customer-" + run,
                address(),
                billing(LocalDate.of(2026, 12, 1), LocalDate.of(2027, 11, 30), 1_250_000L, 250_000L),
                admin(username, email, ADMIN_PASSWORD));
    }

    public static PlatformOrganizationService.AddressInput address() {
        return new PlatformOrganizationService.AddressInput(
                "12 MG Road", "Floor 3", "Bengaluru", "Karnataka", "560001", "India");
    }

    public static PlatformOrganizationService.BillingInput billing(
            LocalDate billDate, LocalDate paidThrough, Long billingMinor, Long pendingMinor) {
        return new PlatformOrganizationService.BillingInput(
                billDate, "Billing@Example.com", paidThrough, billingMinor, pendingMinor, "INR", "Meera Rao");
    }

    public static PlatformOrganizationService.FirstAdminInput admin(String username, String email, String password) {
        return new PlatformOrganizationService.FirstAdminInput("Asha", "Iyer", "+91 98450 12345", email, username, password);
    }

    /** JSON body for POST /api/v1/platform/organizations. */
    public static String json(String run, String password) {
        return """
                {
                  "name": "Customer %1$s",
                  "slug": "customer-%1$s",
                  "address": {
                    "addressLine1": "12 MG Road", "addressLine2": null, "city": "Bengaluru",
                    "stateRegion": "Karnataka", "postalCode": "560001", "country": "India"
                  },
                  "billing": {
                    "billDate": "2026-12-01", "billingEmail": "billing@example.com", "paidThroughDate": "2027-11-30",
                    "billingAmountMinor": "1250000", "pendingAmountMinor": 0, "currency": "INR", "managerName": "Meera Rao"
                  },
                  "firstAdmin": {
                    "firstName": "Asha", "lastName": "Iyer", "phone": "+91 98450 12345",
                    "email": "admin-%1$s@example.com", "username": "admin-%1$s", "password": "%2$s"
                  }
                }
                """
                .formatted(run, password);
    }
}
