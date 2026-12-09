package vn.unicom.thi360.ai.domain;

import java.util.Objects;
import java.util.UUID;

public record MediaAssetRef(UUID assetId, MediaKind kind) {
    public MediaAssetRef {
        Objects.requireNonNull(assetId, "assetId must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
    }
}
