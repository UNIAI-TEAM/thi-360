package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.notification.push.application.PushDispatcher;
import vn.unicom.thi360.shared.push.ChannelState;
import vn.unicom.thi360.shared.push.PushOutcome;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(PushTestConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class PushLogNoTokenIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private MutableClock mutableClock;
    @Autowired private PushDispatcher pushDispatcher;
    @Autowired private MeterRegistry meterRegistry;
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
    void logsMetricsAndPushJobTableNeverContainPushToken(CapturedOutput output) throws Exception {
        TestStudent student = PushDeviceTestSupport.createStudentInDb(jdbc, "push-notok", "vi");
        createdUserIds.add(student.id());
        Instant now = mutableClock.instant();

        String secretAndroidToken = PushDeviceTestSupport.mockToken();
        String secretIosToken = PushDeviceTestSupport.mockToken();
        String sidLive = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());

        UUID androidReg = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sidLive, "ANDROID", secretAndroidToken, null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID iosReg = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), "dead-sid-" + UUID.randomUUID(), "IOS", secretIosToken, "development", "vi", "1.0.1", 1, 1L, true, null, now);

        UUID n1 = createJob(student.id(), androidReg, "ANDROID", now);
        UUID n2 = createJob(student.id(), androidReg, "ANDROID", now);
        UUID n3 = createJob(student.id(), iosReg, "IOS", now);

        fakeAndroidPushChannel.setOutcome(new PushOutcome.TokenInvalid());
        pushDispatcher.runOnce();

        // Also trigger CHANNEL_CONFIG and CHANNEL_DISABLED paths
        UUID androidReg2 = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sidLive, "ANDROID", PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, now);
        createJob(student.id(), androidReg2, "ANDROID", now);
        fakeAndroidPushChannel.setChannelState(ChannelState.CONFIG_ERROR);
        pushDispatcher.runOnce();

        String allLogs = output.getAll();
        assertThat(allLogs)
                .doesNotContain(secretAndroidToken)
                .doesNotContain(secretIosToken);

        for (Meter meter : meterRegistry.getMeters()) {
            assertThat(meter.getId().getName()).doesNotContain(secretAndroidToken).doesNotContain(secretIosToken);
            for (Tag tag : meter.getId().getTags()) {
                assertThat(tag.getValue()).doesNotContain(secretAndroidToken).doesNotContain(secretIosToken);
            }
        }

        List<String> columnNames = jdbc.queryForList(
                """
                SELECT column_name
                FROM information_schema.columns
                WHERE table_schema = 'notification' AND table_name = 'push_job'
                """,
                String.class);
        assertThat(columnNames).noneMatch(c -> c.contains("token") && !c.equals("claim_token"));

        String dumpedRows = jdbc.queryForList(
                        "SELECT row_to_json(j)::text FROM notification.push_job j WHERE notification_id IN (?, ?, ?)",
                        String.class,
                        n1,
                        n2,
                        n3)
                .toString();
        assertThat(dumpedRows)
                .doesNotContain(secretAndroidToken)
                .doesNotContain(secretIosToken);
    }

    private UUID createJob(UUID userId, UUID regId, String platform, Instant now) throws Exception {
        UUID notifId = PushJobTestSupport.insertSystemNotification(
                jdbc, userId, "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề bảo mật"), now);
        PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, userId, null, regId, 1, platform, now, now.plus(Duration.ofHours(1)), now);
        return notifId;
    }
}
