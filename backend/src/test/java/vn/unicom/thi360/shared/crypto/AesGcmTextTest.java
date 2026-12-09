package vn.unicom.thi360.shared.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.shared.storage.EncryptedObjectStorage;
import vn.unicom.thi360.shared.storage.FileEncryptionProperties;
import vn.unicom.thi360.shared.storage.InMemoryObjectStorage;

class AesGcmTextTest {

    private static final String BASE_SHA_KEY = "dGhpMzYwLWRldi1vbmx5LWFlcy0yNTYta2V5LTAwMDA=";
    private static final String OTHER_KEY = "dGhpMzYwLWRldi1vbmx5LWFlcy0yNTYta2V5LTAwMDE=";

    // Fixed ciphertexts produced by unmodified EncryptedObjectStorage at base_sha 2dc4dc28.
    private static final String LEGACY_TEXT_CIPHERTEXT =
            "VDM2MAG5qLnRxC/ZGQSnGcwzCUCHJaWj/AO+ZYhaZpRNtjJy+UrlZiJUCODh94l22zVcFTVFH5ic2IUDFQNer6285Q==";
    private static final String LEGACY_OBJECT_ENVELOPE_BASE64 =
            "VDM2MAHwcVD8d7zIZ2HJ5QzSay//qyV1gFiYI0uw191NHZ4xqNTAFOO/vsrk3Xgy0f0h0kApjw==";

    @Test
    void decryptsCiphertextProducedByEncryptedObjectStorageBeforeExtraction() {
        AesGcmText cipher = AesGcmText.fromBase64Key(BASE_SHA_KEY);
        assertThat(cipher.decryptText(LEGACY_TEXT_CIPHERTEXT))
                .isEqualTo("sk-test-legacy-cipher-payload-0123");

        InMemoryObjectStorage raw = new InMemoryObjectStorage();
        raw.put("legacy-obj", Base64.getDecoder().decode(LEGACY_OBJECT_ENVELOPE_BASE64), "application/octet-stream");
        EncryptedObjectStorage storage = new EncryptedObjectStorage(raw, new FileEncryptionProperties(BASE_SHA_KEY));

        assertThat(storage.decryptText(LEGACY_TEXT_CIPHERTEXT))
                .isEqualTo("sk-test-legacy-cipher-payload-0123");
        assertThat(storage.getDecrypted("legacy-obj"))
                .isPresent()
                .get()
                .satisfies(bytes -> assertThat(new String(bytes, StandardCharsets.UTF_8))
                        .isEqualTo("batch-password-payload"));
    }

    @Test
    void roundTripsTextAndUsesDistinctIvPerEncryption() {
        AesGcmText cipher = AesGcmText.fromBase64Key(BASE_SHA_KEY);
        String plaintext = "sk-test-roundtrip-key-9876";

        String first = cipher.encryptText(plaintext);
        String second = cipher.encryptText(plaintext);

        assertThat(first).isNotEqualTo(plaintext).isNotEqualTo(second);
        assertThat(cipher.decryptText(first)).isEqualTo(plaintext);
        assertThat(cipher.decryptText(second)).isEqualTo(plaintext);
        assertThat(cipher.encryptText(null)).isNull();
        assertThat(cipher.decryptText(null)).isNull();
    }

    @Test
    void rejectsWrongKeyTamperedCiphertextAndInvalidKeyLength() {
        AesGcmText wrongKeyCipher = AesGcmText.fromBase64Key(OTHER_KEY);
        assertThatThrownBy(() -> wrongKeyCipher.decryptText(LEGACY_TEXT_CIPHERTEXT))
                .isInstanceOf(IllegalStateException.class);

        byte[] tampered = Base64.getDecoder().decode(LEGACY_TEXT_CIPHERTEXT);
        tampered[tampered.length - 1] ^= 0x01;
        AesGcmText cipher = AesGcmText.fromBase64Key(BASE_SHA_KEY);
        assertThatThrownBy(() -> cipher.decryptText(Base64.getEncoder().encodeToString(tampered)))
                .isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> AesGcmText.fromBase64Key(Base64.getEncoder().encodeToString(new byte[16])))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(AesGcmText.isValidBase64Key("not-base64!!!")).isFalse();
        assertThat(AesGcmText.isValidBase64Key(BASE_SHA_KEY)).isTrue();
    }
}
