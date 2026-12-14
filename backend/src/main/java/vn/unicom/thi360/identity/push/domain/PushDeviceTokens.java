package vn.unicom.thi360.identity.push.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

public final class PushDeviceTokens {

    private PushDeviceTokens() {}

    public static byte[] sha256(String token) {
        Objects.requireNonNull(token, "token must not be null");
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
