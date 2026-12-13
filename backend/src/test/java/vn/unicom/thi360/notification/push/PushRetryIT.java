package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.spi.NotificationPushContentPort;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.notification.push.PushJobTestSupport.PushJobRow;
import vn.unicom.thi360.notification.push.application.PushChannelRegistry;
import vn.unicom.thi360.notification.push.application.PushDispatcher;
import vn.unicom.thi360.notification.push.application.PushMetrics;
import vn.unicom.thi360.notification.push.application.PushWorkerProperties;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore;
import vn.unicom.thi360.shared.push.ChannelState;
import vn.unicom.thi360.shared.push.PushOutcome;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(PushTestConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class PushRetryIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private MutableClock mutableClock;
    @Autowired private PushDispatcher pushDispatcher;
    @Autowired private PushDeviceDirectory pushDeviceDirectory;
    @Autowired private NotificationPushContentPort contentPort;
    @Autowired private PushChannelRegistry channelRegistry;
    @Autowired private PushMetrics pushMetrics;
    @Autowired private PushWorkerProperties workerProperties;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private FakePushChannel fakeIosPushChannel;
    @Autowired private FakePushChannel fakeAndroidPushChannel;

    @MockitoSpyBean private PushJobStore pushJobStore;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        reset(pushJobStore);
        mutableClock.setAt(PushTestConfig.DEFAULT_START);
        fakeIosPushChannel.reset();
        fakeAndroidPushChannel.reset();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
    }

    @AfterEach
    void tearDown() {
        reset(pushJobStore);
        PushJobTestSupport.deleteAllPushJobs(jdbc);
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void alwaysRetryExecutesFiveAttemptsWithBackoffScheduleThenLogsExhausted(CapturedOutput output) throws Exception {
        TestStudent student = createStudent("push-ret-5");
        UUID regId = registerActiveAndroid(student.id());
        Instant t0 = mutableClock.instant();
        UUID jobId = createJob(student.id(), regId, t0);

        fakeAndroidPushChannel.setOutcome(PushOutcome.Retry.withoutDelay());

        // Attempt 1 at t0
        pushDispatcher.runOnce();
        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
        assertThat(PushJobTestSupport.findById(jdbc, jobId).orElseThrow().attempts()).isEqualTo(1);

        Duration[] delays = {
            Duration.ofSeconds(15), Duration.ofMinutes(1), Duration.ofMinutes(4), Duration.ofMinutes(16)
        };
        for (int i = 0; i < delays.length; i++) {
            Duration delay = delays[i];
            // 1 second before due -> must NOT fire
            mutableClock.advance(delay.minusSeconds(1));
            pushDispatcher.runOnce();
            assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(i + 1);

            // At due -> fires attempt i + 2
            mutableClock.advance(Duration.ofSeconds(1));
            pushDispatcher.runOnce();
            assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(i + 2);
        }

        PushJobRow finalRow = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
        assertThat(finalRow.status()).isEqualTo("FAILED");
        assertThat(finalRow.finalReason()).isEqualTo("RETRIES_EXHAUSTED");
        assertThat(finalRow.attempts()).isEqualTo(5);
        assertThat(finalRow.claimToken()).isNull();

        long failureLogs = output.getAll().lines()
                .filter(l -> l.contains("Push job failed") && l.contains(jobId.toString()) && l.contains("RETRIES_EXHAUSTED"))
                .count();
        assertThat(failureLogs).isEqualTo(1);

        // Further runs never attempt a 6th send
        mutableClock.advance(Duration.ofMinutes(30));
        pushDispatcher.runOnce();
        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(5);
    }

    @Test
    void retryAfter30MinutesRespectedAndExceedingDeadlineFailsWithLog(CapturedOutput output) throws Exception {
        TestStudent student = createStudent("push-ret-ra");
        UUID regId = registerActiveAndroid(student.id());
        Instant t0 = mutableClock.instant();
        UUID jobId = createJob(student.id(), regId, t0);

        AtomicInteger calls = new AtomicInteger();
        fakeAndroidPushChannel.setSendHandler(msg -> {
            int n = calls.incrementAndGet();
            if (n == 3) {
                return CompletableFuture.completedFuture(PushOutcome.Retry.after(Duration.ofMinutes(30)));
            }
            if (n == 4) {
                return CompletableFuture.completedFuture(PushOutcome.Retry.after(Duration.ofMinutes(30)));
            }
            return CompletableFuture.completedFuture(PushOutcome.Retry.withoutDelay());
        });

        // Attempt 1 (t=0) -> +15s, Attempt 2 (t=15s) -> +1m, Attempt 3 (t=75s) -> Retry-After 30m (t=31m15s)
        pushDispatcher.runOnce();
        mutableClock.advance(Duration.ofSeconds(15));
        pushDispatcher.runOnce();
        mutableClock.advance(Duration.ofMinutes(1));
        pushDispatcher.runOnce();
        assertThat(calls.get()).isEqualTo(3);

        // 29 minutes later (t=30m15s): must NOT call early
        mutableClock.advance(Duration.ofMinutes(29));
        pushDispatcher.runOnce();
        assertThat(calls.get()).isEqualTo(3);

        // At 30 minutes (t=31m15s): Attempt 4 returns Retry-After 30m -> 61m15s > deadline_at (60m) -> DEADLINE_EXCEEDED
        mutableClock.advance(Duration.ofMinutes(1));
        pushDispatcher.runOnce();
        assertThat(calls.get()).isEqualTo(4);

        PushJobRow row = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
        assertThat(row.status()).isEqualTo("FAILED");
        assertThat(row.finalReason()).isEqualTo("DEADLINE_EXCEEDED");
        assertThat(row.attempts()).isEqualTo(4);

        long deadlineLogs = output.getAll().lines()
                .filter(l -> l.contains("Push job failed") && l.contains(jobId.toString()) && l.contains("DEADLINE_EXCEEDED"))
                .count();
        assertThat(deadlineLogs).isEqualTo(1);
    }

    @Test
    void crashAfterFifthRequestReceivedAndCrashAfterFifthCasBeforeIoBothSweepToRetriesExhausted() throws Exception {
        TestStudent student = createStudent("push-ret-c5");
        UUID regId = registerActiveAndroid(student.id());
        Instant t0 = mutableClock.instant();

        // Case A: crash after channel received 5th request (result never persisted) -> sweep marks RETRIES_EXHAUSTED, total 5 requests
        UUID jobA = createJob(student.id(), regId, t0);
        jdbc.update("UPDATE notification.push_job SET attempts = 4 WHERE id = ?", jobA);
        AtomicInteger reqA = new AtomicInteger();
        fakeAndroidPushChannel.setSendHandler(msg -> {
            reqA.incrementAndGet();
            return CompletableFuture.completedFuture(new PushOutcome.Accepted());
        });
        doAnswer(inv -> {
                    mutableClock.advance(Duration.ofSeconds(26));
                    throw new TransientDataAccessResourceException("simulated crash recording 5th result");
                })
                .when(pushJobStore)
                .casMarkAccepted(any(), any());

        pushDispatcher.runOnce();
        assertThat(reqA.get()).isEqualTo(1); // 5th attempt sent
        reset(pushJobStore);

        // Still held while lease hasn't expired -> NOT swept
        PushJobRow heldRow = PushJobTestSupport.findById(jdbc, jobA).orElseThrow();
        assertThat(heldRow.status()).isEqualTo("PENDING");
        assertThat(heldRow.attempts()).isEqualTo(5);
        assertThat(heldRow.claimToken()).isNotNull();
        pushDispatcher.runOnce();
        assertThat(PushJobTestSupport.findById(jdbc, jobA).orElseThrow().status()).isEqualTo("PENDING");

        // Advance past lease_until -> swept to RETRIES_EXHAUSTED without a 6th request or CHECK error
        mutableClock.advance(Duration.ofSeconds(10));
        pushDispatcher.runOnce();
        PushJobRow sweptA = PushJobTestSupport.findById(jdbc, jobA).orElseThrow();
        assertThat(sweptA.status()).isEqualTo("FAILED");
        assertThat(sweptA.finalReason()).isEqualTo("RETRIES_EXHAUSTED");
        assertThat(sweptA.attempts()).isEqualTo(5);
        assertThat(reqA.get()).isEqualTo(1);

        // Case B: crash after CAS attempt 5, BEFORE I/O (invariant rejects send) -> sweep marks RETRIES_EXHAUSTED, 0 new requests (4 prior)
        Instant t1 = mutableClock.instant();
        UUID jobB = createJob(student.id(), regId, t1);
        jdbc.update("UPDATE notification.push_job SET attempts = 4 WHERE id = ?", jobB);
        AtomicInteger reqB = new AtomicInteger();
        fakeAndroidPushChannel.setSendHandler(msg -> {
            reqB.incrementAndGet();
            return CompletableFuture.completedFuture(new PushOutcome.Accepted());
        });
        doAnswer(inv -> {
                    Object res = inv.callRealMethod();
                    mutableClock.advance(Duration.ofSeconds(16)); // violates t + 15s <= lease_until -> skips I/O
                    return res;
                })
                .when(pushJobStore)
                .casIncrementAttempt(any(), any(), any(), any());

        pushDispatcher.runOnce();
        reset(pushJobStore);
        assertThat(reqB.get()).isZero();
        assertThat(PushJobTestSupport.findById(jdbc, jobB).orElseThrow().attempts()).isEqualTo(5);

        mutableClock.advance(Duration.ofSeconds(20));
        pushDispatcher.runOnce();
        PushJobRow sweptB = PushJobTestSupport.findById(jdbc, jobB).orElseThrow();
        assertThat(sweptB.status()).isEqualTo("FAILED");
        assertThat(sweptB.finalReason()).isEqualTo("RETRIES_EXHAUSTED");
        assertThat(sweptB.attempts()).isEqualTo(5);
        assertThat(reqB.get()).isZero();
    }

    @Test
    void retryThenConfigErrorFailsKeepingAttemptsAtOneAndHeldJobIsNotSwept() throws Exception {
        TestStudent student = createStudent("push-ret-cfg");
        UUID regId = registerActiveAndroid(student.id());
        Instant t0 = mutableClock.instant();
        UUID jobId = createJob(student.id(), regId, t0);

        fakeAndroidPushChannel.setOutcome(PushOutcome.Retry.withoutDelay());
        pushDispatcher.runOnce();
        assertThat(PushJobTestSupport.findById(jdbc, jobId).orElseThrow().attempts()).isEqualTo(1);

        fakeAndroidPushChannel.setChannelState(ChannelState.CONFIG_ERROR);
        pushDispatcher.runOnce();
        PushJobRow failed = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.finalReason()).isEqualTo("CHANNEL_CONFIG");
        assertThat(failed.attempts()).isEqualTo(1);
    }

    @Test
    void acceptedResultRetriedOnTransientDbErrorSucceedsOnThirdWriteWithSingleHttpCall() throws Exception {
        TestStudent student = createStudent("push-ret-db3");
        UUID regId = registerActiveAndroid(student.id());
        UUID jobId = createJob(student.id(), regId, mutableClock.instant());

        AtomicInteger writeAttempts = new AtomicInteger();
        doAnswer(inv -> {
                    if (writeAttempts.incrementAndGet() <= 2) {
                        throw new TransientDataAccessResourceException("transient db blip");
                    }
                    return inv.callRealMethod();
                })
                .when(pushJobStore)
                .casMarkAccepted(any(), any());

        pushDispatcher.runOnce();

        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
        assertThat(writeAttempts.get()).isEqualTo(3);
        PushJobRow row = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
        assertThat(row.status()).isEqualTo("ACCEPTED");
        assertThat(row.attempts()).isEqualTo(1);
    }

    @Test
    void lostResultTwiceConsecutivelyRespectsCasBackoffAndSucceedsOnThirdAttempt() throws Exception {
        TestStudent student = createStudent("push-ret-lost2");
        UUID regId = registerActiveAndroid(student.id());
        UUID jobId = createJob(student.id(), regId, mutableClock.instant());

        // Lose result 1: DB error past lease cutoff (attempts=1, next_attempt_at=+15s, lease_until=+30s)
        doAnswer(inv -> {
                    mutableClock.advance(Duration.ofSeconds(26));
                    throw new TransientDataAccessResourceException("lost result 1");
                })
                .when(pushJobStore)
                .casMarkAccepted(any(), any());
        pushDispatcher.runOnce();
        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);

        // Advance past lease_until (+31s) and next_attempt_at (+15s) -> Attempt 2 runs and also loses result!
        mutableClock.advance(Duration.ofSeconds(6)); // t = +32s
        doAnswer(inv -> {
                    mutableClock.advance(Duration.ofSeconds(26));
                    throw new TransientDataAccessResourceException("lost result 2");
                })
                .when(pushJobStore)
                .casMarkAccepted(any(), any());
        pushDispatcher.runOnce();
        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(2);

        // After attempt 2 (at t=+32s): lease_until = t+62s, next_attempt_at = t+32s+60s = t+92s.
        // At t=+65s: lease expired, sweeper releases claim, BUT next_attempt_at (+92s) NOT reached -> must NOT send!
        reset(pushJobStore);
        mutableClock.advance(Duration.ofSeconds(7)); // t = +65s
        pushDispatcher.runOnce();
        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(2);
        assertThat(PushJobTestSupport.findById(jdbc, jobId).orElseThrow().claimToken()).isNull();

        // Advance to t=+93s (>= next_attempt_at): Attempt 3 runs and persists ACCEPTED
        mutableClock.advance(Duration.ofSeconds(28));
        pushDispatcher.runOnce();
        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(3);

        PushJobRow row = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
        assertThat(row.status()).isEqualTo("ACCEPTED");
        assertThat(row.attempts()).isEqualTo(3);

        // No further sends after ACCEPTED
        mutableClock.advance(Duration.ofMinutes(10));
        pushDispatcher.runOnce();
        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(3);
    }

    @Test
    void transientDbErrorUntil20sPreventsWorkerBAt16sFromReclaimingDespiteNextAttemptAtPassed() throws Exception {
        TestStudent student = createStudent("push-ret-16v20");
        UUID regId = registerActiveAndroid(student.id());
        UUID jobId = createJob(student.id(), regId, mutableClock.instant());

        CountDownLatch inRecordRetry = new CountDownLatch(1);
        CountDownLatch workerBChecked = new CountDownLatch(1);
        AtomicInteger callCount = new AtomicInteger();

        doAnswer(inv -> {
                    int n = callCount.incrementAndGet();
                    if (n == 1) {
                        inRecordRetry.countDown();
                        assertThat(workerBChecked.await(10, TimeUnit.SECONDS)).isTrue();
                        mutableClock.advance(Duration.ofSeconds(4)); // t = 20s (still < 25s cutoff)
                        throw new TransientDataAccessResourceException("still failing at 20s");
                    }
                    return inv.callRealMethod();
                })
                .when(pushJobStore)
                .casMarkAccepted(any(), any());

        PushDispatcher workerB = new PushDispatcher(
                pushJobStore,
                pushDeviceDirectory,
                contentPort,
                channelRegistry,
                pushMetrics,
                workerProperties,
                transactionManager,
                mutableClock);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> fA = pool.submit(pushDispatcher::runOnce);
            assertThat(inRecordRetry.await(10, TimeUnit.SECONDS)).isTrue();

            // At t = 16s: next_attempt_at (15s) passed, BUT lease_until (30s) still valid -> Worker B must NOT reclaim!
            mutableClock.advance(Duration.ofSeconds(16));
            int claimedByB = workerB.runOnce();
            assertThat(claimedByB).isZero();
            assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);

            workerBChecked.countDown();
            fA.get(10, TimeUnit.SECONDS);

            PushJobRow row = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
            assertThat(row.status()).isEqualTo("ACCEPTED");
            assertThat(row.attempts()).isEqualTo(1);
            assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
        } finally {
            workerB.shutdown();
            pool.shutdownNow();
        }
    }

    private TestStudent createStudent(String prefix) {
        TestStudent student = PushDeviceTestSupport.createStudentInDb(jdbc, prefix, "vi");
        createdUserIds.add(student.id());
        return student;
    }

    private UUID registerActiveAndroid(UUID userId) {
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, userId);
        return PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), userId, sid, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, mutableClock.instant());
    }

    private UUID createJob(UUID userId, UUID regId, Instant createdAt) throws Exception {
        UUID notifId = PushJobTestSupport.insertSystemNotification(
                jdbc, userId, "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề thử lại"), createdAt);
        return PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, userId, null, regId, 1, "ANDROID", createdAt, createdAt.plus(Duration.ofHours(1)), createdAt);
    }
}
