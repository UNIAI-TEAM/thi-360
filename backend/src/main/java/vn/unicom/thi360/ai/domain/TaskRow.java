package vn.unicom.thi360.ai.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record TaskRow(
        UUID id,
        TaskFeature feature,
        String resultKey,
        UUID ownerId,
        Map<String, Object> subject,
        String locale,
        String fingerprint,
        TaskState state,
        Failure failure,
        Long configVersion,
        int callsSent,
        long leaseEpoch,
        Instant leaseUntil,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt) {

    public TaskRow {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(feature, "feature must not be null");
        Objects.requireNonNull(resultKey, "resultKey must not be null");
        Objects.requireNonNull(fingerprint, "fingerprint must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        subject = subject == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(subject));
    }

    public boolean isMediaStep() {
        return feature == TaskFeature.IMAGE_DESCRIPTION || feature == TaskFeature.AUDIO_TRANSCRIPT;
    }
}
