package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.shared.config.PasskeyAppProperties;
import com.loctell.businessledger.server.shared.config.SecurityProperties;
import org.springframework.stereotype.Component;

import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Exact native-app WebAuthn origins derived from configuration (Phase 3A).
 *
 * <p>Android Credential Manager reports {@code android:apk-key-hash:<base64url(sha256(signing cert))>}
 * as the client data origin. Only origins computed from configured certificate fingerprints are
 * accepted; there are no wildcards or prefix matches. The RP ID must also be associated with the app
 * through Digital Asset Links (docs/security.md).
 *
 * <p>iOS passkeys report the RP web origin {@code https://<rp-id>}. Configured iOS app ids are
 * accepted only when the RP ID is a real domain and that exact origin is configured; otherwise startup
 * fails (fail closed). No domain is assumed.
 */
@Component
public class PasskeyAppOrigins {

    public static final String ANDROID_ORIGIN_PREFIX = "android:apk-key-hash:";

    private static final Pattern ANDROID_PACKAGE = Pattern.compile("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+");
    private static final Pattern HEX_FINGERPRINT = Pattern.compile("([0-9A-Fa-f]{2}:?){31}[0-9A-Fa-f]{2}");
    private static final Pattern IOS_APP_ID = Pattern.compile("[A-Z0-9]{10}\\.[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*");
    private static final Pattern DOMAIN =
            Pattern.compile("([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z]([a-z0-9-]*[a-z0-9])?");

    private final Set<String> androidOrigins;
    private final String androidPackageName;
    private final List<String> iosAppIds;

    public PasskeyAppOrigins(PasskeyAppProperties properties, SecurityProperties securityProperties) {
        PasskeyAppProperties.Android android = properties.android();
        String packageName = android.packageName() == null ? "" : android.packageName().trim();
        Set<String> origins = new LinkedHashSet<>();
        for (String raw : android.signingCertSha256()) {
            if (raw == null || raw.isBlank()) {
                continue; // an unset environment variable binds as an empty entry
            }
            origins.add(ANDROID_ORIGIN_PREFIX + toApkKeyHash(raw));
        }
        if (!origins.isEmpty() && !ANDROID_PACKAGE.matcher(packageName).matches()) {
            throw new IllegalStateException(
                    "business-ledger.passkey-apps.android.package-name must be a valid application id"
                            + " when signing certificate fingerprints are configured");
        }
        if (origins.isEmpty() && !packageName.isEmpty()) {
            throw new IllegalStateException(
                    "business-ledger.passkey-apps.android.signing-cert-sha256 is required when"
                            + " android.package-name is set");
        }
        this.androidOrigins = Set.copyOf(origins);
        this.androidPackageName = packageName.isEmpty() ? null : packageName;

        List<String> appIds = properties.ios().appIds().stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        if (!appIds.isEmpty()) {
            for (String appId : appIds) {
                if (!IOS_APP_ID.matcher(appId).matches()) {
                    throw new IllegalStateException(
                            "business-ledger.passkey-apps.ios.app-ids entries must be TEAMID.bundle.id");
                }
            }
            String rpId = securityProperties.webauthn().rpId().trim().toLowerCase(Locale.ROOT);
            if (!DOMAIN.matcher(rpId).matches() || rpId.equals("localhost") || rpId.endsWith(".localhost")) {
                throw new IllegalStateException(
                        "iOS passkeys need WEBAUTHN_RP_ID to be the real associated domain; refusing to start");
            }
            if (!securityProperties.webauthn().allowedOrigins().contains("https://" + rpId)) {
                throw new IllegalStateException(
                        "iOS passkeys need https://<WEBAUTHN_RP_ID> in WEBAUTHN_ALLOWED_ORIGINS; refusing to start");
            }
        }
        this.iosAppIds = appIds;
    }

    /** True only for an exact configured Android app origin. */
    public boolean isAllowedAndroidOrigin(String origin) {
        return origin != null && androidOrigins.contains(origin);
    }

    public Set<String> androidOrigins() {
        return androidOrigins;
    }

    public String androidPackageName() {
        return androidPackageName;
    }

    public List<String> iosAppIds() {
        return iosAppIds;
    }

    /** Converts a SHA-256 certificate fingerprint (hex, optional colons) to the apk-key-hash form. */
    static String toApkKeyHash(String fingerprint) {
        String value = fingerprint == null ? "" : fingerprint.trim();
        if (!HEX_FINGERPRINT.matcher(value).matches()) {
            throw new IllegalStateException(
                    "business-ledger.passkey-apps.android.signing-cert-sha256 entries must be"
                            + " 32-byte SHA-256 fingerprints in hex");
        }
        String hex = value.replace(":", "");
        byte[] bytes = new byte[32];
        for (int i = 0; i < 32; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
