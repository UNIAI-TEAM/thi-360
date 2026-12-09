package vn.unicom.thi360.ai.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record StoredAiOutput(
        UUID id,
        UUID taskId,
        TaskFeature feature,
        String resultKey,
        String scopeKey,
        String fingerprint,
        UUID ownerId,
        String locale,
        Map<String, Object> subject,
        Map<String, Object> content,
        int schemaVersion,
        int promptVersion,
        List<UUID> citedItems,
        Instant publishedAt,
        Instant createdAt) {

    public StoredAiOutput {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        Objects.requireNonNull(feature, "feature must not be null");
        Objects.requireNonNull(resultKey, "resultKey must not be null");
        Objects.requireNonNull(fingerprint, "fingerprint must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        subject = subject == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(subject));
        content = content == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(content));
        citedItems = citedItems == null ? List.of() : List.copyOf(citedItems);
    }

    public boolean isPublished() {
        return publishedAt != null;
    }
}
