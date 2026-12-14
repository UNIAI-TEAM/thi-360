package vn.unicom.thi360.attempt.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.shared.ids.Ids;

class NotificationModuleSchemaIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;

    private final List<UUID> announcementIds = new ArrayList<>();
    private final List<UUID> pushJobIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID jobId : pushJobIds) {
            jdbc.update("DELETE FROM notification.push_job WHERE id = ?", jobId);
        }
        pushJobIds.clear();
        for (UUID announcementId : announcementIds) {
            jdbc.update("DELETE FROM notification.announcement_recipient WHERE announcement_id = ?", announcementId);
            jdbc.update("DELETE FROM notification.announcement WHERE id = ?", announcementId);
        }
        announcementIds.clear();
    }

    @Test
    void notificationSchemaTablesExistWithoutTokenColumn() {
        List<String> tables = jdbc.queryForList(
                """
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'notification'
                """,
                String.class);
        assertThat(tables)
                .containsExactlyInAnyOrder(
                        "announcement", "announcement_selected_user", "announcement_recipient", "push_job");

        Boolean hasTokenColumn = jdbc.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_schema = 'notification' AND table_name = 'push_job' AND column_name = 'token'
                )
                """,
                Boolean.class);
        assertThat(hasTokenColumn).isFalse();
    }

    @Test
    void announcementConstraintsValidateTitleCodePointsRequiredColumnsLinksAndAudience() {
        Instant now = Instant.parse("2026-12-13T10:00:00Z");
        UUID creator = Ids.newId();
        UUID validId = Ids.newId();
        announcementIds.add(validId);

        String eightyEmoji = "\uD83D\uDE00".repeat(80);
        jdbc.update(
                """
                INSERT INTO notification.announcement
                    (id, title, body, audience_type, timing_mode, scheduled_at, status,
                     estimated_count, idempotency_key, created_by, created_at)
                VALUES (?, ?, 'Nội dung hợp lệ', 'ALL_STUDENTS', 'NOW', ?, 'SCHEDULED', 10, ?, ?, ?)
                """,
                validId,
                eightyEmoji,
                Timestamp.from(now),
                "idem-" + validId,
                creator,
                Timestamp.from(now));

        String eightyOneEmoji = "\uD83D\uDE00".repeat(81);
        assertSqlState("23514", () -> jdbc.update(
                """
                INSERT INTO notification.announcement
                    (id, title, body, audience_type, timing_mode, scheduled_at, status,
                     estimated_count, idempotency_key, created_by, created_at)
                VALUES (?, ?, 'Body', 'ALL_STUDENTS', 'NOW', ?, 'SCHEDULED', 10, ?, ?, ?)
                """,
                Ids.newId(),
                eightyOneEmoji,
                Timestamp.from(now),
                "idem-81-" + Ids.newId(),
                creator,
                Timestamp.from(now)));

        assertSqlState("23502", () -> jdbc.update(
                """
                INSERT INTO notification.announcement
                    (id, title, body, audience_type, timing_mode, scheduled_at, status,
                     estimated_count, idempotency_key, created_by, created_at)
                VALUES (?, NULL, 'Body', 'ALL_STUDENTS', 'NOW', ?, 'SCHEDULED', 10, ?, ?, ?)
                """,
                Ids.newId(),
                Timestamp.from(now),
                "idem-null-" + Ids.newId(),
                creator,
                Timestamp.from(now)));

        assertSqlState("23514", () -> jdbc.update(
                """
                INSERT INTO notification.announcement
                    (id, title, body, link_product_type, link_product_id, link_product_code, link_product_name,
                     audience_type, timing_mode, scheduled_at, status,
                     estimated_count, idempotency_key, created_by, created_at)
                VALUES (?, 'Tin', 'Body', 'EXAM', ?, NULL, NULL,
                        'ALL_STUDENTS', 'NOW', ?, 'SCHEDULED', 1, ?, ?, ?)
                """,
                Ids.newId(),
                Ids.newId(),
                Timestamp.from(now),
                "idem-half-link-" + Ids.newId(),
                creator,
                Timestamp.from(now)));

        assertSqlState("23514", () -> jdbc.update(
                """
                INSERT INTO notification.announcement
                    (id, title, body, audience_type, audience_product_type, audience_product_id,
                     timing_mode, scheduled_at, status, estimated_count, idempotency_key, created_by, created_at)
                VALUES (?, 'Tin', 'Body', 'BUYERS', NULL, NULL, 'NOW', ?, 'SCHEDULED', 1, ?, ?, ?)
                """,
                Ids.newId(),
                Timestamp.from(now),
                "idem-buyers-no-prod-" + Ids.newId(),
                creator,
                Timestamp.from(now)));

        assertSqlState("23514", () -> jdbc.update(
                """
                INSERT INTO notification.announcement
                    (id, title, body, audience_type, audience_product_type, audience_product_id,
                     timing_mode, scheduled_at, status, estimated_count, idempotency_key, created_by, created_at)
                VALUES (?, 'Tin', 'Body', 'BUYERS', 'EXAM', NULL, 'NOW', ?, 'SCHEDULED', 1, ?, ?, ?)
                """,
                Ids.newId(),
                Timestamp.from(now),
                "idem-buyers-half-prod-" + Ids.newId(),
                creator,
                Timestamp.from(now)));

        assertSqlState("23514", () -> jdbc.update(
                """
                INSERT INTO notification.announcement
                    (id, title, body, audience_type, audience_product_type, audience_product_id,
                     timing_mode, scheduled_at, status, estimated_count, idempotency_key, created_by, created_at)
                VALUES (?, 'Tin', 'Body', 'ALL_STUDENTS', 'EXAM', ?, 'NOW', ?, 'SCHEDULED', 1, ?, ?, ?)
                """,
                Ids.newId(),
                Ids.newId(),
                Timestamp.from(now),
                "idem-all-with-prod-" + Ids.newId(),
                creator,
                Timestamp.from(now)));

        assertSqlState("23505", () -> jdbc.update(
                """
                INSERT INTO notification.announcement
                    (id, title, body, audience_type, timing_mode, scheduled_at, status,
                     estimated_count, idempotency_key, created_by, created_at)
                VALUES (?, 'Dup', 'Body', 'ALL_STUDENTS', 'NOW', ?, 'SCHEDULED', 1, ?, ?, ?)
                """,
                Ids.newId(),
                Timestamp.from(now),
                "idem-" + validId,
                creator,
                Timestamp.from(now)));
    }

    @Test
    void selectedUserCascadeAndRecipientForeignKeyWork() {
        Instant now = Instant.parse("2026-12-13T10:05:00Z");
        UUID announcementId = Ids.newId();
        UUID userId = Ids.newId();

        jdbc.update(
                """
                INSERT INTO notification.announcement
                    (id, title, body, audience_type, timing_mode, scheduled_at, status,
                     estimated_count, idempotency_key, created_by, created_at)
                VALUES (?, 'Selected', 'Body', 'SELECTED', 'NOW', ?, 'SCHEDULED', 1, ?, ?, ?)
                """,
                announcementId,
                Timestamp.from(now),
                "idem-sel-" + announcementId,
                Ids.newId(),
                Timestamp.from(now));
        jdbc.update(
                "INSERT INTO notification.announcement_selected_user (announcement_id, user_id, position) VALUES (?, ?, 0)",
                announcementId,
                userId);
        jdbc.update("DELETE FROM notification.announcement WHERE id = ?", announcementId);

        Integer remainingSelected = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.announcement_selected_user WHERE announcement_id = ?",
                Integer.class,
                announcementId);
        assertThat(remainingSelected).isZero();

        assertSqlState("23503", () -> jdbc.update(
                "INSERT INTO notification.announcement_recipient (announcement_id, user_id) VALUES (?, ?)",
                Ids.newId(),
                userId));
    }

    @Test
    void pushJobConstraintsEnforceStatusReasonClaimLeaseAndUniqueness() {
        Instant now = Instant.parse("2026-12-13T10:10:00Z");
        Instant deadline = now.plusSeconds(3600);
        UUID notificationId = Ids.newId();
        UUID userId = Ids.newId();
        UUID registrationId = Ids.newId();

        UUID pendingJobId = Ids.newId();
        pushJobIds.add(pendingJobId);
        jdbc.update(
                """
                INSERT INTO notification.push_job
                    (id, notification_id, user_id, registration_id, registration_version,
                     platform, status, attempts, created_at, deadline_at, next_attempt_at)
                VALUES (?, ?, ?, ?, 1, 'IOS', 'PENDING', 0, ?, ?, ?)
                """,
                pendingJobId,
                notificationId,
                userId,
                registrationId,
                Timestamp.from(now),
                Timestamp.from(deadline),
                Timestamp.from(now));

        assertSqlState("23505", () -> jdbc.update(
                """
                INSERT INTO notification.push_job
                    (id, notification_id, user_id, registration_id, registration_version,
                     platform, status, attempts, created_at, deadline_at, next_attempt_at)
                VALUES (?, ?, ?, ?, 1, 'IOS', 'PENDING', 0, ?, ?, ?)
                """,
                Ids.newId(),
                notificationId,
                userId,
                registrationId,
                Timestamp.from(now),
                Timestamp.from(deadline),
                Timestamp.from(now)));

        assertSqlState("23502", () -> jdbc.update(
                """
                INSERT INTO notification.push_job
                    (id, notification_id, user_id, registration_id, registration_version,
                     platform, status, attempts, created_at, deadline_at, next_attempt_at)
                VALUES (?, ?, ?, ?, 2, NULL, 'PENDING', 0, ?, ?, ?)
                """,
                Ids.newId(),
                notificationId,
                userId,
                registrationId,
                Timestamp.from(now),
                Timestamp.from(deadline),
                Timestamp.from(now)));

        assertSqlState("23514", () -> jdbc.update(
                """
                INSERT INTO notification.push_job
                    (id, notification_id, user_id, registration_id, registration_version,
                     platform, status, attempts, created_at, deadline_at, next_attempt_at, final_reason)
                VALUES (?, ?, ?, ?, 2, 'IOS', 'FAILED', 1, ?, ?, ?, NULL)
                """,
                Ids.newId(),
                notificationId,
                userId,
                registrationId,
                Timestamp.from(now),
                Timestamp.from(deadline),
                Timestamp.from(now)));

        assertSqlState("23514", () -> jdbc.update(
                """
                INSERT INTO notification.push_job
                    (id, notification_id, user_id, registration_id, registration_version,
                     platform, status, attempts, created_at, deadline_at, next_attempt_at, final_reason)
                VALUES (?, ?, ?, ?, 3, 'ANDROID', 'ACCEPTED', 1, ?, ?, ?, 'TOKEN_INVALID')
                """,
                Ids.newId(),
                notificationId,
                userId,
                registrationId,
                Timestamp.from(now),
                Timestamp.from(deadline),
                Timestamp.from(now)));

        assertSqlState("23514", () -> jdbc.update(
                """
                INSERT INTO notification.push_job
                    (id, notification_id, user_id, registration_id, registration_version,
                     platform, status, attempts, created_at, deadline_at, next_attempt_at, claim_token, lease_until)
                VALUES (?, ?, ?, ?, 4, 'ANDROID', 'PENDING', 0, ?, ?, ?, ?, NULL)
                """,
                Ids.newId(),
                notificationId,
                userId,
                registrationId,
                Timestamp.from(now),
                Timestamp.from(deadline),
                Timestamp.from(now),
                Ids.newId()));

        assertSqlState("23514", () -> jdbc.update(
                """
                INSERT INTO notification.push_job
                    (id, notification_id, user_id, registration_id, registration_version,
                     platform, status, attempts, created_at, deadline_at, next_attempt_at, claim_token, lease_until)
                VALUES (?, ?, ?, ?, 5, 'IOS', 'ACCEPTED', 1, ?, ?, ?, ?, ?)
                """,
                Ids.newId(),
                notificationId,
                userId,
                registrationId,
                Timestamp.from(now),
                Timestamp.from(deadline),
                Timestamp.from(now),
                Ids.newId(),
                Timestamp.from(now.plusSeconds(30))));

        assertSqlState("23514", () -> jdbc.update(
                """
                INSERT INTO notification.push_job
                    (id, notification_id, user_id, registration_id, registration_version,
                     platform, status, attempts, created_at, deadline_at, next_attempt_at)
                VALUES (?, ?, ?, ?, 6, 'IOS', 'PENDING', 6, ?, ?, ?)
                """,
                Ids.newId(),
                notificationId,
                userId,
                registrationId,
                Timestamp.from(now),
                Timestamp.from(deadline),
                Timestamp.from(now)));
    }

    private static void assertSqlState(String expectedState, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo(expectedState));
    }

    private static String sqlState(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof SQLException sqlEx && sqlEx.getSQLState() != null) {
                return sqlEx.getSQLState();
            }
            cursor = cursor.getCause();
        }
        return null;
    }
}
