package vn.unicom.thi360.attempt.spi;

import java.util.Objects;
import java.util.UUID;

public record SourceMedia(UUID assetId, String kind) {

    public SourceMedia {
        Objects.requireNonNull(assetId, "assetId must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
    }
}
