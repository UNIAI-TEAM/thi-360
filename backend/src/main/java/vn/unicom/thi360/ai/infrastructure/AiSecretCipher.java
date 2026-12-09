package vn.unicom.thi360.ai.infrastructure;

import java.util.Objects;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.domain.SecretKey;
import vn.unicom.thi360.shared.crypto.AesGcmText;

@Component
public class AiSecretCipher {

    private final AesGcmText cipher;

    public AiSecretCipher(AiEncryptionProperties properties) {
        Objects.requireNonNull(properties, "properties must not be null");
        if (properties.isConfigured()) {
            this.cipher = AesGcmText.fromBase64Key(properties.encKey());
        } else {
            this.cipher = null;
        }
    }

    public String encrypt(SecretKey secretKey) {
        Objects.requireNonNull(secretKey, "secretKey must not be null");
        return requireCipher().encryptText(secretKey.expose());
    }

    public SecretKey decrypt(String encryptedValue) {
        Objects.requireNonNull(encryptedValue, "encryptedValue must not be null");
        return new SecretKey(requireCipher().decryptText(encryptedValue));
    }

    private AesGcmText requireCipher() {
        if (cipher == null) {
            throw new IllegalStateException("thi360.ai.enc-key is required (set THI360_AI_ENC_KEY)");
        }
        return cipher;
    }
}
