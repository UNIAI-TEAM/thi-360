package vn.unicom.thi360.attempt.spi;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record EssayPendingEvent(UUID attemptId, List<UUID> itemIds) {

    public static final String ESSAY_PENDING_TOPIC = "attempt.essay-pending";

    public EssayPendingEvent {
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        itemIds = itemIds == null ? List.of() : List.copyOf(itemIds);
    }
}
