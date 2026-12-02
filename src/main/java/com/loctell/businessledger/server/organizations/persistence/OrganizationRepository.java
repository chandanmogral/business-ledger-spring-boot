package com.loctell.businessledger.server.organizations.persistence;

import com.loctell.businessledger.server.organizations.domain.OrganizationStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public class OrganizationRepository {

    private final JdbcClient jdbc;

    public OrganizationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
}