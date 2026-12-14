package vn.unicom.thi360.attempt.notification;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface StudentNotificationWriter {

    enum Kind {
        ESSAY_GRADED,
        ESSAY_REGRADED,
        APPEAL_APPROVED,
        APPEAL_REJECTED,
        ANNOUNCEMENT
    }

    Optional<UUID> record(UUID userId, Kind kind, String sourceKey, UUID attemptId, Map<String, Object> payload);
}
