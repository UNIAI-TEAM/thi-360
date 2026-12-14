package vn.unicom.thi360.attempt.notification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Array;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.application.AttemptSignals;
import vn.unicom.thi360.attempt.spi.AnnouncementContent;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;
import vn.unicom.thi360.attempt.spi.InsertedNotification;
import vn.unicom.thi360.attempt.spi.StudentNotificationListener;
import vn.unicom.thi360.shared.ids.Ids;

@Service
public class JdbcAnnouncementNotificationSink implements AnnouncementNotificationSink {

    private static final String BATCH_INSERT_SQL = """
            INSERT INTO attempt.student_notification
                (id, user_id, kind, source_key, attempt_id, announcement_id, payload, created_at)
            SELECT u.id,
                   u.user_id,
                   'ANNOUNCEMENT',
                   'ANNOUNCEMENT:' || ?::text || ':' || u.user_id::text,
                   NULL,
                   ?,
                   CAST(? AS jsonb),
                   ?
            FROM unnest(?::uuid[], ?::uuid[]) AS u(id, user_id)
            ON CONFLICT DO NOTHING
            RETURNING id, user_id
            """;

    private static final String SELECT_EXISTING_SQL = """
            SELECT user_id, id
            FROM attempt.student_notification
            WHERE announcement_id = ? AND user_id = ANY(?::uuid[])
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final List<StudentNotificationListener> listeners;
    private final AttemptSignals attemptSignals;

    @Autowired
    public JdbcAnnouncementNotificationSink(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            Clock clock,
            List<StudentNotificationListener> listeners,
            ObjectProvider<AttemptSignals> attemptSignalsProvider) {
        this(
                jdbcTemplate,
                objectMapper,
                clock,
                listeners,
                attemptSignalsProvider == null
                        ? AttemptSignals.noop()
                        : attemptSignalsProvider.getIfAvailable(AttemptSignals::noop));
    }

    public JdbcAnnouncementNotificationSink(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            Clock clock,
            List<StudentNotificationListener> listeners) {
        this(jdbcTemplate, objectMapper, clock, listeners, AttemptSignals.noop());
    }

    public JdbcAnnouncementNotificationSink(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            Clock clock,
            List<StudentNotificationListener> listeners,
            AttemptSignals attemptSignals) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.listeners = listeners == null ? List.of() : List.copyOf(listeners);
        this.attemptSignals = attemptSignals == null ? AttemptSignals.noop() : attemptSignals;
    }

    @Override
    @Transactional
    public Map<UUID, UUID> insert(UUID announcementId, AnnouncementContent content, List<UUID> userIds) {
        Objects.requireNonNull(announcementId, "announcementId must not be null");
        Objects.requireNonNull(content, "content must not be null");
        Objects.requireNonNull(userIds, "userIds must not be null");
        if (userIds.isEmpty()) {
            return Map.of();
        }

        Set<UUID> uniqueUsers = new LinkedHashSet<>(userIds.size());
        for (UUID userId : userIds) {
            uniqueUsers.add(Objects.requireNonNull(userId, "userIds must not contain null"));
        }

        UUID[] userIdArray = uniqueUsers.toArray(UUID[]::new);
        UUID[] notificationIdArray = new UUID[userIdArray.length];
        for (int i = 0; i < userIdArray.length; i++) {
            notificationIdArray[i] = Ids.newId();
        }

        String payloadJson = serializePayload(content);
        OffsetDateTime now = OffsetDateTime.ofInstant(Instant.now(clock), ZoneOffset.UTC);

        List<InsertedNotification> inserted = jdbcTemplate.query(
                con -> {
                    var ps = con.prepareStatement(BATCH_INSERT_SQL);
                    Array idsSqlArray = con.createArrayOf("uuid", notificationIdArray);
                    Array usersSqlArray = con.createArrayOf("uuid", userIdArray);
                    ps.setObject(1, announcementId);
                    ps.setObject(2, announcementId);
                    ps.setString(3, payloadJson);
                    ps.setObject(4, now);
                    ps.setArray(5, idsSqlArray);
                    ps.setArray(6, usersSqlArray);
                    return ps;
                },
                (rs, rowNum) -> new InsertedNotification(
                        rs.getObject("id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        announcementId));

        if (!inserted.isEmpty() && !listeners.isEmpty()) {
            List<InsertedNotification> batch = List.copyOf(inserted);
            for (StudentNotificationListener listener : listeners) {
                listener.onInserted(batch);
            }
        }
        for (InsertedNotification row : inserted) {
            attemptSignals.learnerBell(row.userId());
        }

        Map<UUID, UUID> result = new LinkedHashMap<>(userIdArray.length);
        for (InsertedNotification row : inserted) {
            result.put(row.userId(), row.notificationId());
        }

        if (result.size() < uniqueUsers.size()) {
            List<UUID> missingUsers = new ArrayList<>();
            for (UUID userId : uniqueUsers) {
                if (!result.containsKey(userId)) {
                    missingUsers.add(userId);
                }
            }
            UUID[] missingArray = missingUsers.toArray(UUID[]::new);
            jdbcTemplate.query(
                    con -> {
                        var ps = con.prepareStatement(SELECT_EXISTING_SQL);
                        ps.setObject(1, announcementId);
                        ps.setArray(2, con.createArrayOf("uuid", missingArray));
                        return ps;
                    },
                    rs -> {
                        result.put(rs.getObject("user_id", UUID.class), rs.getObject("id", UUID.class));
                    });
        }

        return Collections.unmodifiableMap(result);
    }

    private String serializePayload(AnnouncementContent content) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", content.title());
        payload.put("body", content.body());
        if (content.link() != null) {
            Map<String, Object> link = new LinkedHashMap<>();
            link.put("type", content.link().type());
            link.put("code", content.link().code());
            payload.put("link", link);
        }
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize announcement notification payload", ex);
        }
    }
}
