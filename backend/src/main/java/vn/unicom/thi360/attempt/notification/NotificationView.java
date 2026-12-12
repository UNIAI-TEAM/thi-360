package vn.unicom.thi360.attempt.notification;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record NotificationView(
        UUID id,
        StudentNotificationWriter.Kind kind,
        UUID attemptId,
        Map<String, Object> payload,
        Instant createdAt,
        Instant readAt) {

    public NotificationView {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        payload = payload == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(payload));
    }

    static NotificationView from(StudentNotification entity) {
        return new NotificationView(
                entity.getId(),
                entity.getKind(),
                entity.getAttemptId(),
                entity.getPayload(),
                entity.getCreatedAt(),
                entity.getReadAt());
    }
}
