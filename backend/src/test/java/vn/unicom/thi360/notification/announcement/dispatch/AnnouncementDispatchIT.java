package vn.unicom.thi360.notification.announcement.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.notification.announcement.AnnouncementTestSupport;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AnnouncementDispatchIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SessionStore sessionStore;

    @Autowired
    private MutableClock mutableClock;

    @Autowired
    private AnnouncementDispatcher announcementDispatcher;

    private final List<UUID> createdAnnouncements = new ArrayList<>();
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mutableClock.setAt(AnnouncementTestSupport.DEFAULT_NOW);
    }

    @AfterEach
    void tearDown() {
        mutableClock.reset();
        for (UUID id : new ArrayList<>(createdAnnouncements)) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE announcement_id = ?", id);
        }
        AnnouncementTestSupport.cleanupAnnouncements(jdbc, createdAnnouncements);
        createdAnnouncements.clear();
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void sendNowDeliversToAllAndMarksSent() throws Exception {
        Instant now = mutableClock.instant();
        TestStudent s1 = createStudent("disp-now-1");
        TestStudent s2 = createStudent("disp-now-2");
        TestStudent s3 = createStudent("disp-now-3");

        String sid1 = PushDeviceTestSupport.createMobileSession(sessionStore, s1.id());
        String sid2 = PushDeviceTestSupport.createMobileSession(sessionStore, s2.id());

        UUID reg1Ios = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), s1.id(), sid1, "IOS", PushDeviceTestSupport.mockToken(),
                "development", "vi", "1.0.1", 1, 1L, true, null, now);
        UUID reg1Android = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), s1.id(), sid1, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID reg2Android = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), s2.id(), sid2, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);

        UUID announcementId = insertAnnouncementSql(
                "Lich thi moi",
                "Cap nhat lich thi chinh thuc",
                "EXAM",
                UUID.randomUUID(),
                "EX-SNAP-01",
                "De thi snapshot",
                "SELECTED",
                null,
                null,
                "NOW",
                now,
                3,
                List.of(s1.id(), s2.id(), s3.id()));

        announcementDispatcher.runOnce();
        String statusAfterFirstRun = jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?",
                String.class,
                announcementId);

        announcementDispatcher.runOnce();

        String finalStatus = jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?",
                String.class,
                announcementId);
        Integer notifCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE announcement_id = ?",
                Integer.class,
                announcementId);

        assertThat(finalStatus).as("announcement status after two runOnce cycles").isEqualTo("SENT");
        assertThat(notifCount).as("bell notification rows created").isEqualTo(3);
        assertThat(statusAfterFirstRun).as("announcement status after first runOnce cycle").isEqualTo("SENDING");

        Integer recipientCount = jdbc.queryForObject(
                "SELECT recipient_count FROM notification.announcement WHERE id = ?",
                Integer.class,
                announcementId);
        assertThat(recipientCount).isEqualTo(3);

        List<String> payloads = jdbc.queryForList(
                "SELECT payload::text FROM attempt.student_notification WHERE announcement_id = ?",
                String.class,
                announcementId);
        assertThat(payloads).hasSize(3);
        for (String raw : payloads) {
            JsonNode node = objectMapper.readTree(raw);
            assertThat(node.path("title").asText()).isEqualTo("Lich thi moi");
            assertThat(node.path("body").asText()).isEqualTo("Cap nhat lich thi chinh thuc");
            assertThat(node.path("link").path("type").asText()).isEqualTo("EXAM");
            assertThat(node.path("link").path("code").asText()).isEqualTo("EX-SNAP-01");
        }

        List<UUID> jobRegistrations = jdbc.queryForList(
                "SELECT registration_id FROM notification.push_job WHERE announcement_id = ?",
                UUID.class,
                announcementId);
        assertThat(jobRegistrations).containsExactlyInAnyOrder(reg1Ios, reg1Android, reg2Android);
    }

    private TestStudent createStudent(String prefix) {
        TestStudent student = PushDeviceTestSupport.createStudentInDb(jdbc, prefix, "vi");
        createdUserIds.add(student.id());
        return student;
    }

    private UUID insertAnnouncementSql(
            String title,
            String body,
            String linkProductType,
            UUID linkProductId,
            String linkProductCode,
            String linkProductName,
            String audienceType,
            String audienceProductType,
            UUID audienceProductId,
            String timingMode,
            Instant scheduledAt,
            int estimatedCount,
            List<UUID> selectedUserIds) {
        UUID id = UUID.randomUUID();
        createdAnnouncements.add(id);
        Timestamp ts = Timestamp.from(scheduledAt);
        jdbc.update("""
                INSERT INTO notification.announcement (
                    id, title, body,
                    link_product_type, link_product_id, link_product_code, link_product_name,
                    audience_type, audience_product_type, audience_product_id,
                    timing_mode, scheduled_at, status, version, estimated_count,
                    idempotency_key, created_by, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'SCHEDULED', 0, ?, ?, ?, ?)
                """,
                id,
                title,
                body,
                linkProductType,
                linkProductId,
                linkProductCode,
                linkProductName,
                audienceType,
                audienceProductType,
                audienceProductId,
                timingMode,
                ts,
                estimatedCount,
                "red-" + id,
                UUID.randomUUID(),
                ts);
        if (selectedUserIds != null) {
            for (int i = 0; i < selectedUserIds.size(); i++) {
                jdbc.update("""
                        INSERT INTO notification.announcement_selected_user (announcement_id, user_id, position)
                        VALUES (?, ?, ?)
                        """, id, selectedUserIds.get(i), (short) i);
            }
        }
        return id;
    }
}
