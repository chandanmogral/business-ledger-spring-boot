package com.loctell.businessledger.server.business.persistence;

import com.loctell.businessledger.server.business.domain.BusinessRole;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class BusinessUserAssignmentRepository {

    private final JdbcClient jdbc;

    public BusinessUserAssignmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<BusinessRole> findActiveRole(UUID organizationId, UUID userId, UUID businessId) {
        return jdbc.sql(
                        """
                        SELECT business_role
                        FROM app.business_user_assignment
                        WHERE organization_id = :organizationId
                          AND user_id = :userId
                          AND business_id = :businessId
                          AND status = 'ACTIVE'
                          AND revoked_at IS NULL
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .param("businessId", businessId)
                .query((rs, rowNum) -> BusinessRole.valueOf(rs.getString("business_role")))
                .optional();
    }

    public List<AssignmentRow> listActiveForUser(UUID organizationId, UUID userId) {
        return jdbc.sql(
                        """
                        SELECT business_id, business_role
                        FROM app.business_user_assignment
                        WHERE organization_id = :organizationId
                          AND user_id = :userId
                          AND status = 'ACTIVE'
                          AND revoked_at IS NULL
                        ORDER BY business_id
                        """)
                .param("organizationId", organizationId)
                .param("userId", userId)
                .query((rs, rowNum) ->
                        new AssignmentRow(rs.getObject("business_id", UUID.class), BusinessRole.valueOf(rs.getString("business_role"))))
                .list();
    }

    public record AssignmentRow(UUID businessId, BusinessRole businessRole) {}
}