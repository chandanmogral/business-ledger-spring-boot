package com.loctell.businessledger.server.organizations.invitations.delivery;

import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/** Authenticated encryption for delivery-only invitation secrets (never logged). */
@Component
public class InvitationDeliveryCipher {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;

    private final InvitationDeliveryKeyRing keyRing;
    private final InvitationDeliveryKeyMaterial keyMaterial;

    public InvitationDeliveryCipher(InvitationDeliveryKeyRing keyRing, InvitationDeliveryKeyMaterial keyMaterial) {
        this.keyRing = keyRing;
        this.keyMaterial = keyMaterial;
    }

    public byte[] encrypt(String rawToken) {
        try {
            SecretKey key = new SecretKeySpec(keyRing.keyBytesForEncrypt(), "AES");
            byte[] iv = keyMaterial.newIv();
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] cipherBytes = cipher.doFinal(rawToken.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(iv.length + cipherBytes.length).put(iv).put(cipherBytes).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Invitation delivery encryption failed", e);
        }
    }

    public String decrypt(byte[] ciphertextBlob, String keyId) {
        try {
            if (ciphertextBlob.length <= GCM_IV_LENGTH) {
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
            return new String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8);
        } catch (InvitationDeliveryDecryptionException e) {
            throw e;
        } catch (GeneralSecurityException e) {
            throw InvitationDeliveryDecryptionException.missingKey();
        }
    }
}