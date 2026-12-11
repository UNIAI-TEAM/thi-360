package vn.unicom.thi360.identity.spi;

import java.util.Objects;
import java.util.UUID;

public record GraderCandidate(UUID userId, String fullName, String email) {

    public GraderCandidate {
        Objects.requireNonNull(userId, "userId must not be null");
    }
}
