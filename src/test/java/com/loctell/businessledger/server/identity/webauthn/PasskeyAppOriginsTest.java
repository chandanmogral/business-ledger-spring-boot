package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.shared.config.PasskeyAppProperties;
import com.loctell.businessledger.server.shared.config.SecurityProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Phase 3A: exact, config-driven native app origins. */
class PasskeyAppOriginsTest {

    /** Bytes 0x00..0x1f. */
    static final String FINGERPRINT =
            "00:01:02:03:04:05:06:07:08:09:0A:0B:0C:0D:0E:0F:10:11:12:13:14:15:16:17:18:19:1A:1B:1C:1D:1E:1F";
    static final String ORIGIN = "android:apk-key-hash:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";
    static final String OTHER_FINGERPRINT =
            "FF:01:02:03:04:05:06:07:08:09:0A:0B:0C:0D:0E:0F:10:11:12:13:14:15:16:17:18:19:1A:1B:1C:1D:1E:1F";

    @Test
    void fingerprintBecomesExactApkKeyHashOrigin() {
        var origins = origins("com.loctell.businessledger", List.of(FINGERPRINT), List.of(), "localhost", List.of());
        assertThat(origins.androidOrigins()).containsExactly(ORIGIN);
        assertThat(origins.isAllowedAndroidOrigin(ORIGIN)).isTrue();
        assertThat(origins.androidPackageName()).isEqualTo("com.loctell.businessledger");
        // Lower-case hex without colons is the same certificate.
        var compact =
                origins("com.loctell.businessledger", List.of(FINGERPRINT.replace(":", "").toLowerCase()), List.of(),
                        "localhost", List.of());
        assertThat(compact.androidOrigins()).containsExactly(ORIGIN);
    }

    @Test
    void nothingIsAcceptedByDefault() {
        var origins = new PasskeyAppOrigins(new PasskeyAppProperties(null, null), security("localhost", List.of()));
        assertThat(origins.androidOrigins()).isEmpty();
        assertThat(origins.isAllowedAndroidOrigin(ORIGIN)).isFalse();
        assertThat(origins.iosAppIds()).isEmpty();
    }

    @Test
    void invalidAndroidSettingsStopStartup() {
        assertThatThrownBy(() -> origins("com.x.app", List.of("*"), List.of(), "localhost", List.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> origins("com.x.app", List.of("AB:CD"), List.of(), "localhost", List.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> origins("com.x.app", List.of(FINGERPRINT + ":00"), List.of(), "localhost", List.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> origins("not a package", List.of(FINGERPRINT), List.of(), "localhost", List.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> origins(null, List.of(FINGERPRINT), List.of(), "localhost", List.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> origins("com.x.app", List.of(), List.of(), "localhost", List.of()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void iosFailsClosedWithoutARealAssociatedDomain() {
        assertThatThrownBy(() -> origins(null, List.of(), List.of("ABCDE12345.com.x.app"), "localhost",
                        List.of("http://localhost:8080")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> origins(null, List.of(), List.of("ABCDE12345.com.x.app"), "ledger.example.org",
                        List.of("https://app.example.org")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> origins(null, List.of(), List.of("bad"), "ledger.example.org",
                        List.of("https://ledger.example.org")))
                .isInstanceOf(IllegalStateException.class);
        var ok = origins(null, List.of(), List.of("ABCDE12345.com.x.app"), "ledger.example.org",
                List.of("https://ledger.example.org"));
        assertThat(ok.iosAppIds()).containsExactly("ABCDE12345.com.x.app");
        assertThat(ok.androidOrigins()).isEmpty();
    }

    @Test
    void resolverAcceptsOnlyTheConfiguredAppOriginAndKeepsBrowserRules() {
        SecurityProperties props = security("business-ledger-test", List.of("https://ledger.example.org"));
        var appOrigins = new PasskeyAppOrigins(
                new PasskeyAppProperties(
                        new PasskeyAppProperties.Android("com.loctell.businessledger", List.of(FINGERPRINT)), null),
                props);
        var resolver = new WebAuthnOriginResolver(
                props, new MockEnvironment().withProperty("spring.profiles.active", "prod"), appOrigins);
        assertThat(resolver.resolveBrowserOrigin(ORIGIN)).isEqualTo(ORIGIN);
        assertThat(resolver.resolveBrowserOrigin(" " + ORIGIN + " ")).isEqualTo(ORIGIN);
        String other = "android:apk-key-hash:" + PasskeyAppOrigins.toApkKeyHash(OTHER_FINGERPRINT);
        assertThatThrownBy(() -> resolver.resolveBrowserOrigin(other))
                .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);
        assertThatThrownBy(() -> resolver.resolveBrowserOrigin(ORIGIN + "x"))
                .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);
        assertThatThrownBy(() -> resolver.resolveBrowserOrigin("android:apk-key-hash:*"))
                .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);
        assertThat(resolver.resolveBrowserOrigin("https://ledger.example.org")).isEqualTo("https://ledger.example.org");
        assertThatThrownBy(() -> resolver.resolveBrowserOrigin("https://evil.example.org"))
                .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);

        var unconfigured = new WebAuthnOriginResolver(
                props,
                new MockEnvironment().withProperty("spring.profiles.active", "prod"),
                new PasskeyAppOrigins(new PasskeyAppProperties(null, null), props));
        assertThatThrownBy(() -> unconfigured.resolveBrowserOrigin(ORIGIN))
                .isInstanceOf(WebAuthnPasskeyService.WebAuthnException.class);
    }

    private static PasskeyAppOrigins origins(
            String packageName, List<String> certs, List<String> iosAppIds, String rpId, List<String> allowed) {
        return new PasskeyAppOrigins(
                new PasskeyAppProperties(
                        new PasskeyAppProperties.Android(packageName, certs), new PasskeyAppProperties.Ios(iosAppIds)),
                security(rpId, allowed));
    }

    private static SecurityProperties security(String rpId, List<String> allowedOrigins) {
        return new SecurityProperties(
                new SecurityProperties.WebAuthn(rpId, "test", allowedOrigins, 300, true),
                new SecurityProperties.Jwt("iss", "aud", "classpath:jwt-test-key.pem", "kid", 300),
                new SecurityProperties.Session(3600, 86400),
                new SecurityProperties.RateLimit(60, 30),
                new SecurityProperties.Cors(false, List.of()));
    }
}
