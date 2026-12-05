package com.loctell.businessledger.server.business.persistence;

import com.loctell.businessledger.server.business.domain.BusinessStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class BusinessRepository {

    private final JdbcClient jdbc;

    public BusinessRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<BusinessRow> findByOrganizationAndId(UUID organizationId, UUID businessId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, name, status
                        FROM app.business
                        WHERE organization_id = :organizationId AND id = :businessId
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .query((rs, rowNum) -> mapRow(rs))
                .optional();
    }

    public UUID insert(UUID organizationId, String name) {
        return jdbc.sql(
                        """
                        INSERT INTO app.business (organization_id, name, status)
                        VALUES (:organizationId, :name, 'ACTIVE')
                        RETURNING id
                        """)
                .param("organizationId", organizationId)
                .param("name", name.trim())
                .query(UUID.class)
                .single();
    }

    public boolean updateName(UUID organizationId, UUID businessId, String name) {
        return jdbc.sql(
                        """
                        UPDATE app.business
                        SET name = :name, updated_at = NOW()
                        WHERE organization_id = :organizationId AND id = :businessId
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .param("name", name.trim())
                .update() == 1;
    }

    public boolean updateStatus(UUID organizationId, UUID businessId, BusinessStatus status) {
        return jdbc.sql(
                        """
                        UPDATE app.business
                        SET status = :status, updated_at = NOW()
                        WHERE organization_id = :organizationId AND id = :businessId
                        """)
                .param("organizationId", organizationId)
                .param("businessId", businessId)
                .param("status", status.name())
                .update() == 1;
    }

    public List<BusinessRow> listAllForOrganization(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, name, status
                        FROM app.business
                        WHERE organization_id = :organizationId
                        ORDER BY status ASC, name ASC, id ASC
                        """)
                .param("organizationId", organizationId)
                .query((rs, rowNum) -> mapRow(rs))
                .list();
    }

    public List<BusinessRow> listActiveForOrganization(UUID organizationId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, name, status
                        FROM app.business
                        WHERE organization_id = :organizationId AND status = 'ACTIVE'
                        ORDER BY name ASC, id ASC
                        """)
                .param("organizationId", organizationId)
                .query((rs, rowNum) -> mapRow(rs))
                .list();
    }

    public List<BusinessRow> listAccessibleToUser(UUID organizationId, UUID userId, boolean orgAdmin) {
        if (orgAdmin) {
            return listActiveForOrganization(organizationId);
        }
        return jdbc.sql(
                        """
                        SELECT DISTINCT b.id, b.organization_id, b.name, b.status
                        FROM app.business b
                        JOIN app.business_user_assignment a
                          ON a.organization_id = b.organization_id AND a.business_id = b.id
                        WHERE b.organization_id = :organizationId
                          AND b.status = 'ACTIVE'
                          AND a.user_id = :userId
                          AND a.status = 'ACTIVE'
                          AND a.revoked_at IS NULL
                        ORDER BY b.name ASC, b.id ASC
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .query((rs, rowNum) -> mapRow(rs))
                .list();
    }

    private static BusinessRow mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new BusinessRow(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getString("name"),
                BusinessStatus.valueOf(rs.getString("status")));
    }

    public record BusinessRow(UUID id, UUID organizationId, String name, BusinessStatus status) {}
}