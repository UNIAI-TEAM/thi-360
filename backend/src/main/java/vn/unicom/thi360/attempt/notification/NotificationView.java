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
        if (entity.getKind() == StudentNotificationWriter.Kind.ANNOUNCEMENT) {
            Map<String, Object> payload = entity.getPayload() == null ? Map.of() : entity.getPayload();
            String title = asString(payload.get("title"));
            String body = asString(payload.get("body"));
            ProductLink link = parseLink(payload.get("link"));
            return new AnnouncementNotification(
                    entity.getId(),
                    title,
                    body,
                    link,
                    entity.getCreatedAt(),
                    entity.getReadAt());
        }
        return new SystemNotification(
                entity.getId(),
                entity.getKind(),
                entity.getAttemptId(),
                entity.getPayload(),
                entity.getCreatedAt(),
                entity.getReadAt());
    }

    private static String asString(Object raw) {
        return raw == null ? "" : raw.toString();
    }

    private static ProductLink parseLink(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return null;
        }
        Object typeObj = map.get("type");
        Object codeObj = map.get("code");
        if (typeObj == null || codeObj == null) {
            return null;
        }
        String type = typeObj.toString();
        String code = codeObj.toString();
        if (type.isBlank() || code.isBlank()) {
            return null;
        }
        return new ProductLink(type, code);
    }
}
