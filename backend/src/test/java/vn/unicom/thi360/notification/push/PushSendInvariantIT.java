package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DeadlockLoserDataAccessException;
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
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore.ClaimedPushJob;
import vn.unicom.thi360.shared.push.PushChannel;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(PushTestConfig.class)
class PushSendInvariantIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private MutableClock mutableClock;
    @Autowired private PushChannelRegistry channelRegistry;
    @Autowired private PushWorkerProperties workerProperties;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private FakePushChannel fakeIosPushChannel;
    @Autowired private FakePushChannel fakeAndroidPushChannel;

    @MockitoSpyBean private PushJobStore pushJobStore;
    @MockitoSpyBean private PushDeviceDirectory pushDeviceDirectory;
    @MockitoSpyBean private NotificationPushContentPort contentPort;
    @MockitoSpyBean private PushMetrics pushMetrics;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        reset(pushJobStore, pushDeviceDirectory, contentPort, pushMetrics);
        mutableClock.setAt(PushTestConfig.DEFAULT_START);
        fakeIosPushChannel.reset();
        fakeAndroidPushChannel.reset();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
    }

    @AfterEach
    void tearDown() {
        reset(pushJobStore, pushDeviceDirectory, contentPort, pushMetrics);
        PushJobTestSupport.deleteAllPushJobs(jdbc);
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @ParameterizedTest
    @CsvSource({
        "BEFORE_RESOLVE, false",
        "BEFORE_RESOLVE, true",
        "IN_RESOLVE, false",
        "IN_RESOLVE, true"
    })
    void branchesAAndBRespectLeaseReclaimAndDeadlineWithoutDuplicateOrLateSend(
            String pausePoint, boolean pastDeadline) throws Exception {
        TestStudent student = createStudent("push-inv-ab");
        UUID regId = registerActiveAndroid(student.id());
        UUID jobId = createJob(student.id(), regId, mutableClock.instant());

        CountDownLatch workerAPaused = new CountDownLatch(1);
        CountDownLatch releaseWorkerA = new CountDownLatch(1);
        AtomicReference<Thread> workerAThread = new AtomicReference<>();

        if ("BEFORE_RESOLVE".equals(pausePoint)) {
            doAnswer(inv -> {
                        if (Thread.currentThread().equals(workerAThread.get())) {
                            workerAPaused.countDown();
                            assertThat(releaseWorkerA.await(10, TimeUnit.SECONDS)).isTrue();
                        }
                        return inv.callRealMethod();
                    })
                    .when(contentPort)
                    .find(anyCollection());
        } else {
            doAnswer(inv -> {
                        if (Thread.currentThread().equals(workerAThread.get())) {
                            workerAPaused.countDown();
                            assertThat(releaseWorkerA.await(10, TimeUnit.SECONDS)).isTrue();
                        }
                        return inv.callRealMethod();
                    })
                    .when(pushDeviceDirectory)
                    .resolveForSend(anyCollection());
        }

        PushDispatcher workerA = newDispatcher();
        PushDispatcher workerB = newDispatcher();

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> fA = pool.submit(() -> {
                workerAThread.set(Thread.currentThread());
                return workerA.runOnce();
            });
            assertThat(workerAPaused.await(10, TimeUnit.SECONDS)).isTrue();

            if (pastDeadline) {
                mutableClock.advance(Duration.ofHours(1).plusSeconds(1));
                workerB.runOnce();
                PushJobRow afterB = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
                assertThat(afterB.status()).isEqualTo("FAILED");
                assertThat(afterB.finalReason()).isEqualTo("DEADLINE_EXCEEDED");
                assertThat(afterB.claimToken()).isNull();
                assertThat(fakeAndroidPushChannel.receivedCount()).isZero();

                releaseWorkerA.countDown();
                fA.get(10, TimeUnit.SECONDS);

                PushJobRow finalRow = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
                assertThat(finalRow.status()).isEqualTo("FAILED");
                assertThat(finalRow.finalReason()).isEqualTo("DEADLINE_EXCEEDED");
                assertThat(finalRow.claimToken()).isNull();
                assertThat(fakeAndroidPushChannel.receivedCount()).isZero();
            } else {
                mutableClock.advance(Duration.ofSeconds(31));
                workerB.runOnce();
                assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
                PushJobRow afterB = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
                assertThat(afterB.status()).isEqualTo("ACCEPTED");

                releaseWorkerA.countDown();
                fA.get(10, TimeUnit.SECONDS);

                PushJobRow finalRow = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
                assertThat(finalRow.status()).isEqualTo("ACCEPTED");
                assertThat(finalRow.attempts()).isEqualTo(1);
                assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
            }
        } finally {
            workerA.shutdown();
            workerB.shutdown();
            pool.shutdownNow();
        }
    }

    @Test
    void branchBDeadlock40P01RollsBackReleasesClaimsAndNextCycleSends() throws Exception {
        TestStudent student = createStudent("push-inv-40p01");
        UUID regId = registerActiveAndroid(student.id());
        UUID jobId = createJob(student.id(), regId, mutableClock.instant());

        AtomicBoolean threwOnce = new AtomicBoolean(false);
        doAnswer(inv -> {
                    if (threwOnce.compareAndSet(false, true)) {
                        throw new DeadlockLoserDataAccessException(
                                "simulated deadlock", new SQLException("deadlock detected", "40P01"));
                    }
                    return inv.callRealMethod();
                })
                .when(pushDeviceDirectory)
                .resolveForSend(anyCollection());

        PushDispatcher worker = newDispatcher();
        try {
            worker.runOnce();
            assertThat(fakeAndroidPushChannel.receivedCount()).isZero();
            PushJobRow afterRollback = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
            assertThat(afterRollback.status()).isEqualTo("PENDING");
            assertThat(afterRollback.attempts()).isZero();
            assertThat(afterRollback.claimToken()).isNull();

            worker.runOnce();
            assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
            PushJobRow afterRetry = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
            assertThat(afterRetry.status()).isEqualTo("ACCEPTED");
            assertThat(afterRetry.attempts()).isEqualTo(1);
        } finally {
            worker.shutdown();
        }
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void branchCAfterCasBeforeCommitSkipsSendOnInvariantViolationThenWorkerBFinishes(boolean pastDeadline)
            throws Exception {
        TestStudent student = createStudent("push-inv-c");
        UUID regId = registerActiveAndroid(student.id());
        UUID jobId = createJob(student.id(), regId, mutableClock.instant());

        CountDownLatch afterCasLocked = new CountDownLatch(1);
        CountDownLatch releaseCommit = new CountDownLatch(1);
        AtomicReference<Thread> workerAThread = new AtomicReference<>();

        doAnswer(inv -> {
                    Object res = inv.callRealMethod();
                    if (Thread.currentThread().equals(workerAThread.get())) {
                        afterCasLocked.countDown();
                        assertThat(releaseCommit.await(10, TimeUnit.SECONDS)).isTrue();
                    }
                    return res;
                })
                .when(pushJobStore)
                .casIncrementAttempt(any(), any(), any(), any());

        PushDispatcher workerA = newDispatcher();
        PushDispatcher workerB = newDispatcher();

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> fA = pool.submit(() -> {
                workerAThread.set(Thread.currentThread());
                return workerA.runOnce();
            });
            assertThat(afterCasLocked.await(10, TimeUnit.SECONDS)).isTrue();

            // Advance past lease_until - 15s (16s): B runs a cycle and skips A's locked row -> 0 requests
            mutableClock.advance(Duration.ofSeconds(16));
            workerB.runOnce();
            assertThat(fakeAndroidPushChannel.receivedCount()).isZero();

            // Release A to commit: A checks send invariant (t + 15s > lease_until) -> does NOT send!
            releaseCommit.countDown();
            fA.get(10, TimeUnit.SECONDS);
            assertThat(fakeAndroidPushChannel.receivedCount()).isZero();

            // Now advance past lease_until and next_attempt_at (or past deadline_at) and run B
            if (pastDeadline) {
                mutableClock.advance(Duration.ofHours(1));
                workerB.runOnce();
                PushJobRow finalRow = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
                assertThat(finalRow.status()).isEqualTo("FAILED");
                assertThat(finalRow.finalReason()).isEqualTo("DEADLINE_EXCEEDED");
                assertThat(finalRow.claimToken()).isNull();
                assertThat(fakeAndroidPushChannel.receivedCount()).isZero();
            } else {
                mutableClock.advance(Duration.ofSeconds(20)); // total +36s: past lease_until (30s) & next_attempt_at (15s)
                workerB.runOnce();
                PushJobRow finalRow = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
                assertThat(finalRow.status()).isEqualTo("ACCEPTED");
                assertThat(finalRow.attempts()).isEqualTo(2);
                assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
            }
        } finally {
            workerA.shutdown();
            workerB.shutdown();
            pool.shutdownNow();
        }
    }

    @Test
    void branchC2SkipLockedReturnsOnlyControlJobWithin5SecondsWhenRequestingTwoPermits() throws Exception {
        TestStudent student = createStudent("push-inv-c2");
        UUID regId = registerActiveAndroid(student.id());
        Instant t0 = mutableClock.instant();
        UUID lockedJobId = createJob(student.id(), regId, t0);

        CountDownLatch afterCasLocked = new CountDownLatch(1);
        CountDownLatch releaseCommit = new CountDownLatch(1);
        AtomicReference<Thread> workerAThread = new AtomicReference<>();

        doAnswer(inv -> {
                    Object res = inv.callRealMethod();
                    if (Thread.currentThread().equals(workerAThread.get())) {
                        afterCasLocked.countDown();
                        assertThat(releaseCommit.await(10, TimeUnit.SECONDS)).isTrue();
                    }
                    return res;
                })
                .when(pushJobStore)
                .casIncrementAttempt(any(), any(), any(), any());

        PushDispatcher workerA = newDispatcher();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> fA = pool.submit(() -> {
                workerAThread.set(Thread.currentThread());
                return workerA.runOnce();
            });
            assertThat(afterCasLocked.await(10, TimeUnit.SECONDS)).isTrue();

            // Clock past lease_until (30s) and next_attempt_at, still before deadline_at
            mutableClock.advance(Duration.ofSeconds(35));

            // Insert control job AFTER A holds the write lock; both jobs are eligible on committed state
            UUID controlJobId = createJob(student.id(), regId, mutableClock.instant());
            Integer eligibleCount = jdbc.queryForObject(
                    """
                    SELECT COUNT(*) FROM notification.push_job
                    WHERE platform = 'ANDROID' AND status = 'PENDING' AND attempts < 5
                      AND deadline_at > ? AND next_attempt_at <= ?
                      AND (claim_token IS NULL OR lease_until < ?)
                    """,
                    Integer.class,
                    java.sql.Timestamp.from(mutableClock.instant()),
                    java.sql.Timestamp.from(mutableClock.instant()),
                    java.sql.Timestamp.from(mutableClock.instant()));
            assertThat(eligibleCount).isEqualTo(2);

            // Connection B calls claimBatch directly with 2 permits BEFORE releasing A -> SKIP LOCKED returns only controlJobId within 5s
            Future<List<ClaimedPushJob>> claimFuture = pool.submit(() -> pushJobStore.claimBatch(
                    PushChannel.Platform.ANDROID,
                    2,
                    mutableClock.instant(),
                    mutableClock.instant().plusSeconds(30),
                    UUID.randomUUID()));

            List<ClaimedPushJob> claimedByB = claimFuture.get(5, TimeUnit.SECONDS);
            assertThat(claimedByB).extracting(ClaimedPushJob::id).containsExactly(controlJobId);
            assertThat(claimedByB).extracting(ClaimedPushJob::id).doesNotContain(lockedJobId);

            releaseCommit.countDown();
            fA.get(10, TimeUnit.SECONDS);
        } finally {
            workerA.shutdown();
            pool.shutdownNow();
        }
    }

    @Test
    void branchDBlockedInvalidateIfSessionEndedDoesNotDelayLiveJobSendOrAcceptance() throws Exception {
        TestStudent deadStudent = createStudent("push-inv-d-dead");
        TestStudent liveStudent = createStudent("push-inv-d-live");
        Instant now = mutableClock.instant();

        UUID deadReg = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), deadStudent.id(), "dead-sid-" + UUID.randomUUID(), "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID liveReg = registerActiveAndroid(liveStudent.id());

        UUID deadJob = createJob(deadStudent.id(), deadReg, now);
        UUID liveJob = createJob(liveStudent.id(), liveReg, now);

        CountDownLatch inCleanup = new CountDownLatch(1);
        CountDownLatch releaseCleanup = new CountDownLatch(1);
        doAnswer(inv -> {
                    inCleanup.countDown();
                    assertThat(releaseCleanup.await(10, TimeUnit.SECONDS)).isTrue();
                    return inv.callRealMethod();
                })
                .when(pushDeviceDirectory)
                .invalidateIfSessionEnded(anyCollection());

        PushDispatcher workerA = newDispatcher();
        PushDispatcher workerB = newDispatcher();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> fA = pool.submit(workerA::runOnce);
            assertThat(inCleanup.await(10, TimeUnit.SECONDS)).isTrue();

            // While cleanup is STILL blocked, the live job has ALREADY sent and persisted ACCEPTED!
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
                assertThat(PushJobTestSupport.findById(jdbc, liveJob).orElseThrow().status()).isEqualTo("ACCEPTED");
            });

            workerB.runOnce();
            assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);

            releaseCleanup.countDown();
            fA.get(10, TimeUnit.SECONDS);

            assertThat(PushJobTestSupport.findById(jdbc, deadJob).orElseThrow().finalReason())
                    .isEqualTo("SESSION_ENDED");
            assertThat(PushDeviceTestSupport.findById(jdbc, deadReg).orElseThrow().active()).isFalse();
        } finally {
            workerA.shutdown();
            workerB.shutdown();
            pool.shutdownNow();
        }
    }

    @Test
    void branchEHeldAfterAcceptedCommitBeforePermitReleaseNeverCausesSecondSend() throws Exception {
        TestStudent student = createStudent("push-inv-e");
        UUID regId = registerActiveAndroid(student.id());
        UUID jobId = createJob(student.id(), regId, mutableClock.instant());

        CountDownLatch afterCommitBeforePermitRelease = new CountDownLatch(1);
        CountDownLatch releasePermitStep = new CountDownLatch(1);
        AtomicBoolean pausedOnce = new AtomicBoolean(false);

        doAnswer(inv -> {
                    Object res = inv.callRealMethod();
                    if ("accepted".equals(inv.getArgument(1)) && pausedOnce.compareAndSet(false, true)) {
                        afterCommitBeforePermitRelease.countDown();
                        assertThat(releasePermitStep.await(10, TimeUnit.SECONDS)).isTrue();
                    }
                    return res;
                })
                .when(pushMetrics)
                .recordJobOutcome(any(), anyString());

        PushDispatcher workerA = newDispatcher();
        PushDispatcher workerB = newDispatcher();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> fA = pool.submit(workerA::runOnce);
            assertThat(afterCommitBeforePermitRelease.await(10, TimeUnit.SECONDS)).isTrue();

            assertThat(PushJobTestSupport.findById(jdbc, jobId).orElseThrow().status()).isEqualTo("ACCEPTED");
            mutableClock.advance(Duration.ofSeconds(35));
            workerB.runOnce();
            assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);

            releasePermitStep.countDown();
            fA.get(10, TimeUnit.SECONDS);
            assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
        } finally {
            workerA.shutdown();
            workerB.shutdown();
            pool.shutdownNow();
        }
    }

    private PushDispatcher newDispatcher() {
        return new PushDispatcher(
                pushJobStore,
                pushDeviceDirectory,
                contentPort,
                channelRegistry,
                pushMetrics,
                workerProperties,
                transactionManager,
                mutableClock);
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

    private UUID createJob(UUID userId, UUID regId, Instant now) throws Exception {
        UUID notifId = PushJobTestSupport.insertSystemNotification(
                jdbc, userId, "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề bất biến"), now);
        return PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, userId, null, regId, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);
    }
}
