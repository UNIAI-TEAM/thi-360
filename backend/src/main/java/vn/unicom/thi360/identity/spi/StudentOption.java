package vn.unicom.thi360.identity.spi;

import java.util.Objects;
import java.util.UUID;

public record StudentOption(
        UUID userId,
        String fullName,
        String email
) {
    public StudentOption {
        Objects.requireNonNull(userId, "userId must not be null");
    }
}
