package vn.unicom.thi360.shared.storage;

import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.shared.crypto.AesGcmText;

@Component
public class EncryptedObjectStorage {

    private final ObjectStorage objectStorage;
    private final AesGcmText cipher;

    public EncryptedObjectStorage(ObjectStorage objectStorage, FileEncryptionProperties properties) {
        this.objectStorage = Objects.requireNonNull(objectStorage, "objectStorage must not be null");
        Objects.requireNonNull(properties, "properties must not be null");
        if (!properties.isEncKeyValid()) {
            throw new IllegalArgumentException(
                    "thi360.file.enc-key must be a Base64-encoded 32-byte AES key");
        }
        this.cipher = AesGcmText.fromBase64Key(properties.encKey());
    }

    public void putEncrypted(String key, byte[] plaintext) {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(plaintext, "plaintext must not be null");
        objectStorage.put(key, cipher.encryptBytes(plaintext), "application/octet-stream");
    }

    public Optional<byte[]> getDecrypted(String key) {
        Objects.requireNonNull(key, "key must not be null");
        return objectStorage.get(key).map(cipher::decryptBytes);
    }

    public void delete(String key) {
        objectStorage.delete(key);
    }

    public boolean exists(String key) {
        return objectStorage.exists(key);
    }

    public String encryptText(String plaintext) {
        return cipher.encryptText(plaintext);
    }

    public String decryptText(String encodedCiphertext) {
        return cipher.decryptText(encodedCiphertext);
    }
}
