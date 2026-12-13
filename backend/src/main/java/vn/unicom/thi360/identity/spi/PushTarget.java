package vn.unicom.thi360.identity.spi;

import java.util.Objects;
import java.util.UUID;

public record PushTarget(
        UUID registrationId,
        int registrationVersion,
        UUID userId,
        Delivery.Platform platform
) {
    public PushTarget {
        Objects.requireNonNull(registrationId, "registrationId must not be null");
        if (registrationVersion < 1) {
            throw new IllegalArgumentException("registrationVersion must be >= 1");
        }
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(platform, "platform must not be null");
    }
}
