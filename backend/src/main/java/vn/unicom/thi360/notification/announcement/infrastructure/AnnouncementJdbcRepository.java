package vn.unicom.thi360.notification.announcement.infrastructure;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.commerce.spi.SaleProduct;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.notification.announcement.domain.Audience;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.Timing;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;

@Repository
public class AnnouncementJdbcRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public AnnouncementJdbcRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    public record LockedAnnouncement(
            UUID id,
            String title,
            String body,
            SaleProduct.Type linkProductType,
            UUID linkProductId,
            String linkProductCode,
            String linkProductName,
            AudienceType audienceType,
            SaleProduct.Type audienceProductType,
            UUID audienceProductId,
            TimingMode timingMode,
            Instant scheduledAt,
            AnnouncementStatus status,
            int version,
            Instant startedAt
    ) {
    }

    public record PushDeliveryStats(
            int notificationsCreated,
            int accepted,
            int pending,
            int failed,
            int recipientsWithoutDevice
    ) {
    }

    public Optional<LockedAnnouncement> lockForUpdate(UUID id) {
        String sql = """
                SELECT id, title, body,
                       link_product_type, link_product_id, link_product_code, link_product_name,
                       audience_type, audience_product_type, audience_product_id,
                       timing_mode, scheduled_at, status, version, started_at
                FROM notification.announcement
                WHERE id = :id
                FOR UPDATE
                """;
        List<LockedAnnouncement> rows = jdbc.query(
                sql,
                new MapSqlParameterSource("id", id),
                (rs, rowNum) -> new LockedAnnouncement(
                        rs.getObject("id", UUID.class),
                        rs.getString("title"),
                        rs.getString("body"),
                        parseProductType(rs.getString("link_product_type")),
                        rs.getObject("link_product_id", UUID.class),
                        rs.getString("link_product_code"),
                        rs.getString("link_product_name"),
                        AudienceType.valueOf(rs.getString("audience_type")),
                        parseProductType(rs.getString("audience_product_type")),
                        rs.getObject("audience_product_id", UUID.class),
                        TimingMode.valueOf(rs.getString("timing_mode")),
                        toInstant(rs.getTimestamp("scheduled_at")),
                        AnnouncementStatus.valueOf(rs.getString("status")),
                        rs.getInt("version"),
                        toInstant(rs.getTimestamp("started_at"))));
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public int updateScheduled(
            UUID id,
            int expectedVersion,
            String title,
            String body,
            SaleProduct link,
            Audience audience,
            Timing timing,
            int estimatedCount,
            UUID updatedBy,
            Instant now) {
        AudienceType audienceType;
        SaleProduct.Type audienceProductType = null;
        UUID audienceProductId = null;
        switch (audience) {
            case Audience.AllStudents ignored -> audienceType = AudienceType.ALL_STUDENTS;
            case Audience.Buyers b -> {
                audienceType = AudienceType.BUYERS;
                audienceProductType = b.productType();
                audienceProductId = b.productId();
            }
            case Audience.Selected ignored -> audienceType = AudienceType.SELECTED;
        }
        TimingMode timingMode;
        Instant scheduledAt;
        switch (timing) {
            case Timing.Now ignored -> {
                timingMode = TimingMode.NOW;
                scheduledAt = now;
            }
            case Timing.Scheduled s -> {
                timingMode = TimingMode.SCHEDULED;
                scheduledAt = s.scheduledAt();
            }
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("expectedVersion", expectedVersion)
                .addValue("title", title)
                .addValue("body", body)
                .addValue("linkProductType", link == null ? null : link.type().name(), Types.VARCHAR)
                .addValue("linkProductId", link == null ? null : link.productId(), Types.OTHER)
                .addValue("linkProductCode", link == null ? null : link.code(), Types.VARCHAR)
                .addValue("linkProductName", link == null ? null : link.name(), Types.VARCHAR)
                .addValue("audienceType", audienceType.name())
                .addValue("audienceProductType", audienceProductType == null ? null : audienceProductType.name(), Types.VARCHAR)
                .addValue("audienceProductId", audienceProductId, Types.OTHER)
                .addValue("timingMode", timingMode.name())
                .addValue("scheduledAt", Timestamp.from(scheduledAt))
                .addValue("estimatedCount", estimatedCount)
                .addValue("updatedBy", updatedBy)
                .addValue("updatedAt", Timestamp.from(now));
        return jdbc.update("""
                UPDATE notification.announcement
                SET title = :title,
                    body = :body,
                    link_product_type = :linkProductType,
                    link_product_id = :linkProductId,
                    link_product_code = :linkProductCode,
                    link_product_name = :linkProductName,
                    audience_type = :audienceType,
                    audience_product_type = :audienceProductType,
                    audience_product_id = :audienceProductId,
                    timing_mode = :timingMode,
                    scheduled_at = :scheduledAt,
                    estimated_count = :estimatedCount,
                    version = version + 1,
                    updated_by = :updatedBy,
                    updated_at = :updatedAt
                WHERE id = :id
                  AND status = 'SCHEDULED'
                  AND version = :expectedVersion
                """, params);
    }

    public int cancelScheduled(UUID id, int expectedVersion, UUID cancelledBy, Instant now) {
        Timestamp ts = Timestamp.from(now);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("expectedVersion", expectedVersion)
                .addValue("cancelledBy", cancelledBy)
                .addValue("cancelledAt", ts);
        return jdbc.update("""
                UPDATE notification.announcement
                SET status = 'CANCELLED',
                    version = version + 1,
                    cancelled_by = :cancelledBy,
                    cancelled_at = :cancelledAt,
                    updated_by = :cancelledBy,
                    updated_at = :cancelledAt
                WHERE id = :id
                  AND status = 'SCHEDULED'
                  AND version = :expectedVersion
                """, params);
    }

    public void replaceSelectedUsers(UUID announcementId, List<UUID> userIds) {
        jdbc.update(
                "DELETE FROM notification.announcement_selected_user WHERE announcement_id = :announcementId",
                new MapSqlParameterSource("announcementId", announcementId));
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        MapSqlParameterSource[] batch = new MapSqlParameterSource[userIds.size()];
        for (int i = 0; i < userIds.size(); i++) {
            batch[i] = new MapSqlParameterSource()
                    .addValue("announcementId", announcementId)
                    .addValue("userId", userIds.get(i))
                    .addValue("position", (short) i);
        }
        jdbc.batchUpdate("""
                INSERT INTO notification.announcement_selected_user (announcement_id, user_id, position)
                VALUES (:announcementId, :userId, :position)
                """, batch);
    }

    public List<UUID> findSelectedUserIds(UUID announcementId) {
        return jdbc.query("""
                SELECT user_id
                FROM notification.announcement_selected_user
                WHERE announcement_id = :announcementId
                ORDER BY position ASC
                """,
                new MapSqlParameterSource("announcementId", announcementId),
                (rs, rowNum) -> rs.getObject("user_id", UUID.class));
    }

    public PushDeliveryStats loadPushStats(UUID announcementId) {
        MapSqlParameterSource params = new MapSqlParameterSource("announcementId", announcementId);
        int[] recipientStats = jdbc.queryForObject("""
                SELECT
                    COUNT(*) FILTER (WHERE ar.notification_id IS NOT NULL)::int AS notifications_created,
                    COUNT(*) FILTER (
                        WHERE ar.notification_id IS NOT NULL
                          AND NOT EXISTS (
                              SELECT 1 FROM notification.push_job pj
                              WHERE pj.notification_id = ar.notification_id
                          )
                    )::int AS recipients_without_device
                FROM notification.announcement_recipient ar
                WHERE ar.announcement_id = :announcementId
                """, params, (rs, rowNum) -> new int[] {
                rs.getInt("notifications_created"),
                rs.getInt("recipients_without_device")
        });

        int[] jobStats = jdbc.queryForObject("""
                SELECT
                    COUNT(*) FILTER (WHERE pj.status = 'ACCEPTED')::int AS accepted,
                    COUNT(*) FILTER (WHERE pj.status = 'PENDING')::int AS pending,
                    COUNT(*) FILTER (WHERE pj.status = 'FAILED')::int AS failed
                FROM notification.announcement_recipient ar
                JOIN notification.push_job pj ON pj.notification_id = ar.notification_id
                WHERE ar.announcement_id = :announcementId
                  AND ar.notification_id IS NOT NULL
                """, params, (rs, rowNum) -> new int[] {
                rs.getInt("accepted"),
                rs.getInt("pending"),
                rs.getInt("failed")
        });

        int notificationsCreated = recipientStats == null ? 0 : recipientStats[0];
        int withoutDevice = recipientStats == null ? 0 : recipientStats[1];
        int accepted = jobStats == null ? 0 : jobStats[0];
        int pending = jobStats == null ? 0 : jobStats[1];
        int failed = jobStats == null ? 0 : jobStats[2];
        return new PushDeliveryStats(notificationsCreated, accepted, pending, failed, withoutDevice);
    }

    private static SaleProduct.Type parseProductType(String value) {
        return value == null ? null : SaleProduct.Type.valueOf(value);
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
