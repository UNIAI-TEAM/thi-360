package vn.unicom.thi360.attempt.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.spi.NotificationPushContentPort;
import vn.unicom.thi360.attempt.spi.PushContent;
import vn.unicom.thi360.attempt.spi.StudentNotificationListener;
import vn.unicom.thi360.shared.ids.Ids;

class NotificationPushContentPortIT extends AbstractIntegrationTest {

    @Autowired private NotificationPushContentPort pushContentPort;
    @Autowired private ObjectProvider<StudentNotificationListener> listeners;
    @Autowired private JdbcTemplate jdbc;

    private final List<UUID> userIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID userId : userIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        userIds.clear();
    }

    @Test
    void returnsOnlySafeFieldsWithoutSensitiveScoresOrRejectReason() {
        assertThat(listeners.orderedStream().toList()).isEmpty();

        UUID student = Ids.newId();
        userIds.add(student);
        UUID gradedId = Ids.newId();
        UUID rejectedId = Ids.newId();
        UUID announcementNotifId = Ids.newId();
        UUID missingId = Ids.newId();

        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ESSAY_GRADED', ?, ?, NULL,
                        '{"examName":"Đề Văn 2026","score":"9.25","scaleMax":"10"}'::jsonb)
                """,
                gradedId,
                student,
                "PUSH_PORT_GRADED:" + gradedId,
                Ids.newId());
        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'APPEAL_REJECTED', ?, ?, NULL,
                        '{"examName":"Đề Sử 2026","rejectReason":"Bài làm chưa đủ ý"}'::jsonb)
                """,
                rejectedId,
                student,
                "PUSH_PORT_REJECTED:" + rejectedId,
                Ids.newId());
        UUID announcementId = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?,
                        '{"title":"Thông báo lịch thi","body":"Thi vào Chủ nhật","link":{"type":"EXAM","code":"DE-01"}}'::jsonb)
                """,
                announcementNotifId,
                student,
                "ANNOUNCEMENT:" + announcementId + ":" + student,
                announcementId);

        Map<UUID, PushContent> result = pushContentPort.find(
                List.of(gradedId, rejectedId, announcementNotifId, missingId));

        assertThat(result).hasSize(3).doesNotContainKey(missingId);
        assertThat(result.get(gradedId))
                .isEqualTo(new PushContent.SystemPush(student, "ESSAY_GRADED", "Đề Văn 2026"));
        assertThat(result.get(rejectedId))
                .isEqualTo(new PushContent.SystemPush(student, "APPEAL_REJECTED", "Đề Sử 2026"));
        assertThat(result.get(announcementNotifId))
                .isEqualTo(new PushContent.AnnouncementPush(student, "Thông báo lịch thi", "Thi vào Chủ nhật"));
        assertThat(result.get(gradedId).toString()).doesNotContain("9.25");
        assertThat(result.get(rejectedId).toString()).doesNotContain("Bài làm chưa đủ ý");
        assertThat(pushContentPort.find(List.of())).isEmpty();
    }
}
