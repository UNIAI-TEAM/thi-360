package vn.unicom.thi360.attempt.notification;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.spi.NotificationPushContentPort;
import vn.unicom.thi360.attempt.spi.PushContent;

@Service
public class JdbcNotificationPushContentPort implements NotificationPushContentPort {

    private static final String SELECT_SQL = """
            SELECT id,
                   user_id,
                   kind,
                   payload ->> 'examName' AS exam_name,
                   payload ->> 'title' AS title,
                   payload ->> 'body' AS body
            FROM attempt.student_notification
            WHERE id = ANY(?::uuid[])
            """;

    private final JdbcTemplate jdbcTemplate;

    public JdbcNotificationPushContentPort(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, PushContent> find(Collection<UUID> notificationIds) {
        if (notificationIds == null || notificationIds.isEmpty()) {
            return Map.of();
        }
        Set<UUID> uniqueIds = new LinkedHashSet<>(notificationIds.size());
        for (UUID id : notificationIds) {
            if (id != null) {
                uniqueIds.add(id);
            }
        }
        if (uniqueIds.isEmpty()) {
            return Map.of();
        }

        UUID[] idArray = uniqueIds.toArray(UUID[]::new);
        Map<UUID, PushContent> result = new LinkedHashMap<>(idArray.length);
        jdbcTemplate.query(
                con -> {
                    var ps = con.prepareStatement(SELECT_SQL);
                    ps.setArray(1, con.createArrayOf("uuid", idArray));
                    return ps;
                },
                rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    UUID userId = rs.getObject("user_id", UUID.class);
                    String kind = rs.getString("kind");
                    if (StudentNotificationWriter.Kind.ANNOUNCEMENT.name().equals(kind)) {
                        result.put(
                                id,
                                new PushContent.AnnouncementPush(
                                        userId, rs.getString("title"), rs.getString("body")));
                    } else {
                        result.put(
                                id,
                                new PushContent.SystemPush(userId, kind, rs.getString("exam_name")));
                    }
                });
        return Collections.unmodifiableMap(result);
    }
}
