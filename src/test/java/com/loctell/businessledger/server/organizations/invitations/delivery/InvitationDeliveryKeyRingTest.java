package com.loctell.businessledger.server.organizations.invitations.delivery;

import com.loctell.businessledger.server.shared.config.InvitationProperties;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InvitationDeliveryKeyRingTest {

  private static String aesKeyBase64(int seed) {
    byte[] key = new byte[32];
    for (int i = 0; i < 32; i++) {
      key[i] = (byte) (seed + i);
    }
    return Base64.getEncoder().encodeToString(key);
  }

  private static InvitationProperties props(
      String activeId, Map<String, String> ring, String legacyId, String legacyKey) {
    return new InvitationProperties(
        168,
        new InvitationProperties.Delivery(
            "http://127.0.0.1:8080/invite",
            legacyKey,
            legacyId,
            activeId,
            ring,
            120,
            false));
  }

  @Test
  void encryptUsesActiveKeyAndDecryptsWithStoredKeyIdAfterRotation() {
    String v1 = aesKeyBase64(1);
    String v2 = aesKeyBase64(50);
    Map<String, String> ring = new LinkedHashMap<>();
    ring.put("delivery-v1", v1);
    ring.put("delivery-v2", v2);

    InvitationDeliveryKeyRing ringV1Active = new InvitationDeliveryKeyRing(props("delivery-v1", ring, null, null));
    InvitationDeliveryCipher cipherV1 =
            new InvitationDeliveryCipher(ringV1Active, new InvitationDeliveryKeyMaterial(ringV1Active));
    byte[] blob = cipherV1.encrypt("opaque-token-rotation-case");
    assertThat(ringV1Active.activeKeyId()).isEqualTo("delivery-v1");

    InvitationDeliveryKeyRing ringV2Active = new InvitationDeliveryKeyRing(props("delivery-v2", ring, null, null));
    InvitationDeliveryCipher cipherV2 =
            new InvitationDeliveryCipher(ringV2Active, new InvitationDeliveryKeyMaterial(ringV2Active));
  assertThat(cipherV2.decrypt(blob, "delivery-v1")).isEqualTo("opaque-token-rotation-case");
    assertThat(cipherV2.encrypt("opaque-token-rotation-case")).isNotEqualTo(blob);
    assertThat(ringV2Active.activeKeyId()).isEqualTo("delivery-v2");
  }

  @Test
  void unknownKeyIdFailsWithoutExposingDetails() {
    Map<String, String> ring = Map.of("delivery-v1", aesKeyBase64(3));
    InvitationDeliveryKeyRing keyRing = new InvitationDeliveryKeyRing(props("delivery-v1", ring, null, null));
    assertThatThrownBy(() -> keyRing.keyBytesForDecrypt("missing-retired-key"))
        .isInstanceOf(InvitationDeliveryDecryptionException.class)
        .hasMessage(InvitationDeliveryDecryptionException.RETRYABLE_MESSAGE);
  }

  @Test
  void legacySingleKeyPropertiesPopulateRing() {
    String key = aesKeyBase64(7);
    InvitationProperties legacy =
        props(null, Map.of(), "legacy-delivery", key);
    InvitationDeliveryKeyRing keyRing = new InvitationDeliveryKeyRing(legacy);
    assertThat(keyRing.activeKeyId()).isEqualTo("legacy-delivery");
    assertThat(keyRing.isConfigured()).isTrue();
    assertThat(keyRing.configuredKeyIds()).containsExactly("legacy-delivery");
  }

  @Test
  void rejectsInvalidKeyLength() {
    Map<String, String> ring = Map.of("delivery-v1", Base64.getEncoder().encodeToString(new byte[] {1, 2, 3}));
    assertThatThrownBy(() -> new InvitationDeliveryKeyRing(props("delivery-v1", ring, null, null)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void strictProductionRejectsTestOnlyKeyMaterial() {
    Map<String, String> ring = Map.of("test-delivery-key", Base64.getEncoder().encodeToString(new byte[32]));
    var properties = props("test-delivery-key", ring, null, null);
    assertThatThrownBy(() -> InvitationDeliveryKeyRing.strictFromProperties(properties))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("test-only");
  }

  @Test
  void strictRequiresActiveKeyInRing() {
    Map<String, String> ring = Map.of("delivery-v1", aesKeyBase64(11));
    var properties = props("delivery-v2", ring, null, null);
    assertThatThrownBy(() -> InvitationDeliveryKeyRing.strictFromProperties(properties))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Active invitation delivery");
  }
}