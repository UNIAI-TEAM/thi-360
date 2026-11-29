package vn.unicom.thi360.shared.storage;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * An object (or one byte range of it) opened for streaming. {@code length} is the number of bytes
 * {@code content} yields; {@code totalLength} is the size of the whole stored object. Closing
 * releases the underlying storage connection.
 */
public record StoredObject(InputStream content, long length, long totalLength) implements Closeable {

    public StoredObject {
        Objects.requireNonNull(content, "content must not be null");
    }

    @Override
    public void close() throws IOException {
        content.close();
    }
}
