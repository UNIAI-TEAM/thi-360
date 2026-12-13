package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import vn.unicom.thi360.notification.push.PushJobTestSupport.PushJobRow;
import vn.unicom.thi360.notification.push.application.PushDispatcher;
import vn.unicom.thi360.shared.push.ChannelState;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(PushTestConfig.class)
class PushDispatchIT extends AbstractIntegrationTest {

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
    void sessionEndedFailsWithoutAttempt() throws Exception {
        TestStudent student = createStudent("push-disp-red");
        Instant now = mutableClock.instant();
        UUID regId = PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                student.id(),
                "missing-redis-sid-" + UUID.randomUUID(),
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
        UUID notificationId = PushJobTestSupport.insertSystemNotification(
                jdbc,
                student.id(),
                "ESSAY_GRADED",
                UUID.randomUUID(),
                Map.of("examName", "Đề tự luận 1"),
                now);
        UUID jobId = PushJobTestSupport.insertPendingPushJob(
                jdbc,
                notificationId,
                student.id(),
                null,
                regId,
                1,
                "ANDROID",
                now,
                now.plus(Duration.ofHours(1)),
                now);

        fakeAndroidPushChannel.setChannelState(ChannelState.READY);

        pushDispatcher.runOnce();

        PushJobRow updated = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
        assertThat(updated.status()).as("job status").isEqualTo("FAILED");
        assertThat(updated.finalReason()).as("job final_reason").isEqualTo("SESSION_ENDED");
        assertThat(updated.attempts()).as("job attempts").isZero();
        assertThat(fakeAndroidPushChannel.receivedCount()).isZero();
    }

    private TestStudent createStudent(String prefix) {
        TestStudent student = PushDeviceTestSupport.createStudentInDb(jdbc, prefix, "vi");
        createdUserIds.add(student.id());
        return student;
    }
}
