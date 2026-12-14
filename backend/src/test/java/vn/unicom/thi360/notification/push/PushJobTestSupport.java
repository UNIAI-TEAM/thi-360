package vn.unicom.thi360.notification.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.shared.ids.Ids;

public final class PushJobTestSupport {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PushJobTestSupport() {}

    public record PushJobRow(
            UUID id,
            UUID notificationId,
            UUID userId,
            UUID announcementId,
            UUID registrationId,
            int registrationVersion,
            String platform,
            String status,
            int attempts,
            Instant createdAt,
            Instant deadlineAt,
            Instant nextAttemptAt,
            UUID claimToken,
            Instant leaseUntil,
            String finalReason) {}

    public record SeedPushJob(
            UUID id,
            UUID notificationId,
            UUID userId,
            UUID announcementId,
            UUID registrationId,
            int registrationVersion,
            String platform,
            int attempts,
            Instant createdAt,
            Instant deadlineAt,
            Instant nextAttemptAt) {}

    public static Instant dbNow(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT now()", OffsetDateTime.class).toInstant();
    }

    public static void insertRetryPushJobsBatch(JdbcTemplate jdbc, List<SeedPushJob> jobs) {
        jdbc.batchUpdate(
                """
                INSERT INTO notification.push_job (
                    id, notification_id, user_id, announcement_id, registration_id, registration_version,
                    platform, status, attempts, created_at, deadline_at, next_attempt_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?)
                """,
                jobs,
                500,
                (ps, job) -> {
                    ps.setObject(1, job.id());
                    ps.setObject(2, job.notificationId());
                    ps.setObject(3, job.userId());
                    ps.setObject(4, job.announcementId());
                    ps.setObject(5, job.registrationId());
                    ps.setInt(6, job.registrationVersion());
                    ps.setString(7, job.platform());
                    ps.setInt(8, job.attempts());
                    ps.setTimestamp(9, Timestamp.from(job.createdAt()));
                    ps.setTimestamp(10, Timestamp.from(job.deadlineAt()));
                    ps.setTimestamp(11, Timestamp.from(job.nextAttemptAt()));
                });
    }

    public static UUID insertSystemNotification(
            JdbcTemplate jdbc, UUID userId, String kind, UUID attemptId, Map<String, Object> payload, Instant createdAt)
            throws Exception {
        UUID id = Ids.newId();
        String sourceKey = kind + ":" + attemptId + ":" + id;
        String json = MAPPER.writeValueAsString(payload == null ? Map.of() : payload);
        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload, created_at)
                VALUES (?, ?, ?, ?, ?, NULL, CAST(? AS jsonb), ?)
                """,
                id,
                userId,
                kind,
                sourceKey,
                attemptId,
                json,
                Timestamp.from(createdAt));
        return id;
    }

    public static UUID insertAnnouncementNotification(
            JdbcTemplate jdbc,
            UUID userId,
            UUID announcementId,
            String title,
            String body,
            Instant createdAt) throws Exception {
        UUID id = Ids.newId();
        String sourceKey = "ANNOUNCEMENT:" + announcementId + ":" + userId;
        String json = MAPPER.writeValueAsString(Map.of("title", title, "body", body));
        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload, created_at)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, CAST(? AS jsonb), ?)
                """,
                id,
                userId,
                sourceKey,
                announcementId,
                json,
                Timestamp.from(createdAt));
        return id;
    }

    public static UUID insertPendingPushJob(
            JdbcTemplate jdbc,
            UUID notificationId,
            UUID userId,
            UUID announcementId,
            UUID registrationId,
            int registrationVersion,
            String platform,
            Instant createdAt,
            Instant deadlineAt,
            Instant nextAttemptAt) {
        UUID id = Ids.newId();
        jdbc.update(
                """
                INSERT INTO notification.push_job (
                    id, notification_id, user_id, announcement_id, registration_id, registration_version,
                    platform, status, attempts, created_at, deadline_at, next_attempt_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', 0, ?, ?, ?)
                """,
                id,
                notificationId,
                userId,
                announcementId,
                registrationId,
                registrationVersion,
                platform,
                Timestamp.from(createdAt),
                Timestamp.from(deadlineAt),
                Timestamp.from(nextAttemptAt));
        return id;
    }

    public static Optional<PushJobRow> findById(JdbcTemplate jdbc, UUID id) {
        List<PushJobRow> rows = jdbc.query(
                """
                SELECT id, notification_id, user_id, announcement_id, registration_id, registration_version,
                       platform, status, attempts, created_at, deadline_at, next_attempt_at,
                       claim_token, lease_until, final_reason
                FROM notification.push_job
                WHERE id = ?
                """,
                (rs, rowNum) -> mapRow(rs),
                id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public static List<PushJobRow> findByNotificationId(JdbcTemplate jdbc, UUID notificationId) {
        return jdbc.query(
                """
                SELECT id, notification_id, user_id, announcement_id, registration_id, registration_version,
                       platform, status, attempts, created_at, deadline_at, next_attempt_at,
                       claim_token, lease_until, final_reason
                FROM notification.push_job
                WHERE notification_id = ?
                ORDER BY id ASC
                """,
                (rs, rowNum) -> mapRow(rs),
                notificationId);
    }

    public static List<PushJobRow> findByUserId(JdbcTemplate jdbc, UUID userId) {
        return jdbc.query(
                """
                SELECT id, notification_id, user_id, announcement_id, registration_id, registration_version,
                       platform, status, attempts, created_at, deadline_at, next_attempt_at,
                       claim_token, lease_until, final_reason
                FROM notification.push_job
                WHERE user_id = ?
                ORDER BY id ASC
                """,
                (rs, rowNum) -> mapRow(rs),
                userId);
    }

    public static void deleteAllPushJobs(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM notification.push_job");
    }

    private static PushJobRow mapRow(ResultSet rs) throws SQLException {
        Timestamp leaseTs = rs.getTimestamp("lease_until");
        return new PushJobRow(
                rs.getObject("id", UUID.class),
                rs.getObject("notification_id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getObject("announcement_id", UUID.class),
                rs.getObject("registration_id", UUID.class),
                rs.getInt("registration_version"),
                rs.getString("platform"),
                rs.getString("status"),
                rs.getInt("attempts"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("deadline_at").toInstant(),
                rs.getTimestamp("next_attempt_at").toInstant(),
                rs.getObject("claim_token", UUID.class),
                leaseTs == null ? null : leaseTs.toInstant(),
                rs.getString("final_reason"));
    }
}
