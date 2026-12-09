package vn.unicom.thi360.ai.infrastructure;

import jakarta.validation.constraints.AssertTrue;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import vn.unicom.thi360.shared.crypto.AesGcmText;

@Validated
@ConfigurationProperties(prefix = "thi360.ai")
public record AiEncryptionProperties(String encKey) {

    @AssertTrue(message = "thi360.ai.enc-key must be a Base64-encoded 32-byte (256-bit) AES key")
    public boolean isEncKeyValidOrBlank() {
        return encKey == null || encKey.isBlank() || AesGcmText.isValidBase64Key(encKey);
    }

    public boolean isConfigured() {
        return encKey != null && !encKey.isBlank();
    }
}
