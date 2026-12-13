package vn.unicom.thi360.attempt.spi;

import java.util.Objects;
import java.util.UUID;

public sealed interface PushContent permits PushContent.SystemPush, PushContent.AnnouncementPush {

    UUID userId();

    record SystemPush(UUID userId, String kind, String examName) implements PushContent {
        public SystemPush {
            Objects.requireNonNull(userId, "userId must not be null");
            if (kind == null || kind.isBlank()) {
                throw new IllegalArgumentException("kind must not be blank");
            }
            examName = examName == null ? "" : examName;
        }
    }

    record AnnouncementPush(UUID userId, String title, String body) implements PushContent {
        public AnnouncementPush {
            Objects.requireNonNull(userId, "userId must not be null");
            title = title == null ? "" : title;
            body = body == null ? "" : body;
        }
    }
}
