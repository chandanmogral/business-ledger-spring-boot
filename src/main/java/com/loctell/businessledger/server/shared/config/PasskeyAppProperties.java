package com.loctell.businessledger.server.shared.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Native-app passkey settings (Phase 3A). Everything is empty by default, which means no native app
 * origin is accepted. Values are validated when {@code PasskeyAppOrigins} is created, so bad settings
 * stop startup.
 *
 * <ul>
 *   <li>{@code android.package-name}: application id of the signed Android app.
 *   <li>{@code android.signing-cert-sha256}: SHA-256 fingerprints of the app signing certificates, as
 *       printed by {@code keytool -list -v} or {@code gradlew signingReport} (hex, colons optional).
 *       Each one becomes the exact origin {@code android:apk-key-hash:<base64url>}.
 *   <li>{@code ios.app-ids}: {@code TEAMID.bundle.id} values. iOS passkeys use the RP ID web origin
 *       ({@code https://<rp-id>}), so these are only accepted when that origin is configured.
 * </ul>
 */
@ConfigurationProperties(prefix = "business-ledger.passkey-apps")
public record PasskeyAppProperties(Android android, Ios ios) {

    public PasskeyAppProperties {
        android = android == null ? new Android(null, List.of()) : android;
        ios = ios == null ? new Ios(List.of()) : ios;
    }

    public record Android(String packageName, List<String> signingCertSha256) {
        public Android {
            signingCertSha256 = signingCertSha256 == null ? List.of() : List.copyOf(signingCertSha256);
        }
    }

    public record Ios(List<String> appIds) {
        public Ios {
            appIds = appIds == null ? List.of() : List.copyOf(appIds);
        }
    }
}
