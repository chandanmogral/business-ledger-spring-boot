package com.loctell.businessledger.server.identity.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public class UserProfileRepository {

    private final JdbcClient jdbc;

    public UserProfileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Sets name and primary phone, creating a profile without a postal address when the user has none. */
    public void upsertContact(UUID userId, String firstName, String lastName, String phonePrimary) {
        jdbc.sql(
                        """
                        INSERT INTO app.user_profile (user_id, first_name, last_name, phone_primary)
                        VALUES (:userId, :firstName, :lastName, :phone)
                        ON CONFLICT (user_id) DO UPDATE
                        SET first_name = EXCLUDED.first_name, last_name = EXCLUDED.last_name,
                            phone_primary = EXCLUDED.phone_primary, updated_at = NOW()
                        """)
                .param("userId", userId)
                .param("firstName", firstName)
                .param("lastName", lastName)
                .param("phone", phonePrimary)
                .update();
    }

    public void insert(
            UUID userId,
            String firstName,
            String lastName,
            String phonePrimary,
            String phoneSecondary,
            String addressLine1,
            String addressLine2,
            String city,
            String stateRegion,
            String postalCode) {
        jdbc.sql(
                        """
                        INSERT INTO app.user_profile (
                          user_id, first_name, last_name, phone_primary, phone_secondary,
                          address_line1, address_line2, city, state_region, postal_code
                        ) VALUES (
                          :userId, :firstName, :lastName, :phonePrimary, :phoneSecondary,
                          :addressLine1, :addressLine2, :city, :stateRegion, :postalCode
                        )
                        """)
                .param("userId", userId)
                .param("firstName", firstName)
                .param("lastName", lastName)
                .param("phonePrimary", phonePrimary)
                .param("phoneSecondary", phoneSecondary)
                .param("addressLine1", addressLine1)
                .param("addressLine2", addressLine2)
                .param("city", city)
                .param("stateRegion", stateRegion)
                .param("postalCode", postalCode)
                .update();
    }
}
