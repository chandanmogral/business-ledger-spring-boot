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

    public java.util.List<OrganizationRecord> listCustomerOrganizations() {
        return jdbc.sql(
                        """
                        SELECT id, name, slug, status, system_reserved
                        FROM app.organization
                        WHERE system_reserved = FALSE
                        ORDER BY name, slug
                        """)
                .query(
                        (rs, rowNum) ->
                                new OrganizationRecord(
                                        rs.getObject("id", UUID.class),
                                        rs.getString("name"),
                                        rs.getString("slug"),
                                        OrganizationStatus.valueOf(rs.getString("status")),
                                        false))
                .list();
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

    public int updateCustomerMetadata(UUID id, String name, OrganizationStatus status) {
        return jdbc.sql(
                        """
                        UPDATE app.organization
                        SET name = :name, status = :status, updated_at = NOW()
                        WHERE id = :id AND system_reserved = FALSE
                        """)
                .param("name", name)
                .param("status", status.name())
                .param("id", id)
                .update();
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
}