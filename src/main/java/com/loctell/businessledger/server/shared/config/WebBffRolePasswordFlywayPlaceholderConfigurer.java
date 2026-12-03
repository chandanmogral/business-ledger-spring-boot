package com.loctell.businessledger.server.shared.config;

import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.HashMap;
import java.util.Map;

/** Validates Spring profiles and resolves the Flyway {@code web_bff_role_password} placeholder before migrations run. */
final class WebBffRolePasswordFlywayPlaceholderConfigurer {

    static final String PLACEHOLDER_PROPERTY = "spring.flyway.placeholders.web_bff_role_password";
    static final String PROPERTY_SOURCE_NAME = "webBffRolePasswordFlywayPlaceholder";

    private WebBffRolePasswordFlywayPlaceholderConfigurer() {}

    static void apply(ConfigurableEnvironment environment, SpringApplication application) {
        String[] activeProfiles = SpringProfilePolicy.collectActiveProfiles(environment, application);
        SpringProfilePolicy.Mode mode = SpringProfilePolicy.resolveMode(activeProfiles);
        String raw = environment.getProperty("WEB_BFF_DB_PASSWORD");
        String resolved = WebBffRolePasswordPolicy.resolveForProfileMode(mode, raw);
        Map<String, Object> props = new HashMap<>();
        props.put(PLACEHOLDER_PROPERTY, resolved);
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(PROPERTY_SOURCE_NAME, props));
    }
}