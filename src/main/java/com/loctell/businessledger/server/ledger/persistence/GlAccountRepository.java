package com.loctell.businessledger.server.ledger.persistence;

import com.loctell.businessledger.server.ledger.domain.GlAccount;
import com.loctell.businessledger.server.ledger.domain.GlAccountStatus;
import com.loctell.businessledger.server.ledger.domain.GlAccountType;
import com.loctell.businessledger.server.ledger.domain.NormalBalance;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class GlAccountRepository {

    private final JdbcClient jdbc;

    public GlAccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public GlAccount insert(
            UUID organizationId,
            String code,
            String name,
            GlAccountType type,
            NormalBalance normalBalance,
            UUID parentAccountId) {
        return jdbc.sql(
                        """
                        INSERT INTO app.gl_account
                        (organization_id, code, name, account_type, normal_balance, parent_account_id, status)
                        VALUES (:orgId, :code, :name, :type, :normalBalance, :parentId, 'ACTIVE')
                        RETURNING id, organization_id, code, name, account_type, normal_balance,
                                  parent_account_id, status, created_at, updated_at
                        """)
                .param("orgId", organizationId)
                .param("code", code)
                .param("name", name)
                .param("type", type.name())
                .param("normalBalance", normalBalance.name())
                .param("parentId", parentAccountId)
                .query(this::mapRow)
                .single();
    }

    /**
     * Returns the account with this code, creating it when missing. Concurrent callers converge on the same
     * row through the (organization_id, code) unique constraint.
     */
    public GlAccount findOrInsertByCode(
            UUID organizationId, String code, String name, GlAccountType type, NormalBalance normalBalance) {
        jdbc.sql(
                        """
                        INSERT INTO app.gl_account
                        (organization_id, code, name, account_type, normal_balance, parent_account_id, status)
                        VALUES (:orgId, :code, :name, :type, :normalBalance, NULL, 'ACTIVE')
                        ON CONFLICT (organization_id, code) DO NOTHING
                        """)
                .param("orgId", organizationId)
                .param("code", code)
                .param("name", name)
                .param("type", type.name())
                .param("normalBalance", normalBalance.name())
                .update();
        return jdbc.sql(
                        """
                        SELECT id, organization_id, code, name, account_type, normal_balance,
                               parent_account_id, status, created_at, updated_at
                        FROM app.gl_account
                        WHERE organization_id = :orgId AND code = :code
                        """)
                .param("orgId", organizationId)
                .param("code", code)
                .query(this::mapRow)
                .single();
    }

    public Optional<GlAccount> findByOrganizationAndId(UUID organizationId, UUID accountId) {
        return jdbc.sql(
                        """
                        SELECT id, organization_id, code, name, account_type, normal_balance,
                               parent_account_id, status, created_at, updated_at
                        FROM app.gl_account
                        WHERE organization_id = :orgId AND id = :id
                        """)
                .param("orgId", organizationId)
                .param("id", accountId)
                .query(this::mapRow)
                .optional();
    }

    public List<GlAccount> listByOrganization(UUID organizationId, GlAccountStatus statusFilter) {
        var spec =
                jdbc.sql(
                        """
                        SELECT id, organization_id, code, name, account_type, normal_balance,
                               parent_account_id, status, created_at, updated_at
                        FROM app.gl_account
                        WHERE organization_id = :orgId
                        """
                                + (statusFilter == null ? "" : " AND status = :status")
                                + " ORDER BY code ASC");
        spec = spec.param("orgId", organizationId);
        if (statusFilter != null) {
            spec = spec.param("status", statusFilter.name());
        }
        return spec.query(this::mapRow).list();
    }

    public Optional<GlAccount> updateMetadata(
            UUID organizationId, UUID accountId, String name, GlAccountStatus status) {
        return jdbc.sql(
                        """
                        UPDATE app.gl_account
                        SET name = :name, status = :status, updated_at = NOW()
                        WHERE organization_id = :orgId AND id = :id
                        RETURNING id, organization_id, code, name, account_type, normal_balance,
                                  parent_account_id, status, created_at, updated_at
                        """)
                .param("name", name)
                .param("status", status.name())
                .param("orgId", organizationId)
                .param("id", accountId)
                .query(this::mapRow)
                .optional();
    }

  public boolean hasChildAccounts(UUID organizationId, UUID accountId) {
    Integer count =
        jdbc.sql(
                """
                SELECT COUNT(*) FROM app.gl_account
                WHERE organization_id = :orgId AND parent_account_id = :id AND status = 'ACTIVE'
                """)
            .param("orgId", organizationId)
            .param("id", accountId)
            .query(Integer.class)
            .single();
    return count != null && count > 0;
  }

    private GlAccount mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new GlAccount(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getString("code"),
                rs.getString("name"),
                GlAccountType.valueOf(rs.getString("account_type")),
                NormalBalance.valueOf(rs.getString("normal_balance")),
                rs.getObject("parent_account_id", UUID.class),
                GlAccountStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}