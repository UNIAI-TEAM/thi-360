package vn.unicom.thi360.realtime.spi;

import java.util.Objects;
import org.springframework.lang.Nullable;

public record Signal(Topic topic, @Nullable String key, Audience audience) {

    public Signal {
        Objects.requireNonNull(topic, "topic must not be null");
        Objects.requireNonNull(audience, "audience must not be null");
        if (key != null && key.isBlank()) {
            key = null;
        }
    }
}
