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

    public java.util.Optional<Profile> findByUserId(UUID userId) {
        return jdbc.sql(
                        """
                        SELECT first_name, last_name, phone_primary, phone_secondary, address_line1, address_line2,
                               city, state_region, postal_code
                        FROM app.user_profile WHERE user_id = :userId
                        """)
                .param("userId", userId)
                .query((rs, rowNum) -> new Profile(
                        rs.getString("first_name"),
                        rs.getString("last_name"),
                        rs.getString("phone_primary"),
                        rs.getString("phone_secondary"),
                        rs.getString("address_line1"),
                        rs.getString("address_line2"),
                        rs.getString("city"),
                        rs.getString("state_region"),
                        rs.getString("postal_code")))
                .optional();
    }

    /** Replaces the whole profile the account holder edits on the Settings page, creating it when missing. */
    public void upsert(UUID userId, Profile profile) {
        jdbc.sql(
                        """
                        INSERT INTO app.user_profile
                            (user_id, first_name, last_name, phone_primary, phone_secondary, address_line1, address_line2,
                             city, state_region, postal_code)
                        VALUES (:userId, :firstName, :lastName, :phonePrimary, :phoneSecondary, :addressLine1, :addressLine2,
                                :city, :stateRegion, :postalCode)
                        ON CONFLICT (user_id) DO UPDATE
                        SET first_name = EXCLUDED.first_name, last_name = EXCLUDED.last_name,
                            phone_primary = EXCLUDED.phone_primary, phone_secondary = EXCLUDED.phone_secondary,
                            address_line1 = EXCLUDED.address_line1, address_line2 = EXCLUDED.address_line2,
                            city = EXCLUDED.city, state_region = EXCLUDED.state_region,
                            postal_code = EXCLUDED.postal_code, updated_at = NOW()
                        """)
                .param("userId", userId)
                .param("firstName", profile.firstName())
                .param("lastName", profile.lastName())
                .param("phonePrimary", profile.phonePrimary())
                .param("phoneSecondary", profile.phoneSecondary())
                .param("addressLine1", profile.addressLine1())
                .param("addressLine2", profile.addressLine2())
                .param("city", profile.city())
                .param("stateRegion", profile.stateRegion())
                .param("postalCode", profile.postalCode())
                .update();
    }

    public record Profile(
            String firstName,
            String lastName,
            String phonePrimary,
            String phoneSecondary,
            String addressLine1,
            String addressLine2,
            String city,
            String stateRegion,
            String postalCode) {}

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
