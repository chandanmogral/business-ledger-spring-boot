package com.loctell.businessledger.server.organizations.invitations.delivery;

import com.loctell.businessledger.server.shared.config.InvitationProperties;
import org.springframework.stereotype.Component;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@Component
public class InvitationAcceptUrlBuilder {

    private final InvitationProperties invitationProperties;

    public InvitationAcceptUrlBuilder(InvitationProperties invitationProperties) {
        this.invitationProperties = invitationProperties;
    }

    /** Builds an accept URL; caller must not log the returned value. Token is placed in the URL fragment only. */
    public String build(String rawToken) {
        String base = invitationProperties.delivery().acceptBaseUrl().strip();
        String encoded = URLEncoder.encode(rawToken.trim(), StandardCharsets.UTF_8);
        if (base.contains("#")) {
            throw new IllegalStateException("Invitation accept base URL must not include a fragment");
        }
        return base + "#t=" + encoded;
    }
}