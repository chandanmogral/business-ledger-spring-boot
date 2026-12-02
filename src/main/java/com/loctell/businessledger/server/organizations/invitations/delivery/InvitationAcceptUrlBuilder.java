package com.loctell.businessledger.server.organizations.invitations.delivery;

import com.loctell.businessledger.server.shared.config.InvitationProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@Component
public class InvitationAcceptUrlBuilder {

    private final InvitationProperties invitationProperties;

    public InvitationAcceptUrlBuilder(InvitationProperties invitationProperties) {
        this.invitationProperties = invitationProperties;
    }

    /** Builds an accept URL; caller must not log the returned value. */
    public String build(String rawToken) {
        String base = invitationProperties.delivery().acceptBaseUrl();
        return UriComponentsBuilder.fromUriString(base)
                .queryParam(
                        "t",
                        URLEncoder.encode(rawToken.trim(), StandardCharsets.UTF_8))
                .build(true)
                .toUriString();
    }
}