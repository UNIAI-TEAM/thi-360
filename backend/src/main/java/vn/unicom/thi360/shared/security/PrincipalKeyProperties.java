package vn.unicom.thi360.shared.security;

import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "thi360.security")
public record PrincipalKeyProperties(String principalKey) {

    public static final int MIN_KEY_BYTES = 32;

    public byte[] keyBytes() {
        return principalKey == null ? new byte[0] : principalKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public String toString() {
        return "PrincipalKeyProperties[principalKey=***]";
    }
}
