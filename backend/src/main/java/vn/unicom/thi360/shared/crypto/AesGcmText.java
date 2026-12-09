package vn.unicom.thi360.shared.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class AesGcmText {

    public static final int REQUIRED_KEY_BYTES = 32;

    private static final String AES_GCM = "AES/GCM/NoPadding";
    private static final byte[] MAGIC = {'T', '3', '6', '0'};
    private static final byte VERSION_1 = 1;
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final int HEADER_BYTES = MAGIC.length + 1 + IV_LENGTH_BYTES;

    private final SecretKey secretKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public AesGcmText(byte[] rawKey) {
        Objects.requireNonNull(rawKey, "rawKey must not be null");
        if (rawKey.length != REQUIRED_KEY_BYTES) {
            throw new IllegalArgumentException("AES-256 key must be exactly 32 bytes");
        }
        this.secretKey = new SecretKeySpec(rawKey, "AES");
    }

    public static AesGcmText fromBase64Key(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalArgumentException("Base64 AES-256 key must not be blank");
        }
        byte[] rawKey;
        try {
            rawKey = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("AES-256 key must be valid Base64", ex);
        }
        return new AesGcmText(rawKey);
    }

    public static boolean isValidBase64Key(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            return false;
        }
        try {
            return Base64.getDecoder().decode(base64Key.trim()).length == REQUIRED_KEY_BYTES;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public String encryptText(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        return Base64.getEncoder().encodeToString(encryptBytes(plaintext.getBytes(StandardCharsets.UTF_8)));
    }

    public String decryptText(String encodedCiphertext) {
        if (encodedCiphertext == null) {
            return null;
        }
        byte[] envelope = Base64.getDecoder().decode(encodedCiphertext);
        return new String(decryptBytes(envelope), StandardCharsets.UTF_8);
    }

    public byte[] encryptBytes(byte[] plaintext) {
        Objects.requireNonNull(plaintext, "plaintext must not be null");
        byte[] iv = new byte[IV_LENGTH_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext);
            ByteBuffer out = ByteBuffer.allocate(HEADER_BYTES + ciphertext.length);
            out.put(MAGIC);
            out.put(VERSION_1);
            out.put(iv);
            out.put(ciphertext);
            return out.array();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to encrypt payload", ex);
        }
    }

    public byte[] decryptBytes(byte[] envelope) {
        Objects.requireNonNull(envelope, "envelope must not be null");
        if (envelope.length <= HEADER_BYTES) {
            throw new IllegalStateException("Encrypted payload is truncated");
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (envelope[i] != MAGIC[i]) {
                throw new IllegalStateException("Encrypted payload has invalid header");
            }
        }
        if (envelope[MAGIC.length] != VERSION_1) {
            throw new IllegalStateException("Unsupported encrypted payload version: " + envelope[MAGIC.length]);
        }
        byte[] iv = Arrays.copyOfRange(envelope, MAGIC.length + 1, HEADER_BYTES);
        byte[] ciphertext = Arrays.copyOfRange(envelope, HEADER_BYTES, envelope.length);
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            return cipher.doFinal(ciphertext);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to decrypt payload", ex);
        }
    }
}
