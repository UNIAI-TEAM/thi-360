package vn.unicom.thi360.attempt.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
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

class StudentNotificationAnnouncementSchemaIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        createdUserIds.clear();
    }

    @Test
    void acceptsValidSystemAndAnnouncementRows() {
        UUID userId = Ids.newId();
        createdUserIds.add(userId);
        UUID attemptId = Ids.newId();
        UUID announcementId = Ids.newId();

        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ESSAY_GRADED', ?, ?, NULL, '{"examName":"Đề 1"}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "SCHEMA_SYS:" + attemptId,
                attemptId);

        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, '{"title":"Tin mới","body":"Nội dung"}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "ANNOUNCEMENT:" + announcementId + ":" + userId,
                announcementId);

        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE user_id = ?",
                Integer.class,
                userId);
        assertThat(count).isEqualTo(2);
    }

    @Test
    void checksRejectInvalidKindAttemptAndAnnouncementCombinations() {
        UUID userId = Ids.newId();
        createdUserIds.add(userId);
        UUID attemptId = Ids.newId();
        UUID announcementId = Ids.newId();

        assertCheckViolation(() -> jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, ?, ?, '{"title":"T","body":"B"}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "BAD_ANN_WITH_ATTEMPT:" + Ids.newId(),
                attemptId,
                announcementId));

        assertCheckViolation(() -> jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ESSAY_GRADED', ?, NULL, NULL, '{}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "BAD_SYS_NO_ATTEMPT:" + Ids.newId()));

        assertCheckViolation(() -> jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, NULL, '{"title":"T","body":"B"}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "BAD_ANN_NO_ID:" + Ids.newId()));

        assertCheckViolation(() -> jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'APPEAL_APPROVED', ?, ?, ?, '{}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "BAD_SYS_WITH_ANN:" + Ids.newId(),
                attemptId,
                announcementId));

        assertCheckViolation(() -> jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'UNKNOWN_KIND', ?, ?, NULL, '{}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "BAD_UNKNOWN:" + Ids.newId(),
                attemptId));
    }

    @Test
    void uniqueIndexRejectsDuplicateAnnouncementPerUser() {
        UUID userId = Ids.newId();
        createdUserIds.add(userId);
        UUID announcementId = Ids.newId();

        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, '{"title":"T","body":"B"}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "ANNOUNCEMENT:" + announcementId + ":" + userId + ":1",
                announcementId);

        assertThatThrownBy(() -> jdbc.update(
                        """
                        INSERT INTO attempt.student_notification
                            (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                        VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, '{"title":"T","body":"B"}'::jsonb)
                        """,
                        Ids.newId(),
                        userId,
                        "ANNOUNCEMENT:" + announcementId + ":" + userId + ":2",
                        announcementId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23505"));
    }

    private static void assertCheckViolation(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23514"));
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
