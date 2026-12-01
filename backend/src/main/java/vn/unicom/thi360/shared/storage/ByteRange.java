package vn.unicom.thi360.shared.storage;

/** Inclusive byte range {@code [start, end]} of a stored object. */
public record ByteRange(long start, long end) {

    public ByteRange {
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("invalid byte range " + start + "-" + end);
        }
    }

    public long length() {
        return end - start + 1;
    }
}
