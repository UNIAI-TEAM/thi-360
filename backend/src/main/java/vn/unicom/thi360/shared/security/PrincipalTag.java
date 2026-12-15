package vn.unicom.thi360.shared.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public record PrincipalTag(String value) {

    public static final String HEADER_NAME = "Thi360-Principal";

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

    public PrincipalTag {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("PrincipalTag value must not be blank");
        }
    }

    public static PrincipalTag of(Realm realm, UUID accountId, byte[] key) {
        Objects.requireNonNull(realm, "realm must not be null");
        Objects.requireNonNull(accountId, "accountId must not be null");
        if (key == null || key.length < PrincipalKeyProperties.MIN_KEY_BYTES) {
            throw new IllegalArgumentException("thi360.security.principal-key must be at least 32 UTF-8 bytes");
        }
        String payload = realm.name() + ":" + accountId;
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(key, HMAC_ALGORITHM));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return new PrincipalTag(URL_ENCODER.encodeToString(digest));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 for Thi360-Principal", ex);
        }
    }

    public boolean matches(String candidate) {
        if (candidate == null || candidate.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(
                value.getBytes(StandardCharsets.UTF_8),
                candidate.getBytes(StandardCharsets.UTF_8));
    }
}
