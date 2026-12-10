package com.loctell.businessledger.server.shared.config;

import com.loctell.businessledger.server.organizations.invitations.delivery.InvitationDeliveryKeyRing;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({
    SecurityProperties.class,
    LocalOnlyBootstrapProperties.class,
    InvitationProperties.class,
    PasskeyAppProperties.class
})
public class BusinessLedgerApplicationConfiguration {

    @Bean
    InvitationDeliveryKeyRing invitationDeliveryKeyRing(InvitationProperties invitationProperties) {
        return new InvitationDeliveryKeyRing(invitationProperties);
    }
}