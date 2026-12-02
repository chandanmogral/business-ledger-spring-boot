package com.loctell.businessledger.server.ledgers.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class OrgBankAccountRepository {

    private final JdbcClient jdbc;

    public OrgBankAccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void setBankAccount(UUID organizationId, UUID accountId) {
        jdbc.sql(
                        """
                        INSERT INTO app.org_bank_account (organization_id, account_id)
                        VALUES (:orgId, :accountId)
                        ON CONFLICT (organization_id) DO UPDATE SET account_id = EXCLUDED.account_id
                        """)
                .param("orgId", organizationId)
                .param("accountId", accountId)
                .update();
    }

    public Optional<UUID> findBankAccount(UUID organizationId) {
        return jdbc.sql("SELECT account_id FROM app.org_bank_account WHERE organization_id = :orgId")
                .param("orgId", organizationId)
                .query(UUID.class)
                .optional();
    }
}