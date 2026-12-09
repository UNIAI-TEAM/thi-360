package vn.unicom.thi360.ai.domain;

import java.util.Objects;

public sealed interface KeyInput permits KeyInput.Keep, KeyInput.Replace {

    static KeyInput of(String raw) {
        if (raw == null || raw.isBlank()) {
            return new Keep();
        }
        return new Replace(raw.trim());
    }

    record Keep() implements KeyInput {
    }

    record Replace(String rawKey) implements KeyInput {
        public Replace {
            Objects.requireNonNull(rawKey, "rawKey must not be null");
            if (rawKey.isBlank()) {
                throw new IllegalArgumentException("rawKey must not be blank");
            }
        }

        @Override
        public String toString() {
            return "Replace[****]";
        }
    }
}
