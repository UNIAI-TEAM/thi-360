package vn.unicom.thi360.identity.spi;

import java.util.Objects;
import java.util.UUID;

public record RegistrationRef(
        UUID registrationId,
        int registrationVersion
) {
    public RegistrationRef {
        Objects.requireNonNull(registrationId, "registrationId must not be null");
        if (registrationVersion < 1) {
            throw new IllegalArgumentException("registrationVersion must be >= 1");
        }
    }
}
