package com.loctell.businessledger.server.ledgers.persistence;

import com.loctell.businessledger.server.ledgers.domain.LedgerAccountRole;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class LedgerAccountRoleRepository {

    private final JdbcClient jdbc;

    public LedgerAccountRoleRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void upsertRole(UUID organizationId, UUID ledgerId, LedgerAccountRole role, UUID accountId) {
        jdbc.sql(
                        """
                        INSERT INTO app.ledger_account_role (organization_id, ledger_id, role, account_id)
                        VALUES (:orgId, :ledgerId, :role, :accountId)
                        ON CONFLICT (organization_id, ledger_id, role)
                        DO UPDATE SET account_id = EXCLUDED.account_id
                        """)
                .param("orgId", organizationId)
                .param("ledgerId", ledgerId)
                .param("role", role.name())
                .param("accountId", accountId)
                .update();
    }

    public Optional<UUID> findAccountId(UUID organizationId, UUID ledgerId, LedgerAccountRole role) {
        return jdbc.sql(
                        """
                        SELECT account_id FROM app.ledger_account_role
                        WHERE organization_id = :orgId AND ledger_id = :ledgerId AND role = :role
                        """)
                .param("orgId", organizationId)
                .param("ledgerId", ledgerId)
                .param("role", role.name())
                .query(UUID.class)
                .optional();
    }

    public Map<LedgerAccountRole, UUID> loadRoles(UUID organizationId, UUID ledgerId) {
        List<RoleRow> rows =
                jdbc.sql(
                                """
                                SELECT role, account_id FROM app.ledger_account_role
                                WHERE organization_id = :orgId AND ledger_id = :ledgerId
                                """)
                        .param("orgId", organizationId)
                        .param("ledgerId", ledgerId)
                        .query((rs, n) -> new RoleRow(rs.getString("role"), rs.getObject("account_id", UUID.class)))
                        .list();
        EnumMap<LedgerAccountRole, UUID> map = new EnumMap<>(LedgerAccountRole.class);
        for (RoleRow row : rows) {
            map.put(LedgerAccountRole.valueOf(row.role()), row.accountId());
        }
        return map;
    }

    private record RoleRow(String role, UUID accountId) {}
}