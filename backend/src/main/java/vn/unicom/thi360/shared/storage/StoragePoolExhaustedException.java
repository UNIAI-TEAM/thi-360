package vn.unicom.thi360.shared.storage;

/** The object-storage connection pool had no free connection within the configured acquire timeout. */
public class StoragePoolExhaustedException extends RuntimeException {

    public StoragePoolExhaustedException(Throwable cause) {
        super("object storage connection pool exhausted", cause);
    }
}
