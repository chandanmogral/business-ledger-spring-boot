package com.loctell.businessledger.server.organizations.invitations.delivery;

import com.loctell.businessledger.server.shared.config.InvitationProperties;
import org.springframework.util.StringUtils;

import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Configured AES-256 key ring: one active key for encryption, any retained id for decryption by row {@code key_id}.
 */
public class InvitationDeliveryKeyRing {

    private static final int AES_KEY_BYTES = 32;
    private static final String TEST_KEY_ID = "test-delivery-key";

    private final String activeKeyId;
    private final Map<String, byte[]> keysById;

    public InvitationDeliveryKeyRing(InvitationProperties properties) {
        InvitationProperties.Delivery delivery = properties.delivery();
        Map<String, String> configured = mergeKeyMaterial(delivery);
        String active = resolveActiveKeyId(delivery, configured);
        this.activeKeyId = active;
        this.keysById = decodeAndValidateRing(configured, active, false);
    }

    /** Production-style validation: throws on weak, duplicate, or missing active configuration. */
    public static InvitationDeliveryKeyRing strictFromProperties(InvitationProperties properties) {
        InvitationProperties.Delivery delivery = properties.delivery();
        Map<String, String> configured = mergeKeyMaterial(delivery);
        String active = resolveActiveKeyId(delivery, configured);
        if (!StringUtils.hasText(active)) {
            throw new IllegalStateException("INVITATION_DELIVERY_ACTIVE_KEY_ID must be set");
        }
        if (configured.isEmpty()) {
            throw new IllegalStateException("Invitation delivery encryption key ring is empty");
        }
        Map<String, byte[]> decoded = decodeAndValidateRing(configured, active, true);
        for (var entry : decoded.entrySet()) {
            if (isDisallowedProductionKey(entry.getKey(), entry.getValue())) {
                throw new IllegalStateException(
                        "Invitation delivery encryption keys must not use test-only key material");
            }
        }
        return new InvitationDeliveryKeyRing(active, decoded);
    }

    private InvitationDeliveryKeyRing(String activeKeyId, Map<String, byte[]> keysById) {
        this.activeKeyId = activeKeyId;
        this.keysById = Map.copyOf(keysById);
    }

    public String activeKeyId() {
        return activeKeyId;
    }

    public boolean isConfigured() {
        return StringUtils.hasText(activeKeyId) && keysById.containsKey(activeKeyId);
    }

    public Set<String> configuredKeyIds() {
        return Collections.unmodifiableSet(keysById.keySet());
    }

    public boolean hasDecryptionKey(String keyId) {
        return keyId != null && keysById.containsKey(keyId);
    }

    public byte[] keyBytesForEncrypt() {
        return keyBytesForKeyId(activeKeyId);
    }

    public byte[] keyBytesForDecrypt(String keyId) {
        if (!hasDecryptionKey(keyId)) {
            throw InvitationDeliveryDecryptionException.missingKey();
        }
        return keysById.get(keyId);
    }

    static boolean isDisallowedProductionKey(String keyId, byte[] keyBytes) {
        if (TEST_KEY_ID.equals(keyId)) {
            return true;
        }
        if (keyBytes == null || keyBytes.length != AES_KEY_BYTES) {
            return false;
        }
        for (byte b : keyBytes) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, String> mergeKeyMaterial(InvitationProperties.Delivery delivery) {
        Map<String, String> configured = new LinkedHashMap<>();
        if (delivery.encryptionKeys() != null) {
            delivery.encryptionKeys().forEach((id, material) -> putIfValid(configured, id, material));
        }
        if (StringUtils.hasText(delivery.encryptionKeyId())
                && StringUtils.hasText(delivery.encryptionKeyBase64())) {
            configured.put(delivery.encryptionKeyId().trim(), delivery.encryptionKeyBase64().trim());
        }
        return configured;
    }

    private static void putIfValid(Map<String, String> target, String keyId, String base64Material) {
        if (!StringUtils.hasText(keyId) || !StringUtils.hasText(base64Material)) {
            return;
        }
        String normalizedId = keyId.trim();
        if (target.containsKey(normalizedId)) {
            throw new IllegalStateException("Duplicate invitation delivery encryption key id");
        }
        target.put(normalizedId, base64Material.trim());
    }

    private static String resolveActiveKeyId(
            InvitationProperties.Delivery delivery, Map<String, String> configured) {
        if (StringUtils.hasText(delivery.activeEncryptionKeyId())) {
            return delivery.activeEncryptionKeyId().trim();
        }
        if (StringUtils.hasText(delivery.encryptionKeyId())) {
            return delivery.encryptionKeyId().trim();
        }
        return configured.size() == 1 ? configured.keySet().iterator().next() : null;
    }

    private static Map<String, byte[]> decodeAndValidateRing(
            Map<String, String> configured, String activeKeyId, boolean strict) {
        if (strict && !StringUtils.hasText(activeKeyId)) {
            throw new IllegalStateException("Invitation delivery active encryption key id is required");
        }
        if (strict && !configured.containsKey(activeKeyId)) {
            throw new IllegalStateException(
                    "Active invitation delivery encryption key id is not present in the key ring");
        }
        Map<String, byte[]> decoded = new LinkedHashMap<>();
        for (var entry : configured.entrySet()) {
            byte[] keyBytes = decodeAesKey(entry.getValue(), strict);
            if (decoded.containsKey(entry.getKey())) {
                throw new IllegalStateException("Duplicate invitation delivery encryption key id");
            }
            decoded.put(entry.getKey(), keyBytes);
        }
        return decoded;
    }

    private static byte[] decodeAesKey(String base64, boolean strict) {
        try {
            byte[] raw = Base64.getDecoder().decode(base64);
            if (raw.length != AES_KEY_BYTES) {
                if (strict) {
                    throw new IllegalStateException(
                            "Invitation delivery encryption keys must be 32-byte AES-256 (base64)");
                }
                throw new IllegalStateException("Invalid invitation delivery key length");
            }
            return raw;
        } catch (IllegalArgumentException e) {
            if (strict) {
                throw new IllegalStateException("Invitation delivery encryption key is not valid base64", e);
            }
            throw new IllegalStateException("Invalid invitation delivery key encoding");
        }
    }

    private byte[] keyBytesForKeyId(String keyId) {
        if (!StringUtils.hasText(keyId) || !keysById.containsKey(keyId)) {
            throw new IllegalStateException(
                    "Active invitation delivery encryption key is not configured");
        }
        return keysById.get(keyId);
    }
}