package com.loctell.businessledger.server.identity.webauthn;

import com.loctell.businessledger.server.shared.config.SecurityProperties;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;

@Component
public class WebAuthnOriginResolver {

    private final SecurityProperties securityProperties;
    private final Environment environment;
    private final PasskeyAppOrigins appOrigins;

    public WebAuthnOriginResolver(
            SecurityProperties securityProperties, Environment environment, PasskeyAppOrigins appOrigins) {
        this.securityProperties = securityProperties;
        this.environment = environment;
        this.appOrigins = appOrigins;
    }

    /** Header a native app uses for its {@code android:apk-key-hash:...} origin (it sends no Origin). */
    public static final String APP_ORIGIN_HEADER = "X-Passkey-App-Origin";

    /**
     * The ceremony origin a request claims: the browser {@code Origin} header when present, otherwise the
     * native app header. Using a separate header keeps native requests out of CORS processing.
     */
    public static String ceremonyOriginHeader(jakarta.servlet.http.HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank()) {
            return origin;
        }
        return request.getHeader(APP_ORIGIN_HEADER);
    }

    /**
     * Resolves the ceremony origin. Browser {@code Origin} headers must match the configured exact web
     * allowlist (unchanged). A native Android client sends its {@code android:apk-key-hash:...} origin,
     * which must exactly equal one computed from the configured signing certificates. The resolved
     * origin is stored with the challenge, and the assertion's client data origin must equal it.
     */
    public String resolveBrowserOrigin(String originHeader) {
        if (originHeader == null || originHeader.isBlank()) {
            throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
        }
        String normalized = originHeader.trim();
        if (normalized.startsWith(PasskeyAppOrigins.ANDROID_ORIGIN_PREFIX)) {
            if (!appOrigins.isAllowedAndroidOrigin(normalized)) {
                throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
            }
            return normalized;
        }
        List<String> allowed = securityProperties.webauthn().allowedOrigins();
        if (allowed.stream().noneMatch(o -> o.equals(normalized))) {
            throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
        }
        validateOriginPolicy(normalized);
        return normalized;
    }

    private void validateOriginPolicy(String origin) {
        if (origin.contains("*")) {
            throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
        }
        URI uri = URI.create(origin);
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
        }
        if (environment.matchesProfiles("local", "test")) {
            if ("http".equalsIgnoreCase(scheme)
                    && ("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()))) {
                return;
            }
        }
        if (!"https".equalsIgnoreCase(scheme)) {
            throw new WebAuthnPasskeyService.WebAuthnException("Authentication failed");
        }
    }
}