package vn.unicom.thi360.attempt.notification;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.attempt.spi.ProductLink;

public sealed interface NotificationView
        permits NotificationView.SystemNotification, NotificationView.AnnouncementNotification {

    UUID id();

    StudentNotificationWriter.Kind kind();

    Instant createdAt();

    Instant readAt();

    record SystemNotification(
            UUID id,
            StudentNotificationWriter.Kind kind,
            UUID attemptId,
            Map<String, Object> payload,
            Instant createdAt,
            Instant readAt)
            implements NotificationView {

        public SystemNotification {
            Objects.requireNonNull(id, "id must not be null");
            Objects.requireNonNull(kind, "kind must not be null");
            if (kind == StudentNotificationWriter.Kind.ANNOUNCEMENT) {
                throw new IllegalArgumentException("SystemNotification cannot have kind ANNOUNCEMENT");
            }
            Objects.requireNonNull(attemptId, "attemptId must not be null");
            Objects.requireNonNull(createdAt, "createdAt must not be null");
            payload = payload == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(payload));
        }
    }

    record AnnouncementNotification(
            UUID id,
            String title,
            String body,
            ProductLink link,
            Instant createdAt,
            Instant readAt)
            implements NotificationView {

        public AnnouncementNotification {
            Objects.requireNonNull(id, "id must not be null");
            Objects.requireNonNull(title, "title must not be null");
            Objects.requireNonNull(body, "body must not be null");
            Objects.requireNonNull(createdAt, "createdAt must not be null");
        }

        @Override
        public StudentNotificationWriter.Kind kind() {
            return StudentNotificationWriter.Kind.ANNOUNCEMENT;
        }
    }

    static NotificationView from(StudentNotification entity) {
        return new SystemNotification(
                entity.getId(),
                entity.getKind(),
                entity.getAttemptId(),
                entity.getPayload(),
                entity.getCreatedAt(),
                entity.getReadAt());
    }
}
