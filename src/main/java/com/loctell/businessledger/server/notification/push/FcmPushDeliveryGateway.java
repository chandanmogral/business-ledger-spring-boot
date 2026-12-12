package com.loctell.businessledger.server.notification.push;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

/**
 * Sends pushes through the Firebase Cloud Messaging HTTP v1 API, signed in with a Firebase service account. The
 * account's short-lived access token is cached and renewed before it expires. Tokens and keys are never logged.
 */
public class FcmPushDeliveryGateway implements PushDeliveryGateway {

    static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
    static final String FCM_BASE_URL = "https://fcm.googleapis.com";
    /** Android notification channel the app creates for these notifications. */
    static final String ANDROID_CHANNEL_ID = "ledger_notifications";

    private static final Logger log = LoggerFactory.getLogger(FcmPushDeliveryGateway.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final ObjectMapper objectMapper;
    private final HttpClient http;
    private final Clock clock;
    private final String fcmBaseUrl;
    private final String projectId;
    private final String clientEmail;
    private final String tokenUri;
    private final PrivateKey privateKey;

    private String accessToken;
    private Instant accessTokenRenewAt = Instant.EPOCH;

    public FcmPushDeliveryGateway(PushProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, FCM_BASE_URL, Clock.systemUTC());
    }

    FcmPushDeliveryGateway(PushProperties properties, ObjectMapper objectMapper, String fcmBaseUrl, Clock clock) {
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.fcmBaseUrl = fcmBaseUrl;
        this.http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
        JsonNode account = readServiceAccount(properties.credentialsFile());
        this.clientEmail = requiredText(account, "client_email");
        this.tokenUri = account.path("token_uri").asText("https://oauth2.googleapis.com/token");
        this.privateKey = parsePrivateKey(requiredText(account, "private_key"));
        String configuredProject = properties.firebaseProjectId();
        this.projectId = configuredProject == null || configuredProject.isBlank()
                ? requiredText(account, "project_id")
                : configuredProject.trim();
    }

    @Override
    public boolean isConfigured() {
        return true;
    }

    @Override
    public PushResult send(PushMessage message) {
        try {
            HttpResponse<String> response = post(message, currentAccessToken());
            if (response.statusCode() == 401) {
                // The cached access token was refused: sign in again once.
                invalidateAccessToken();
                response = post(message, currentAccessToken());
            }
            return interpret(response.statusCode(), response.body());
        } catch (IOException | TokenExchangeException e) {
            log.warn("FCM push failed: {}", e.getMessage());
            return PushResult.RETRY;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return PushResult.RETRY;
        }
    }

    private HttpResponse<String> post(PushMessage message, String bearer) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(fcmBaseUrl + "/v1/projects/" + projectId + "/messages:send"))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + bearer)
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body(message)))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** The FCM v1 message: a visible notification, plus data the app reads when it is tapped. */
    String body(PushMessage message) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode msg = root.putObject("message");
        msg.put("token", message.token());
        ObjectNode notification = msg.putObject("notification");
        notification.put("title", message.title());
        if (message.body() != null && !message.body().isBlank()) {
            notification.put("body", message.body());
        }
        ObjectNode data = msg.putObject("data");
        message.data().forEach((key, value) -> {
            if (value != null) {
                data.put(key, value);
            }
        });
        ObjectNode android = msg.putObject("android");
        android.put("priority", "HIGH");
        android.putObject("notification").put("channel_id", ANDROID_CHANNEL_ID);
        ObjectNode apns = msg.putObject("apns");
        apns.putObject("headers").put("apns-priority", "10");
        apns.putObject("payload").putObject("aps").put("sound", "default");
        try {
            return objectMapper.writeValueAsString(root);
        } catch (IOException e) {
            throw new IllegalStateException("Push message could not be written", e);
        }
    }

    /** Maps an FCM answer to what the worker should do. See the FCM v1 error codes. */
    PushResult interpret(int status, String body) {
        if (status >= 200 && status < 300) {
            return PushResult.DELIVERED;
        }
        String errorCode = errorCode(body);
        if ("UNREGISTERED".equals(errorCode) || status == 404) {
            return PushResult.INVALID_TOKEN;
        }
        if ("SENDER_ID_MISMATCH".equals(errorCode)) {
            return PushResult.INVALID_TOKEN;
        }
        if (status == 400 && ("INVALID_ARGUMENT".equals(errorCode) || errorCode == null)) {
            // Our message is fixed in shape, so a 400 almost always means a malformed or foreign token.
            return PushResult.INVALID_TOKEN;
        }
        if (status == 429 || status >= 500 || status == 401) {
            return PushResult.RETRY;
        }
        log.warn("FCM refused a push: status {} code {}", status, errorCode);
        return PushResult.REJECTED;
    }

    private String errorCode(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode error = objectMapper.readTree(body).path("error");
            for (JsonNode detail : error.path("details")) {
                if (detail.hasNonNull("errorCode")) {
                    return detail.get("errorCode").asText();
                }
            }
            return error.hasNonNull("status") ? error.get("status").asText() : null;
        } catch (IOException e) {
            return null;
        }
    }

    private synchronized String currentAccessToken() throws IOException, InterruptedException {
        if (accessToken != null && clock.instant().isBefore(accessTokenRenewAt)) {
            return accessToken;
        }
        Instant now = clock.instant();
        String form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                + "&assertion=" + URLEncoder.encode(signedAssertion(now), StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(tokenUri))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new TokenExchangeException("Firebase sign-in refused with status " + response.statusCode());
        }
        JsonNode json = objectMapper.readTree(response.body());
        String token = json.path("access_token").asText(null);
        if (token == null || token.isBlank()) {
            throw new TokenExchangeException("Firebase sign-in returned no access token");
        }
        long expiresIn = json.path("expires_in").asLong(3600);
        accessToken = token;
        // Renew a minute early so a push never goes out with a token about to expire.
        accessTokenRenewAt = now.plusSeconds(Math.max(0, expiresIn - 60));
        return accessToken;
    }

    private synchronized void invalidateAccessToken() {
        accessToken = null;
        accessTokenRenewAt = Instant.EPOCH;
    }

    private String signedAssertion(Instant now) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(clientEmail)
                .subject(clientEmail)
                .audience(tokenUri)
                .claim("scope", SCOPE)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(3600)))
                .jwtID(UUID.randomUUID().toString())
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).build(), claims);
        try {
            jwt.sign(new RSASSASigner(privateKey));
        } catch (JOSEException e) {
            throw new TokenExchangeException("Firebase sign-in could not be signed");
        }
        return jwt.serialize();
    }

    private JsonNode readServiceAccount(String file) {
        if (file == null || file.isBlank()) {
            throw new IllegalStateException(
                    "Push is enabled but no Firebase service account is set: set FIREBASE_CREDENTIALS_FILE");
        }
        try {
            JsonNode account = objectMapper.readTree(Files.readString(Path.of(file.trim())));
            if (!"service_account".equals(account.path("type").asText())) {
                throw new IllegalStateException("FIREBASE_CREDENTIALS_FILE is not a Firebase service account key");
            }
            return account;
        } catch (IOException e) {
            throw new IllegalStateException("FIREBASE_CREDENTIALS_FILE could not be read", e);
        }
    }

    private static String requiredText(JsonNode node, String field) {
        String value = node.path(field).asText("");
        if (value.isBlank()) {
            throw new IllegalStateException("Firebase service account key has no " + field);
        }
        return value;
    }

    private static PrivateKey parsePrivateKey(String pem) {
        String base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Firebase service account private key could not be read");
        }
    }

    static class TokenExchangeException extends RuntimeException {
        TokenExchangeException(String message) {
            super(message);
        }
    }
}
