package vn.unicom.thi360.shared.storage;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.Optional;

public interface ObjectStorage {

    void put(String key, byte[] content, String contentType);

    Optional<byte[]> get(String key);

    void delete(String key);

    boolean exists(String key);

    /** Streams the whole object. The default buffers it through {@link #get}; real stores override. */
    default Optional<StoredObject> open(String key) {
        return get(key).map(bytes -> new StoredObject(new ByteArrayInputStream(bytes), bytes.length, bytes.length));
    }

    /**
     * Streams bytes {@code start..endInclusive} of the object; {@code endInclusive} past the end is
     * clamped to the last byte, {@code start} must lie inside the object. The default slices
     * {@link #get}; real stores override so only the range is read.
     */
    default Optional<StoredObject> openRange(String key, long start, long endInclusive) {
        ByteRange range = new ByteRange(start, endInclusive);
        return get(key).map(bytes -> {
            byte[] slice = Arrays.copyOfRange(
                    bytes, Math.toIntExact(range.start()), (int) Math.min(range.end() + 1, bytes.length));
            return new StoredObject(new ByteArrayInputStream(slice), slice.length, bytes.length);
        });
    }
}
