package vn.unicom.thi360.attempt.notification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.spi.InsertedNotification;
import vn.unicom.thi360.attempt.spi.StudentNotificationListener;
import vn.unicom.thi360.shared.ids.Ids;

@Service
public class JdbcStudentNotificationWriter implements StudentNotificationWriter {

    private static final String INSERT_SQL = """
            INSERT INTO attempt.student_notification
                (id, user_id, kind, source_key, attempt_id, announcement_id, payload, created_at)
            VALUES (?, ?, ?, ?, ?, NULL, CAST(? AS jsonb), ?)
            ON CONFLICT (source_key) DO NOTHING
            RETURNING id
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final List<StudentNotificationListener> listeners;

    public JdbcStudentNotificationWriter(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            Clock clock,
            List<StudentNotificationListener> listeners) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.listeners = listeners == null ? List.of() : List.copyOf(listeners);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> record(
            UUID userId, Kind kind, String sourceKey, UUID attemptId, Map<String, Object> payload) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
        if (kind == Kind.ANNOUNCEMENT) {
            throw new IllegalArgumentException("Use AnnouncementNotificationSink for ANNOUNCEMENT notifications");
        }
        if (sourceKey == null || sourceKey.isBlank()) {
            throw new IllegalArgumentException("sourceKey must not be blank");
        }
        Objects.requireNonNull(attemptId, "attemptId must not be null");

        String json = serializePayload(payload == null ? Map.of() : payload);
        OffsetDateTime now = OffsetDateTime.ofInstant(Instant.now(clock), ZoneOffset.UTC);
        List<UUID> inserted = jdbcTemplate.query(
                INSERT_SQL,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                Ids.newId(),
                userId,
                kind.name(),
                sourceKey,
                attemptId,
                json,
                now);
        if (inserted.isEmpty()) {
            return Optional.empty();
        }
        UUID notificationId = inserted.getFirst();
        if (!listeners.isEmpty()) {
            List<InsertedNotification> batch = List.of(new InsertedNotification(notificationId, userId, null));
            for (StudentNotificationListener listener : listeners) {
                listener.onInserted(batch);
            }
        }
        return Optional.of(notificationId);
    }

    private String serializePayload(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize student notification payload", ex);
        }
    }
}
