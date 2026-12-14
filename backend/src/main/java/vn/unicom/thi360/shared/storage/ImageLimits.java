package vn.unicom.thi360.shared.storage;

/**
 * Shared image limits and render sizes (SPEC-A §7, B1.5).
 */
public final class ImageLimits {
    public static final long MAX_BYTES = 20_971_520L;
    public static final long MAX_PIXELS = 50_000_000L;
    public static final int COVER_MAX_LONG_EDGE = 2560;
    public static final int AVATAR_MAX_SHORT_EDGE = 1024;
    public static final int AVATAR_MAX_LONG_EDGE = 4096;
    public static final int AVATAR_RENDER = 256;
    public static final float JPEG_QUALITY = 0.85f;

    private ImageLimits() { }
}
