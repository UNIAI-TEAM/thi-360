package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.notification.push.application.PushDispatcher;
import vn.unicom.thi360.shared.push.PushMessage;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(PushTestConfig.class)
class PushContentIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private MutableClock mutableClock;
    @Autowired private PushDispatcher pushDispatcher;
    @Autowired private FakePushChannel fakeIosPushChannel;
    @Autowired private FakePushChannel fakeAndroidPushChannel;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mutableClock.setAt(PushTestConfig.DEFAULT_START);
        fakeIosPushChannel.reset();
        fakeAndroidPushChannel.reset();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
    }

    @AfterEach
    void tearDown() {
        PushJobTestSupport.deleteAllPushJobs(jdbc);
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void rendersBatchAcrossLocalesAndKindsWithoutLeakingSensitiveFieldsAndKeepsAnnouncementVerbatim()
            throws Exception {
        Instant now = mutableClock.instant();

        TestStudent viStudent = createStudent("push-cnt-vi", "vi");
        TestStudent enStudent = createStudent("push-cnt-en", "en");
        TestStudent defaultStudent = createStudent("push-cnt-def", "fr");

        UUID viReg = registerActiveAndroid(viStudent.id(), now);
        UUID enReg = registerActiveAndroid(enStudent.id(), now);
        UUID defReg = registerActiveAndroid(defaultStudent.id(), now);

        UUID sensitiveAttemptId = UUID.randomUUID();
        String sensitiveRejectReason = "SENSITIVE_REJECT_REASON_XYZ";
        String examName = "Đề đánh giá năng lực 2026";

        Map<String, Object> sensitivePayload = Map.of(
                "examName", examName,
                "score", "9.75",
                "scaleMax", "10.00",
                "delta", "+1.25",
                "rejectReason", sensitiveRejectReason);

        UUID nGradedVi = enqueueSystem(viStudent.id(), viReg, "ESSAY_GRADED", sensitiveAttemptId, sensitivePayload, now);
        UUID nRegradedEn = enqueueSystem(enStudent.id(), enReg, "ESSAY_REGRADED", sensitiveAttemptId, sensitivePayload, now);
        UUID nApprovedVi = enqueueSystem(viStudent.id(), viReg, "APPEAL_APPROVED", sensitiveAttemptId, sensitivePayload, now);
        UUID nRejectedEn = enqueueSystem(enStudent.id(), enReg, "APPEAL_REJECTED", sensitiveAttemptId, sensitivePayload, now);
        UUID nGradedDefault = enqueueSystem(defaultStudent.id(), defReg, "ESSAY_GRADED", sensitiveAttemptId, sensitivePayload, now);

        String annTitle = "Thông báo lịch thi mới";
        String annBody = "Thí sinh xem chi tiết.\nKhông bỏ lỡ.";
        UUID annId = UUID.randomUUID();
        UUID nAnnEn = PushJobTestSupport.insertAnnouncementNotification(
                jdbc, enStudent.id(), annId, annTitle, annBody, now);
        PushJobTestSupport.insertPendingPushJob(
                jdbc, nAnnEn, enStudent.id(), annId, enReg, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);

        pushDispatcher.runOnce();

        assertThat(fakeAndroidPushChannel.received()).hasSize(6);
        Map<UUID, PushMessage> byNotif = fakeAndroidPushChannel.received().stream()
                .collect(Collectors.toMap(PushMessage::notificationId, Function.identity()));

        assertThat(byNotif.get(nGradedVi).kind()).isEqualTo("ESSAY_GRADED");
        assertThat(byNotif.get(nGradedVi).title()).isEqualTo("Đã có điểm bài tự luận");
        assertThat(byNotif.get(nGradedVi).body()).isEqualTo(examName);

        assertThat(byNotif.get(nRegradedEn).kind()).isEqualTo("ESSAY_REGRADED");
        assertThat(byNotif.get(nRegradedEn).title()).isEqualTo("Essay score updated");
        assertThat(byNotif.get(nRegradedEn).body()).isEqualTo(examName);

        assertThat(byNotif.get(nApprovedVi).kind()).isEqualTo("APPEAL_APPROVED");
        assertThat(byNotif.get(nApprovedVi).title()).isEqualTo("Phúc khảo đã có kết quả");
        assertThat(byNotif.get(nApprovedVi).body()).isEqualTo(examName);

        assertThat(byNotif.get(nRejectedEn).kind()).isEqualTo("APPEAL_REJECTED");
        assertThat(byNotif.get(nRejectedEn).title()).isEqualTo("Appeal result ready");
        assertThat(byNotif.get(nRejectedEn).body()).isEqualTo(examName);

        assertThat(byNotif.get(nGradedDefault).title()).isEqualTo("Đã có điểm bài tự luận");
        assertThat(byNotif.get(nGradedDefault).body()).isEqualTo(examName);

        assertThat(byNotif.get(nAnnEn).kind()).isEqualTo("ANNOUNCEMENT");
        assertThat(byNotif.get(nAnnEn).title()).isEqualTo(annTitle);
        assertThat(byNotif.get(nAnnEn).body()).isEqualTo(annBody);

        for (PushMessage msg : fakeAndroidPushChannel.received()) {
            String combined = msg.title() + " " + msg.body() + " " + msg.kind();
            assertThat(combined)
                    .doesNotContain("9.75")
                    .doesNotContain("+1.25")
                    .doesNotContain(sensitiveRejectReason)
                    .doesNotContain(sensitiveAttemptId.toString())
                    .doesNotContain(viStudent.email())
                    .doesNotContain(enStudent.email())
                    .doesNotContain(defaultStudent.email());
        }
    }

    private TestStudent createStudent(String prefix, String locale) {
        TestStudent student = PushDeviceTestSupport.createStudentInDb(jdbc, prefix, locale);
        createdUserIds.add(student.id());
        return student;
    }

    private UUID registerActiveAndroid(UUID userId, Instant now) {
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, userId);
        return PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                userId,
                sid,
                "ANDROID",
                PushDeviceTestSupport.mockToken(),
                null,
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                now);
    }

    private UUID enqueueSystem(
            UUID userId, UUID regId, String kind, UUID attemptId, Map<String, Object> payload, Instant now)
            throws Exception {
        UUID notifId = PushJobTestSupport.insertSystemNotification(jdbc, userId, kind, attemptId, payload, now);
        PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, userId, null, regId, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);
        return notifId;
    }
}
