package com.loctell.businessledger.server.shared.config;

import org.springframework.util.StringUtils;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates the {@code web_bff_session} role password before Flyway substitutes it into V12 SQL.
 * Only a constrained charset is allowed so single-quoted PostgreSQL literals cannot be broken.
 */
public final class WebBffRolePasswordPolicy {

    public static final String LOCAL_DEFAULT = "local_web_bff_only";
    public static final String TEST_DEFAULT = "test_web_bff_only";

    private static final Set<String> KNOWN_WEAK_DEFAULTS = Set.of(LOCAL_DEFAULT, TEST_DEFAULT);

    private static final Pattern SAFE_FLYWAY_LITERAL =
            Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{15,127}$");

    private WebBffRolePasswordPolicy() {}

    public static String resolveForProfileMode(SpringProfilePolicy.Mode mode, String rawPassword) {
        final String password;
        if (mode == SpringProfilePolicy.Mode.TEST_ONLY) {
            password = TEST_DEFAULT;
        } else if (mode == SpringProfilePolicy.Mode.LOCAL_ONLY) {
            password = LOCAL_DEFAULT;
        } else {
            String configured = rawPassword != null ? rawPassword.trim() : "";
            if (!StringUtils.hasText(configured)) {
                throw new IllegalStateException(
                        "WEB_BFF_DB_PASSWORD must be set for non-local, non-test deployments");
            }
            if (KNOWN_WEAK_DEFAULTS.contains(configured)) {
                throw new IllegalStateException(
                        "WEB_BFF_DB_PASSWORD must not use a known local/test default outside local/test profiles");
            }
            password = configured;
        }
        validateSqlSafeFormat(password);
        return password;
    }

    public static void validateSqlSafeFormat(String password) {
        if (!SAFE_FLYWAY_LITERAL.matcher(password).matches()) {
            throw new IllegalStateException(
                    "WEB_BFF_DB_PASSWORD must be 16-128 characters and use only letters, digits, '.', '_', '-' "
                            + "(no quotes or SQL metacharacters) so Flyway can provision the role safely");
        }
    }
}