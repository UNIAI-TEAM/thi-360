package vn.unicom.thi360.ai.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class MediaTexts {

    public record Entry(UUID assetId, String contentDigest, MediaKind kind, String text, String model) {
        public Entry {
            Objects.requireNonNull(assetId, "assetId must not be null");
            Objects.requireNonNull(contentDigest, "contentDigest must not be null");
            Objects.requireNonNull(kind, "kind must not be null");
            Objects.requireNonNull(text, "text must not be null");
            Objects.requireNonNull(model, "model must not be null");
        }
    }

    private static final MediaTexts EMPTY = new MediaTexts(Map.of());

    private final Map<MediaAssetRef, Entry> byRef;

    public MediaTexts(Map<MediaAssetRef, Entry> byRef) {
        this.byRef = byRef == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(byRef));
    }

    public static MediaTexts empty() {
        return EMPTY;
    }

    public Optional<Entry> get(UUID assetId, MediaKind kind) {
        return Optional.ofNullable(byRef.get(new MediaAssetRef(assetId, kind)));
    }

    public Optional<String> textOf(UUID assetId, MediaKind kind) {
        return get(assetId, kind).map(Entry::text);
    }

    public Map<MediaAssetRef, Entry> entries() {
        return byRef;
    }

    public boolean isEmpty() {
        return byRef.isEmpty();
    }
}
