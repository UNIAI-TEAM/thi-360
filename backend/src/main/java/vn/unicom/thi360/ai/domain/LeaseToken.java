package vn.unicom.thi360.ai.domain;

import java.util.Objects;
import java.util.UUID;

public record LeaseToken(UUID taskId, long epoch) {
    public LeaseToken {
        Objects.requireNonNull(taskId, "taskId must not be null");
        if (epoch < 1) {
            throw new IllegalArgumentException("lease epoch must be >= 1");
        }
    }
}
