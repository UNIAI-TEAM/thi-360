package vn.unicom.thi360.shared.security;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "thi360.security")
public record PrincipalKeyProperties(
        @NotBlank(message = "thi360.security.principal-key must not be blank")
        String principalKey
) {

    public static final int MIN_KEY_BYTES = 32;

    @AssertTrue(message = "thi360.security.principal-key must be at least 32 UTF-8 bytes")
    public boolean isPrincipalKeyLengthValid() {
        return principalKey != null
                && !principalKey.isBlank()
                && principalKey.getBytes(StandardCharsets.UTF_8).length >= MIN_KEY_BYTES;
    }

    public byte[] keyBytes() {
        if (!isPrincipalKeyLengthValid()) {
            throw new IllegalStateException("thi360.security.principal-key must be at least 32 UTF-8 bytes");
        }
        return principalKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public String toString() {
        return "PrincipalKeyProperties[principalKey=***]";
    }
}
