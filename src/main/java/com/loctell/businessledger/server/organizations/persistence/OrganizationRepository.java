package com.loctell.businessledger.server.organizations.persistence;

import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class OrganizationRepository {

    private final JdbcClient jdbc;

    public OrganizationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void lockById(UUID id) {
        jdbc.sql("SELECT id FROM app.organization WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(UUID.class)
                .optional();
    }

    public Optional<OrganizationSummary> findById(UUID id) {
        return jdbc.sql(
                        """
                        SELECT id, name, status, timezone FROM app.organization WHERE id = :id
                        """)
                .param("id", id)
                .query(
                        (rs, rowNum) ->
                                new OrganizationSummary(
                                        rs.getObject("id", UUID.class),
                                        rs.getString("name"),
                                        OrganizationStatus.valueOf(rs.getString("status")),
                                        rs.getString("timezone")))
                .optional();
    }

    public String findTimezoneOrDefault(UUID organizationId) {
        return jdbc.sql("SELECT timezone FROM app.organization WHERE id = :id")
                .param("id", organizationId)
                .query(String.class)
                .optional()
                .orElse(com.loctell.businessledger.server.reports.OrganizationTimezoneSupport.DEFAULT_TIMEZONE);
    }

    public int updateTimezone(UUID organizationId, String timezone) {
        return jdbc.sql(
                        """
                        UPDATE app.organization SET timezone = :timezone, updated_at = NOW()
                        WHERE id = :id
                        """)
                .param("timezone", timezone)
                .param("id", organizationId)
                .update();
    }

    public String findSlug(UUID id) {
        return jdbc.sql("SELECT slug FROM app.organization WHERE id = :id")
                .param("id", id)
                .query(String.class)
                .optional()
                .orElseThrow(com.loctell.businessledger.server.organizations.authorization.AuthorizationService.AuthorizationException::forbidden);
    }

    public Optional<OrganizationRecord> findBySlug(String slug) {
        return jdbc.sql(
                        """
                        SELECT id, name, slug, status, system_reserved
                        FROM app.organization
                        WHERE lower(slug) = lower(:slug)
                        """)
                .param("slug", slug)
                .query(
                        (rs, rowNum) ->
                                new OrganizationRecord(
                                        rs.getObject("id", UUID.class),
                                        rs.getString("name"),
                                        rs.getString("slug"),
                                        OrganizationStatus.valueOf(rs.getString("status")),
                                        rs.getBoolean("system_reserved")))
                .optional();
    }

    private static final String PLATFORM_COLUMNS =
            """
            id, name, slug, status, created_at,
            address_line1, address_line2, city, state_region, postal_code, country,
            bill_date, billing_email, paid_through_date, billing_amount_minor, pending_amount_minor,
            billing_currency, manager_name, permanently_blocked_at, permanent_block_reason
            """;

    /** Platform-only view of customer organizations: metadata and billing summary, never ledger data. */
    public java.util.List<PlatformOrganizationRow> listPlatformOrganizations() {
        return jdbc.sql(
                        "SELECT " + PLATFORM_COLUMNS
                                + " FROM app.organization WHERE system_reserved = FALSE ORDER BY name, slug")
                .query(OrganizationRepository::mapPlatformRow)
                .list();
    }

    public Optional<PlatformOrganizationRow> findPlatformOrganization(UUID id) {
        return jdbc.sql(
                        "SELECT " + PLATFORM_COLUMNS
                                + " FROM app.organization WHERE id = :id AND system_reserved = FALSE")
                .param("id", id)
                .query(OrganizationRepository::mapPlatformRow)
                .optional();
    }

    /** Locks a customer organization row for a status change; empty for missing or system-reserved rows. */
    public Optional<OrganizationStatus> lockCustomerStatus(UUID id) {
        return jdbc.sql(
                        """
                        SELECT status FROM app.organization
                        WHERE id = :id AND system_reserved = FALSE
                        FOR UPDATE
                        """)
                .param("id", id)
                .query(String.class)
                .optional()
                .map(OrganizationStatus::valueOf);
    }

    private static PlatformOrganizationRow mapPlatformRow(java.sql.ResultSet rs, int rowNum)
            throws java.sql.SQLException {
        var blockedAt = rs.getTimestamp("permanently_blocked_at");
        var created = rs.getTimestamp("created_at");
        return new PlatformOrganizationRow(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("slug"),
                OrganizationStatus.valueOf(rs.getString("status")),
                created == null ? null : created.toInstant(),
                new OrganizationAddress(
                        rs.getString("address_line1"),
                        rs.getString("address_line2"),
                        rs.getString("city"),
                        rs.getString("state_region"),
                        rs.getString("postal_code"),
                        rs.getString("country")),
                new OrganizationBilling(
                        rs.getObject("bill_date", java.time.LocalDate.class),
                        rs.getString("billing_email"),
                        rs.getObject("paid_through_date", java.time.LocalDate.class),
                        rs.getObject("billing_amount_minor", Long.class),
                        rs.getObject("pending_amount_minor", Long.class),
                        rs.getString("billing_currency"),
                        rs.getString("manager_name")),
                blockedAt == null ? null : blockedAt.toInstant(),
                rs.getString("permanent_block_reason"));
    }

    public UUID insertReserved(String name, String slug) {
        return jdbc.sql(
                        """
                        INSERT INTO app.organization (name, slug, status, system_reserved)
                        VALUES (:name, :slug, 'ACTIVE', TRUE)
                        RETURNING id
                        """)
                .param("name", name)
                .param("slug", slug.toLowerCase())
                .query(UUID.class)
                .single();
    }

    /**
     * Moves between ACTIVE and SUSPENDED. Never touches a PERMANENTLY_BLOCKED row and never writes that status;
     * the V25 trigger enforces the same rule for any other UPDATE. The name is fixed after registration.
     */
    public int updateReversibleStatus(UUID id, OrganizationStatus status) {
        if (status == OrganizationStatus.PERMANENTLY_BLOCKED) {
            throw new IllegalArgumentException("Permanent block uses permanentlyBlock");
        }
        return jdbc.sql(
                        """
                        UPDATE app.organization
                        SET status = :status, updated_at = NOW()
                        WHERE id = :id AND system_reserved = FALSE AND status <> 'PERMANENTLY_BLOCKED'
                        """)
                .param("status", status.name())
                .param("id", id)
                .update();
    }

    /**
     * Replaces the editable address and billing metadata. Name and slug are never changed here. Returns 0 for a
     * missing, reserved or permanently blocked organization.
     */
    public int updateDetails(UUID id, OrganizationAddress address, OrganizationBilling billing) {
        return jdbc.sql(
                        """
                        UPDATE app.organization
                        SET address_line1 = :addressLine1, address_line2 = :addressLine2, city = :city,
                            state_region = :stateRegion, postal_code = :postalCode, country = :country,
                            bill_date = :billDate, billing_email = :billingEmail, paid_through_date = :paidThroughDate,
                            billing_amount_minor = :billingAmountMinor, pending_amount_minor = :pendingAmountMinor,
                            billing_currency = :currency, manager_name = :managerName, updated_at = NOW()
                        WHERE id = :id AND system_reserved = FALSE AND status <> 'PERMANENTLY_BLOCKED'
                        """)
                .param("addressLine1", address.addressLine1())
                .param("addressLine2", address.addressLine2())
                .param("city", address.city())
                .param("stateRegion", address.stateRegion())
                .param("postalCode", address.postalCode())
                .param("country", address.country())
                .param("billDate", billing.billDate())
                .param("billingEmail", billing.billingEmail())
                .param("paidThroughDate", billing.paidThroughDate())
                .param("billingAmountMinor", billing.billingAmountMinor())
                .param("pendingAmountMinor", billing.pendingAmountMinor())
                .param("currency", billing.currency())
                .param("managerName", billing.managerName())
                .param("id", id)
                .update();
    }

    public void setPrimaryAdmin(UUID organizationId, UUID userId) {
        jdbc.sql("UPDATE app.organization SET primary_admin_user_id = :userId WHERE id = :id")
                .param("userId", userId)
                .param("id", organizationId)
                .update();
    }

    /** The organization's primary administrator with contact details; profile fields are null when none exists. */
    public Optional<PrimaryAdmin> findPrimaryAdmin(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT u.id, u.login_username, u.login_email, p.first_name, p.last_name, p.phone_primary
                        FROM app.organization o
                        JOIN app.app_user u ON u.id = o.primary_admin_user_id
                        LEFT JOIN app.user_profile p ON p.user_id = u.id
                        WHERE o.id = :id
                        """)
                .param("id", organizationId)
                .query(
                        (rs, rowNum) ->
                                new PrimaryAdmin(
                                        rs.getObject("id", UUID.class),
                                        rs.getString("login_username"),
                                        rs.getString("login_email"),
                                        rs.getString("first_name"),
                                        rs.getString("last_name"),
                                        rs.getString("phone_primary")))
                .optional();
    }

    /** One-way transition to PERMANENTLY_BLOCKED. Returns 0 when the row is missing, reserved, or already blocked. */
    public int permanentlyBlock(UUID id, UUID blockedByUserId, String reason) {
        return jdbc.sql(
                        """
                        UPDATE app.organization
                        SET status = 'PERMANENTLY_BLOCKED',
                            permanently_blocked_at = NOW(),
                            permanently_blocked_by_user_id = :blockedBy,
                            permanent_block_reason = :reason,
                            updated_at = NOW()
                        WHERE id = :id AND system_reserved = FALSE AND status <> 'PERMANENTLY_BLOCKED'
                        """)
                .param("blockedBy", blockedByUserId)
                .param("reason", reason)
                .param("id", id)
                .update();
    }

    /** Inserts an ACTIVE customer organization registered by a platform admin, with address and billing metadata. */
    public UUID insertRegistered(String name, String slug, OrganizationAddress address, OrganizationBilling billing) {
        return jdbc.sql(
                        """
                        INSERT INTO app.organization (
                          name, slug, status,
                          address_line1, address_line2, city, state_region, postal_code, country,
                          bill_date, billing_email, paid_through_date, billing_amount_minor, pending_amount_minor,
                          billing_currency, manager_name
                        ) VALUES (
                          :name, :slug, 'ACTIVE',
                          :addressLine1, :addressLine2, :city, :stateRegion, :postalCode, :country,
                          :billDate, :billingEmail, :paidThroughDate, :billingAmountMinor, :pendingAmountMinor,
                          :currency, :managerName
                        )
                        RETURNING id
                        """)
                .param("name", name)
                .param("slug", slug.toLowerCase())
                .param("addressLine1", address.addressLine1())
                .param("addressLine2", address.addressLine2())
                .param("city", address.city())
                .param("stateRegion", address.stateRegion())
                .param("postalCode", address.postalCode())
                .param("country", address.country())
                .param("billDate", billing.billDate())
                .param("billingEmail", billing.billingEmail())
                .param("paidThroughDate", billing.paidThroughDate())
                .param("billingAmountMinor", billing.billingAmountMinor())
                .param("pendingAmountMinor", billing.pendingAmountMinor())
                .param("currency", billing.currency())
                .param("managerName", billing.managerName())
                .query(UUID.class)
                .single();
    }

    public UUID insert(String name, String slug, OrganizationStatus status) {
        return jdbc.sql(
                        """
                        INSERT INTO app.organization (name, slug, status)
                        VALUES (:name, :slug, :status)
                        RETURNING id
                        """)
                .param("name", name)
                .param("slug", slug.toLowerCase())
                .param("status", status.name())
                .query(UUID.class)
                .single();
    }

    public record OrganizationSummary(UUID id, String name, OrganizationStatus status, String timezone) {}

    public record OrganizationRecord(
            UUID id, String name, String slug, OrganizationStatus status, boolean systemReserved) {}

    public record OrganizationAddress(
            String addressLine1,
            String addressLine2,
            String city,
            String stateRegion,
            String postalCode,
            String country) {}

    public record OrganizationBilling(
            java.time.LocalDate billDate,
            String billingEmail,
            java.time.LocalDate paidThroughDate,
            Long billingAmountMinor,
            Long pendingAmountMinor,
            String currency,
            String managerName) {}

    public record PrimaryAdmin(
            UUID userId, String username, String email, String firstName, String lastName, String phone) {}

    public record PlatformOrganizationRow(
            UUID id,
            String name,
            String slug,
            OrganizationStatus status,
            java.time.Instant createdAt,
            OrganizationAddress address,
            OrganizationBilling billing,
            java.time.Instant permanentlyBlockedAt,
            String permanentBlockReason) {}
}