package com.loctell.businessledger.server.organizations.invitations.delivery;

import com.loctell.businessledger.server.shared.config.InvitationProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InvitationAcceptUrlBuilderTest {

    @Test
    void placesTokenInFragmentNotQuery() {
        var builder = new InvitationAcceptUrlBuilder(
                new InvitationProperties(168, new InvitationProperties.Delivery("http://127.0.0.1:3000/invite/accept", null, "k", null, null, 300, false)));
        String url = builder.build("token-with-special+chars");
        assertThat(url).startsWith("http://127.0.0.1:3000/invite/accept#t=");
        assertThat(url).doesNotContain("?t=");
        assertThat(url).contains("token-with-special%2Bchars");
    }

    @Test
    void rejectsBaseUrlWithFragment() {
        var builder = new InvitationAcceptUrlBuilder(
                new InvitationProperties(168, new InvitationProperties.Delivery("http://127.0.0.1:3000/invite#bad", null, "k", null, null, 300, false)));
        assertThatThrownBy(() -> builder.build("x")).isInstanceOf(IllegalStateException.class);
    }
}