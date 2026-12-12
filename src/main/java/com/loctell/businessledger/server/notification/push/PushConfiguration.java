package com.loctell.businessledger.server.notification.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loctell.businessledger.server.shared.config.SpringProfilePolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Picks how pushes are sent: Firebase when push is enabled, a recorder in the local and test profiles, and otherwise
 * nothing (push off).
 */
@Configuration
@EnableConfigurationProperties(PushProperties.class)
public class PushConfiguration {

    private static final Logger log = LoggerFactory.getLogger(PushConfiguration.class);

    @Bean
    PushDeliveryGateway pushDeliveryGateway(PushProperties properties, ObjectMapper objectMapper, Environment environment) {
        if (properties.enabled()) {
            // Fails at startup when the service account is missing or unreadable, rather than at the first push.
            log.info("Push notifications are on (Firebase Cloud Messaging)");
            return new FcmPushDeliveryGateway(properties, objectMapper);
        }
        if (SpringProfilePolicy.isExclusiveDevProfileMode(environment.getActiveProfiles())) {
            return new RecordingPushDeliveryGateway();
        }
        return new UnavailablePushDeliveryGateway();
    }
}
