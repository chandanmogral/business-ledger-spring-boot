package com.loctell.businessledger.server.identity.session;

import com.loctell.businessledger.server.shared.config.SecurityProperties;
import com.loctell.businessledger.server.shared.security.AuthenticatedUser;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

@Service
public class JwtTokenService {

    private final SecurityProperties securityProperties;
    private final RSAPrivateKey privateKey;
    private final RSAPublicKey publicKey;

    public JwtTokenService(SecurityProperties securityProperties, ResourceLoader resourceLoader) {
        this.securityProperties = securityProperties;
        var loaded = loadKeyPair(resourceLoader, securityProperties.jwt().signingKeyLocation());
        this.privateKey = loaded.privateKey();
        this.publicKey = loaded.publicKey();
    }

    /** Keyed digest for idempotency. The JWT private key never leaves this service. */
    public byte[] hmacSha256(String payload) {
        try {
            byte[] key = MessageDigest.getInstance("SHA-256").digest(privateKey.getEncoded());
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    public AccessTokenIssueResult issueAccessToken(UUID userId) {
        Instant now = Instant.now();
        Instant exp = now.plus(securityProperties.accessTokenTtl());
        String jti = UUID.randomUUID().toString();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(securityProperties.jwt().issuer())
                .subject(userId.toString())
                .audience(securityProperties.jwt().audience())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(exp))
                .jwtID(jti)
                .build();
        try {
            SignedJWT signedJwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256)
                            .keyID(securityProperties.jwt().signingKeyId())
                            .build(),
                    claims);
            signedJwt.sign(new RSASSASigner(privateKey));
            return new AccessTokenIssueResult(signedJwt.serialize(), exp, jti);
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to sign access token", e);
        }
    }

    public AuthenticatedUser parseAndValidate(String rawToken) {
        try {
            SignedJWT jwt = SignedJWT.parse(rawToken);
            if (!jwt.verify(new RSASSAVerifier(publicKey))) {
                throw new InvalidAccessTokenException("Invalid token signature");
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            if (!securityProperties.jwt().issuer().equals(claims.getIssuer())) {
                throw new InvalidAccessTokenException("Invalid issuer");
            }
            if (!claims.getAudience().contains(securityProperties.jwt().audience())) {
                throw new InvalidAccessTokenException("Invalid audience");
            }
            Date exp = claims.getExpirationTime();
            if (exp == null || exp.toInstant().isBefore(Instant.now())) {
                throw new InvalidAccessTokenException("Token expired");
            }
            UUID userId = UUID.fromString(claims.getSubject());
            return new AuthenticatedUser(userId);
        } catch (InvalidAccessTokenException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidAccessTokenException("Invalid access token");
        }
    }

    private static KeyPairResources loadKeyPair(ResourceLoader resourceLoader, String location) {
        try {
            Resource resource = resourceLoader.getResource(location);
            try (InputStream in = resource.getInputStream()) {
                String pem = new String(in.readAllBytes()).replace("\r", "");
                String privatePem = extractPemBlock(pem, "PRIVATE KEY");
                String publicPem = extractPemBlock(pem, "PUBLIC KEY");
                RSAPrivateKey privateKey = (RSAPrivateKey)
                        KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(decodePem(privatePem)));
                RSAPublicKey publicKey = (RSAPublicKey)
                        KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(decodePem(publicPem)));
                return new KeyPairResources(privateKey, publicKey);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load JWT signing key from " + location, e);
        }
    }

    private static String extractPemBlock(String pem, String type) {
        String begin = "-----BEGIN " + type + "-----";
        String end = "-----END " + type + "-----";
        int start = pem.indexOf(begin);
        int finish = pem.indexOf(end);
        if (start < 0 || finish < 0) {
            throw new IllegalStateException("PEM block " + type + " not found");
        }
        return pem.substring(start + begin.length(), finish).replaceAll("\\s", "");
    }

    private static byte[] decodePem(String base64) {
        return Base64.getDecoder().decode(base64);
    }

    private record KeyPairResources(RSAPrivateKey privateKey, RSAPublicKey publicKey) {}

    public record AccessTokenIssueResult(String token, Instant expiresAt, String jti) {}
}