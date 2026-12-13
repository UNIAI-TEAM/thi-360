package vn.unicom.thi360.attempt.spi;

import java.util.Objects;
import java.util.UUID;

public record InsertedNotification(UUID notificationId, UUID userId, UUID announcementId) {

    public InsertedNotification {
        Objects.requireNonNull(notificationId, "notificationId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
    }
}
