package com.loctell.businessledger.server.organizations.invitations.delivery;

import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.UUID;

/**
 * Authenticated encryption for the invitation-create replay token. AAD binds organization, invitation, and
 * idempotency key. Plaintext is never logged.
 */
@Component
public class InvitationReplayCipher {

    static final String AAD_PREFIX = "invitation-replay-v1:";
    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;

    private final InvitationDeliveryKeyRing keyRing;
    private final InvitationDeliveryKeyMaterial keyMaterial;

    public InvitationReplayCipher(InvitationDeliveryKeyRing keyRing, InvitationDeliveryKeyMaterial keyMaterial) {
        this.keyRing = keyRing;
        this.keyMaterial = keyMaterial;
    }

    public String activeKeyId() {
        return keyRing.activeKeyId();
    }

    public byte[] encrypt(String rawToken, UUID organizationId, UUID invitationId, String idempotencyKey) {
        try {
            SecretKey key = new SecretKeySpec(keyRing.keyBytesForEncrypt(), "AES");
            byte[] iv = keyMaterial.newIv();
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aad(organizationId, invitationId, idempotencyKey));
            byte[] cipherBytes = cipher.doFinal(rawToken.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(iv.length + cipherBytes.length).put(iv).put(cipherBytes).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Invitation replay encryption failed", e);
        }
    }

    public String decrypt(
            byte[] ciphertextBlob, String keyId, UUID organizationId, UUID invitationId, String idempotencyKey) {
        try {
            if (ciphertextBlob == null || ciphertextBlob.length <= GCM_IV_LENGTH) {
                throw InvitationDeliveryDecryptionException.missingKey();
            }
            ByteBuffer buffer = ByteBuffer.wrap(ciphertextBlob);
            byte[] iv = new byte[GCM_IV_LENGTH];
            buffer.get(iv);
            byte[] cipherBytes = new byte[buffer.remaining()];
            buffer.get(cipherBytes);
            SecretKey key = new SecretKeySpec(keyRing.keyBytesForDecrypt(keyId), "AES");
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aad(organizationId, invitationId, idempotencyKey));
            return new String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8);
        } catch (InvitationDeliveryDecryptionException e) {
            throw e;
        } catch (GeneralSecurityException e) {
            throw InvitationDeliveryDecryptionException.missingKey();
        }
    }

    static byte[] aad(UUID organizationId, UUID invitationId, String idempotencyKey) {
        String value = AAD_PREFIX + organizationId + ":" + invitationId + ":" + idempotencyKey;
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
