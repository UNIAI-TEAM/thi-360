package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.notification.push.PushJobTestSupport.PushJobRow;
import vn.unicom.thi360.shared.push.PushOutcome;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import({PushTestConfig.class, PushWorkerIT.HeartbeatConfig.class})
@TestPropertySource(
        properties = {
            "thi360.push.worker.scheduling-enabled=true",
            "thi360.push.worker.poll-delay=PT0.1S",
            "thi360.push.worker.io-timeout=PT5S"
        })
class PushWorkerIT extends AbstractIntegrationTest {

    static final AtomicInteger HEARTBEATS = new AtomicInteger();

    @TestConfiguration(proxyBeanMethods = false)
    static class HeartbeatConfig {
        @Bean
        Heartbeat pushWorkerTestHeartbeat() {
            return new Heartbeat();
        }
    }

    public static class Heartbeat {
        @Scheduled(fixedDelay = 25)
        public void beat() {
            HEARTBEATS.incrementAndGet();
        }
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private MutableClock mutableClock;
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
    void scheduledPushWorkerDeliversJobsWithoutBlockingSharedScheduler() throws Exception {
        TestStudent student = PushDeviceTestSupport.createStudentInDb(jdbc, "push-wrk", "vi");
        createdUserIds.add(student.id());
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        Instant now = mutableClock.instant();

        UUID regId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "ANDROID", PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, now);

        CountDownLatch enteredSend = new CountDownLatch(1);
        CompletableFuture<PushOutcome> pendingOutcome = new CompletableFuture<>();
        fakeAndroidPushChannel.setSendHandler(msg -> {
            enteredSend.countDown();
            return pendingOutcome;
        });

        UUID notifId = PushJobTestSupport.insertSystemNotification(
                jdbc, student.id(), "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề lịch worker"), now);
        UUID jobId = PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, student.id(), null, regId, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);

        assertThat(enteredSend.await(10, TimeUnit.SECONDS)).isTrue();

        int beatsBefore = HEARTBEATS.get();
        Awaitility.await()
                .atMost(Duration.ofSeconds(3))
                .untilAsserted(() -> assertThat(HEARTBEATS.get()).isGreaterThan(beatsBefore + 3));

        pendingOutcome.complete(new PushOutcome.Accepted());
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            PushJobRow row = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
            assertThat(row.status()).isEqualTo("ACCEPTED");
            assertThat(row.attempts()).isEqualTo(1);
        });
    }
}
