package com.loctell.businessledger.server.notification.push;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The Firebase gateway against a local stand-in for Google's token and FCM endpoints. No network. */
class FcmPushDeliveryGatewayTest {

    @TempDir Path dir;

    final ObjectMapper objectMapper = new ObjectMapper();
    final List<String> assertions = new ArrayList<>();
    final List<JsonNode> sentMessages = new ArrayList<>();
    final List<String> bearers = new ArrayList<>();
    final AtomicInteger tokenExchanges = new AtomicInteger();
    volatile int fcmStatus = 200;
    volatile String fcmBody = "{\"name\":\"projects/p/messages/1\"}";

    HttpServer server;
    KeyPair keys;
    String base;

    @BeforeEach
    void start() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keys = generator.generateKeyPair();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> {
            String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            for (String pair : form.split("&")) {
                if (pair.startsWith("assertion=")) {
                    assertions.add(URLDecoder.decode(pair.substring(10), StandardCharsets.UTF_8));
                }
            }
            int n = tokenExchanges.incrementAndGet();
            respond(exchange, 200, "{\"access_token\":\"access-" + n + "\",\"expires_in\":3600}");
        });
        server.createContext("/v1/projects/ledger-test/messages:send", exchange -> {
            bearers.add(exchange.getRequestHeaders().getFirst("Authorization"));
            sentMessages.add(objectMapper.readTree(exchange.getRequestBody()));
            respond(exchange, fcmStatus, fcmBody);
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void signsInWithTheServiceAccountAndSendsAVisibleNotificationWithData() throws Exception {
        FcmPushDeliveryGateway gateway = gateway("");

        PushResult first = gateway.send(message("device-1"));
        PushResult second = gateway.send(message("device-2"));

        assertThat(first).isEqualTo(PushResult.DELIVERED);
        assertThat(second).isEqualTo(PushResult.DELIVERED);
        // One sign-in, reused while it is valid.
        assertThat(tokenExchanges.get()).isEqualTo(1);
        assertThat(bearers).containsOnly("Bearer access-1");

        SignedJWT jwt = SignedJWT.parse(assertions.get(0));
        assertThat(jwt.verify(new RSASSAVerifier((RSAPublicKey) keys.getPublic()))).isTrue();
        assertThat(jwt.getJWTClaimsSet().getIssuer()).isEqualTo("push@ledger-test.iam.gserviceaccount.com");
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly(base + "/token");
        assertThat(jwt.getJWTClaimsSet().getStringClaim("scope")).isEqualTo(FcmPushDeliveryGateway.SCOPE);

        JsonNode msg = sentMessages.get(0).path("message");
        assertThat(msg.path("token").asText()).isEqualTo("device-1");
        assertThat(msg.path("notification").path("title").asText()).isEqualTo("₹2,500.00 invoice waiting for approval");
        assertThat(msg.path("notification").path("body").asText()).isEqualTo("Shop main · from Ravi");
        assertThat(msg.path("data").path("link").asText()).isEqualTo("/approvals");
        assertThat(msg.path("android").path("priority").asText()).isEqualTo("HIGH");
        assertThat(msg.path("android").path("notification").path("channel_id").asText())
                .isEqualTo(FcmPushDeliveryGateway.ANDROID_CHANNEL_ID);
    }

    @Test
    void anExpiredAccessTokenIsRenewedOnce() throws Exception {
        FcmPushDeliveryGateway gateway = gateway("");
        gateway.send(message("device-1"));
        fcmStatus = 401;
        fcmBody = "{\"error\":{\"status\":\"UNAUTHENTICATED\"}}";

        assertThat(gateway.send(message("device-1"))).isEqualTo(PushResult.RETRY);
        assertThat(tokenExchanges.get()).isEqualTo(2);
        assertThat(bearers).containsExactly("Bearer access-1", "Bearer access-1", "Bearer access-2");
    }

    @Test
    void firebaseErrorsMapToWhatTheWorkerDoes() throws Exception {
        FcmPushDeliveryGateway gateway = gateway("");
        assertThat(gateway.interpret(404, error("NOT_FOUND", "UNREGISTERED"))).isEqualTo(PushResult.INVALID_TOKEN);
        assertThat(gateway.interpret(400, error("INVALID_ARGUMENT", "INVALID_ARGUMENT"))).isEqualTo(PushResult.INVALID_TOKEN);
        assertThat(gateway.interpret(403, error("PERMISSION_DENIED", "SENDER_ID_MISMATCH"))).isEqualTo(PushResult.INVALID_TOKEN);
        assertThat(gateway.interpret(429, error("RESOURCE_EXHAUSTED", "QUOTA_EXCEEDED"))).isEqualTo(PushResult.RETRY);
        assertThat(gateway.interpret(503, error("UNAVAILABLE", "UNAVAILABLE"))).isEqualTo(PushResult.RETRY);
        assertThat(gateway.interpret(403, error("PERMISSION_DENIED", "THIRD_PARTY_AUTH_ERROR"))).isEqualTo(PushResult.REJECTED);
    }

    @Test
    void theConfiguredProjectWinsAndABadKeyFailsAtStartup() throws Exception {
        assertThat(gateway("ledger-test").send(message("d"))).isEqualTo(PushResult.DELIVERED);

        Path notAKey = dir.resolve("other.json");
        Files.writeString(notAKey, "{\"type\":\"authorized_user\"}");
        assertThatThrownBy(() -> new FcmPushDeliveryGateway(
                        new PushProperties(true, "", notAKey.toString(), true, 5000, 5, 60), objectMapper))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not a Firebase service account");
        assertThatThrownBy(() -> new FcmPushDeliveryGateway(new PushProperties(true, "", "", true, 5000, 5, 60), objectMapper))
                .hasMessageContaining("FIREBASE_CREDENTIALS_FILE");
    }

    @Test
    void retryDelaysGrowAndAreCapped() {
        assertThat(PushOutboxProcessor.retryDelaySeconds(1)).isEqualTo(30);
        assertThat(PushOutboxProcessor.retryDelaySeconds(2)).isEqualTo(60);
        assertThat(PushOutboxProcessor.retryDelaySeconds(3)).isEqualTo(120);
        assertThat(PushOutboxProcessor.retryDelaySeconds(9)).isEqualTo(600);
    }

    private FcmPushDeliveryGateway gateway(String projectOverride) throws IOException {
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(keys.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        Map<String, String> account = Map.of(
                "type", "service_account",
                "project_id", "ledger-test",
                "client_email", "push@ledger-test.iam.gserviceaccount.com",
                "private_key", pem,
                "token_uri", base + "/token");
        Path file = dir.resolve("sa.json");
        Files.writeString(file, objectMapper.writeValueAsString(account));
        return new FcmPushDeliveryGateway(
                new PushProperties(true, projectOverride, file.toString(), true, 5000, 5, 60), objectMapper, base, Clock.systemUTC());
    }

    private static PushMessage message(String token) {
        return new PushMessage(token, "₹2,500.00 invoice waiting for approval", "Shop main · from Ravi",
                Map.of("link", "/approvals", "type", "ENTRY_APPROVAL_REQUESTED"));
    }

    private static String error(String status, String code) {
        return "{\"error\":{\"status\":\"" + status + "\",\"details\":[{\"@type\":\"type.googleapis.com/google.firebase.fcm.v1.FcmError\",\"errorCode\":\"" + code + "\"}]}}";
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
