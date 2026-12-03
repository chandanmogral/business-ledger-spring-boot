package com.loctell.businessledger.server.shared.config;

import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Resolves which BFF role-password defaults are permitted from active Spring profiles.
 *
 * <p>Allowed combinations:
 *
 * <ul>
 *   <li>Exactly {@code local} — local default password allowed
 *   <li>Exactly {@code test} — test default password allowed
 *   <li>Any other non-empty set that does not include {@code local} or {@code test} — explicit strong password
 *       required
 * </ul>
 *
 * <p>Rejected before Flyway: empty/missing profiles or Spring Boot's implicit {@code default} profile only;
 * {@code local} or {@code test} combined with any other profile (including {@code qa,local}); or {@code local} and
 * {@code test} together.
 */
public final class SpringProfilePolicy {

    private static final Set<String> LOCAL_ONLY = Set.of("local");
    private static final Set<String> TEST_ONLY = Set.of("test");
    private static final Set<String> IMPLICIT_DEFAULT_ONLY = Set.of("default");

    public enum Mode {
        LOCAL_ONLY,
        TEST_ONLY,
        DEPLOYMENT
    }

    private SpringProfilePolicy() {}

    public static Mode resolveMode(String[] activeProfiles) {
        Set<String> active = normalizeActiveProfiles(activeProfiles);
        if (active.isEmpty() || active.equals(IMPLICIT_DEFAULT_ONLY)) {
            throw new IllegalStateException(
                    "At least one Spring profile must be active (for example local, test, or production)");
        }

        if (active.equals(LOCAL_ONLY)) {
            return Mode.LOCAL_ONLY;
        }
        if (active.equals(TEST_ONLY)) {
            return Mode.TEST_ONLY;
        }

        if (active.contains("local") || active.contains("test")) {
            throw new IllegalStateException(
                    "Spring profiles local and test must each be the only active profile");
        }

        return Mode.DEPLOYMENT;
    }

    public static boolean isExclusiveDevProfileMode(String[] activeProfiles) {
        Mode mode = resolveMode(activeProfiles);
        return mode == Mode.LOCAL_ONLY || mode == Mode.TEST_ONLY;
    }

    /**
     * Active profiles as seen during environment post-processing (merges {@code SpringApplication} additional profiles
     * and {@code spring.profiles.active} before they are always reflected in {@code getActiveProfiles()}.
     */
    public static String[] collectActiveProfiles(ConfigurableEnvironment environment, SpringApplication application) {
        LinkedHashSet<String> merged = new LinkedHashSet<>();
        if (environment != null) {
            merged.addAll(Arrays.asList(environment.getActiveProfiles()));
            String fromProperty = environment.getProperty("spring.profiles.active");
            if (StringUtils.hasText(fromProperty)) {
                for (String token : fromProperty.split(",")) {
                    if (StringUtils.hasText(token)) {
                        merged.add(token.trim());
                    }
                }
            }
        }
        if (application != null) {
            merged.addAll(application.getAdditionalProfiles());
        }
        return merged.toArray(new String[0]);
    }

    private static Set<String> normalizeActiveProfiles(String[] activeProfiles) {
        if (activeProfiles == null || activeProfiles.length == 0) {
            return Set.of();
        }
        return Arrays.stream(activeProfiles)
                .map(p -> p.toLowerCase(Locale.ROOT).trim())
                .filter(p -> !p.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}