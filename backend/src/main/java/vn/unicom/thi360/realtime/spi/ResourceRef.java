package vn.unicom.thi360.realtime.spi;

import java.util.Objects;

public record ResourceRef(String kind, String id) {

    public ResourceRef {
        Objects.requireNonNull(kind, "kind must not be null");
        Objects.requireNonNull(id, "id must not be null");
        kind = kind.trim();
        id = id.trim();
        if (kind.isEmpty()) {
            throw new IllegalArgumentException("kind must not be blank");
        }
        if (id.isEmpty()) {
            throw new IllegalArgumentException("id must not be blank");
        }
    }
}
