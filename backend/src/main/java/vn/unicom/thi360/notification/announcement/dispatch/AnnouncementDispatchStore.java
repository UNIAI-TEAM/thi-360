package vn.unicom.thi360.notification.announcement.dispatch;

import jakarta.persistence.EntityManager;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.notification.announcement.domain.Announcement;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;

@Repository
public class AnnouncementDispatchStore {

    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;

    public AnnouncementDispatchStore(JdbcTemplate jdbc, EntityManager entityManager) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.entityManager = Objects.requireNonNull(entityManager);
    }

    public List<UUID> findDueScheduledIds(Instant now) {
        return jdbc.query(
                """
                SELECT id
                FROM notification.announcement
                WHERE status = 'SCHEDULED'
                  AND scheduled_at <= ?
                ORDER BY scheduled_at ASC, id ASC
                """,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                Timestamp.from(now));
    }

    public List<UUID> findSendingIds() {
        return jdbc.query(
                """
                SELECT id
                FROM notification.announcement
                WHERE status = 'SENDING'
                ORDER BY started_at ASC NULLS LAST, scheduled_at ASC, id ASC
                """,
                (rs, rowNum) -> rs.getObject("id", UUID.class));
    }

    public Optional<Integer> readScheduledVersion(UUID id, Instant now) {
        List<Integer> rows = jdbc.query(
                """
                SELECT version
                FROM notification.announcement
                WHERE id = ?
                  AND status = 'SCHEDULED'
                  AND scheduled_at <= ?
                """,
                (rs, rowNum) -> rs.getInt("version"),
                id,
                Timestamp.from(now));
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    @SuppressWarnings("unchecked")
    public Optional<Announcement> lockScheduledForStart(UUID id, Instant now) {
        List<Announcement> rows = entityManager
                .createNativeQuery(
                        """
                        SELECT *
                        FROM notification.announcement
                        WHERE id = :id
                          AND status = 'SCHEDULED'
                          AND scheduled_at <= :now
                        FOR UPDATE SKIP LOCKED
                        """,
                        Announcement.class)
                .setParameter("id", id)
                .setParameter("now", Timestamp.from(now))
                .getResultList();
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    @SuppressWarnings("unchecked")
    public Optional<Announcement> lockSendingForBatch(UUID id) {
        List<Announcement> rows = entityManager
                .createNativeQuery(
                        """
                        SELECT *
                        FROM notification.announcement
                        WHERE id = :id
                          AND status = 'SENDING'
                        FOR UPDATE SKIP LOCKED
                        """,
                        Announcement.class)
                .setParameter("id", id)
                .getResultList();
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void flushEntityChanges() {
        entityManager.flush();
    }

    public List<UUID> findSelectedUserIds(UUID announcementId) {
        return jdbc.query(
                """
                SELECT user_id
                FROM notification.announcement_selected_user
                WHERE announcement_id = ?
                ORDER BY position ASC
                """,
                (rs, rowNum) -> rs.getObject("user_id", UUID.class),
                announcementId);
    }

    public int insertRecipientsBatch(UUID announcementId, List<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return 0;
        }
        UUID[] userArray = userIds.toArray(UUID[]::new);
        return jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO notification.announcement_recipient (announcement_id, user_id, notification_id)
                    SELECT ?, u.user_id, NULL
                    FROM unnest(?::uuid[]) AS u(user_id)
                    ON CONFLICT (announcement_id, user_id) DO NOTHING
                    """);
            Array sqlArray = con.createArrayOf("uuid", userArray);
            ps.setObject(1, announcementId);
            ps.setArray(2, sqlArray);
            return ps;
        });
    }

    public List<UUID> findPendingRecipientUserIds(UUID announcementId, int limit) {
        return jdbc.query(
                """
                SELECT user_id
                FROM notification.announcement_recipient
                WHERE announcement_id = ?
                  AND notification_id IS NULL
                ORDER BY user_id ASC
                LIMIT ?
                """,
                (rs, rowNum) -> rs.getObject("user_id", UUID.class),
                announcementId,
                limit);
    }

    public void markRecipientsNotified(UUID announcementId, Map<UUID, UUID> userIdToNotificationId) {
        if (userIdToNotificationId == null || userIdToNotificationId.isEmpty()) {
            return;
        }
        int size = userIdToNotificationId.size();
        UUID[] userIds = new UUID[size];
        UUID[] notificationIds = new UUID[size];
        int i = 0;
        for (Map.Entry<UUID, UUID> entry : userIdToNotificationId.entrySet()) {
            userIds[i] = Objects.requireNonNull(entry.getKey(), "userId must not be null");
            notificationIds[i] = Objects.requireNonNull(entry.getValue(), "notificationId must not be null");
            i++;
        }
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    UPDATE notification.announcement_recipient ar
                    SET notification_id = u.notification_id
                    FROM unnest(?::uuid[], ?::uuid[]) AS u(user_id, notification_id)
                    WHERE ar.announcement_id = ?
                      AND ar.user_id = u.user_id
                      AND ar.notification_id IS NULL
                    """);
            ps.setArray(1, con.createArrayOf("uuid", userIds));
            ps.setArray(2, con.createArrayOf("uuid", notificationIds));
            ps.setObject(3, announcementId);
            return ps;
        });
    }

    public boolean hasPendingRecipients(UUID announcementId) {
        Boolean exists = jdbc.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                    FROM notification.announcement_recipient
                    WHERE announcement_id = ?
                      AND notification_id IS NULL
                )
                """,
                Boolean.class,
                announcementId);
        return Boolean.TRUE.equals(exists);
    }

    @SuppressWarnings("unchecked")
    public int markFailedIfStatusAndVersion(
            UUID id,
            AnnouncementStatus expectedStatus,
            int expectedVersion,
            String failureCode,
            Instant finishedAt) {
        List<Announcement> rows = entityManager
                .createNativeQuery(
                        """
                        SELECT *
                        FROM notification.announcement
                        WHERE id = :id
                          AND status = :status
                          AND version = :version
                        FOR UPDATE
                        """,
                        Announcement.class)
                .setParameter("id", id)
                .setParameter("status", expectedStatus.name())
                .setParameter("version", expectedVersion)
                .getResultList();
        if (rows.isEmpty()) {
            return 0;
        }
        Announcement announcement = rows.getFirst();
        announcement.markFailed(failureCode, finishedAt);
        entityManager.flush();
        return 1;
    }
}
