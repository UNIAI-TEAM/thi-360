package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.application.AttemptDeadlineWorker;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.attempt.application.OverdueAttemptCloser;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EndReason;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

/**
 * Hết giờ đồng loạt (UNI-2885, AC-48): worker và request của thí sinh cùng đóng một lượt thì lượt đóng
 * đúng một lần và được chấm đúng một lần; hai relay cùng lấy một sự kiện, hoặc sự kiện chấm lỗi được
 * thử lại, cũng không chấm hai lần; không lượt nào kẹt ở {@code IN_PROGRESS} hay {@code GRADING}.
 */
class AttemptDeadlineRaceIT extends AbstractAttemptDsIT {

    private static final String EXAM = "DS-HSA-PART-MATH-MINI";
    private static final long WAIT_SECONDS = 15;

    @Autowired private AttemptDeadlineWorker worker;
    @Autowired private OutboxRelay outboxRelay;

    @MockitoSpyBean private EntitlementPort entitlementPort;
    @MockitoSpyBean private OverdueAttemptCloser overdueCloser;
    @MockitoSpyBean private AttemptGradingService gradingService;

    /** Sự kiện của các lớp IT khác dùng chung ngữ cảnh nằm trước sự kiện của ca này; một lần relay chỉ lấy 500 sự kiện. */
    @BeforeEach
    void drainOutboxBacklog() {
        for (int round = 0; round < 20; round++) {
            if (outboxRelay.relayBatch(500) == 0) {
                return;
            }
        }
    }

    @AfterEach
    void resetSpiesAndClock() {
        reset(entitlementPort, overdueCloser, gradingService);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
    }

    @Test
    void heartbeatHoldingCloseLockMakesWorkerSkipAndGradesOnce() throws Exception {
        OpenAttempt open = openAttempt("race-hb-first");
        mutableClock.setAt(open.deadline().plusSeconds(30));

        CountDownLatch requestInConfirmUse = new CountDownLatch(1);
        CountDownLatch workerSwept = new CountDownLatch(1);
        doAnswer(inv -> {
                    requestInConfirmUse.countDown();
                    assertThat(workerSwept.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
                    return inv.callRealMethod();
                })
                .when(entitlementPort)
                .confirmUse(open.attemptId());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<MvcResult> heartbeat =
                    pool.submit(() -> performHeartbeat(open.userId(), open.attemptId(), open.sessionId()));
            assertThat(requestInConfirmUse.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

            assertThat(worker.sweepOverdue()).isZero();
            workerSwept.countDown();

            MvcResult res = heartbeat.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(res.getResponse().getStatus()).isEqualTo(200);
            assertThat(json(res).path("state").asText()).isEqualTo("GRADING");
        } finally {
            pool.shutdownNow();
        }

        assertClosedOnceAtDeadline(open);
        relayUntilGraded(open.attemptId());
        assertGradedOnce(open.attemptId());
    }

    @Test
    void workerHoldingCloseLockMakesHeartbeatWaitAndGradesOnce() throws Exception {
        OpenAttempt open = openAttempt("race-worker-first");
        mutableClock.setAt(open.deadline().plusSeconds(30));

        CountDownLatch workerInConfirmUse = new CountDownLatch(1);
        CountDownLatch requestEnteredCloser = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        doAnswer(inv -> {
                    workerInConfirmUse.countDown();
                    assertThat(releaseWorker.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
                    return inv.callRealMethod();
                })
                .when(entitlementPort)
                .confirmUse(open.attemptId());
        doAnswer(inv -> {
                    requestEnteredCloser.countDown();
                    return inv.callRealMethod();
                })
                .when(overdueCloser)
                .closeIfOverdue(eq(open.attemptId()), any());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> sweep = pool.submit(() -> worker.sweepOverdue());
            assertThat(workerInConfirmUse.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

            Future<MvcResult> heartbeat =
                    pool.submit(() -> performHeartbeat(open.userId(), open.attemptId(), open.sessionId()));
            assertThat(requestEnteredCloser.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            awaitAttemptRowLockWait();
            releaseWorker.countDown();

            assertThat(sweep.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            MvcResult res = heartbeat.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(res.getResponse().getStatus()).isEqualTo(200);
            assertThat(json(res).path("state").asText()).isEqualTo("GRADING");
        } finally {
            pool.shutdownNow();
        }

        assertClosedOnceAtDeadline(open);
        relayUntilGraded(open.attemptId());
        assertGradedOnce(open.attemptId());
    }

    @Test
    void workerHoldingCloseLockMakesSubmitReturnTimeUpAndGradesOnce() throws Exception {
        OpenAttempt open = openAttempt("race-worker-submit");
        mutableClock.setAt(open.deadline().plusSeconds(30));

        CountDownLatch workerInConfirmUse = new CountDownLatch(1);
        CountDownLatch requestEnteredCloser = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        doAnswer(inv -> {
                    workerInConfirmUse.countDown();
                    assertThat(releaseWorker.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
                    return inv.callRealMethod();
                })
                .when(entitlementPort)
                .confirmUse(open.attemptId());
        doAnswer(inv -> {
                    requestEnteredCloser.countDown();
                    return inv.callRealMethod();
                })
                .when(overdueCloser)
                .closeIfOverdue(eq(open.attemptId()), any());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> sweep = pool.submit(() -> worker.sweepOverdue());
            assertThat(workerInConfirmUse.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

            Future<MvcResult> submit =
                    pool.submit(() -> performSubmit(
                            open.userId(), open.attemptId(), "race-submit-" + UUID.randomUUID(), open.sessionId(), null));
            assertThat(requestEnteredCloser.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            awaitAttemptRowLockWait();
            releaseWorker.countDown();

            assertThat(sweep.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            MvcResult res = submit.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(res.getResponse().getStatus()).isEqualTo(200);
            assertThat(json(res).path("endReason").asText()).isEqualTo("TIME_UP");
        } finally {
            pool.shutdownNow();
        }

        assertClosedOnceAtDeadline(open);
        relayUntilGraded(open.attemptId());
        assertGradedOnce(open.attemptId());
    }

    @Test
    void twoRelaysPollingTheSameEventGradeOnce() throws Exception {
        OpenAttempt open = openAttempt("race-two-relays");
        mutableClock.setAt(open.deadline().plusSeconds(30));
        assertThat(worker.sweepOverdue()).isEqualTo(1);
        assertClosedOnceAtDeadline(open);

        CountDownLatch firstRelayGrading = new CountDownLatch(1);
        CountDownLatch secondRelayDone = new CountDownLatch(1);
        doAnswer(inv -> {
                    firstRelayGrading.countDown();
                    assertThat(secondRelayDone.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
                    return inv.callRealMethod();
                })
                .when(gradingService)
                .gradeFinishedAttempt(open.attemptId());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> firstRelay = pool.submit(() -> outboxRelay.relayBatch(500));
            assertThat(firstRelayGrading.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

            outboxRelay.relayBatch(500);
            assertThat(gradedEvents(open.attemptId())).isZero();
            secondRelayDone.countDown();

            firstRelay.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        verify(gradingService, times(1)).gradeFinishedAttempt(open.attemptId());
        assertGradedOnce(open.attemptId());
    }

    @Test
    void failedGradingIsRetriedAndRedeliveryDoesNotGradeTwice() throws Exception {
        OpenAttempt open = openAttempt("race-grading-retry");
        mutableClock.setAt(open.deadline().plusSeconds(30));
        assertThat(worker.sweepOverdue()).isEqualTo(1);

        AtomicBoolean failedOnce = new AtomicBoolean();
        doAnswer(inv -> {
                    if (failedOnce.compareAndSet(false, true)) {
                        throw new IllegalStateException("simulated grading outage");
                    }
                    return inv.callRealMethod();
                })
                .when(gradingService)
                .gradeFinishedAttempt(open.attemptId());

        outboxRelay.relayBatch(500);
        assertThat(attemptRepository.findById(open.attemptId()).orElseThrow().getState())
                .isEqualTo(AttemptState.GRADING);
        assertThat(((Number) outboxRow(open.attemptId()).get("attempts")).intValue()).isEqualTo(1);

        mutableClock.advance(OutboxRelay.INITIAL_BACKOFF.plusSeconds(1));
        relayUntilGraded(open.attemptId());
        assertThat(((Number) outboxRow(open.attemptId()).get("attempts")).intValue()).isEqualTo(1);

        gradingService.gradeFinishedAttempt(open.attemptId());
        outboxRelay.relayBatch(500);

        verify(gradingService, times(3)).gradeFinishedAttempt(open.attemptId());
        assertGradedOnce(open.attemptId());
    }

    private record OpenAttempt(UUID userId, UUID attemptId, UUID sessionId, Instant deadline) {}

    private OpenAttempt openAttempt(String label) throws Exception {
        UUID userId = createStudent(label);
        GrantOrderResult.Line line = grant(userId, EXAM, 2, List.of());
        Attempt attempt = startAndAwaitOpen(userId, label, line.entitlementId(), null);
        UUID sessionId = claimSession(userId, attempt.getId());
        Instant deadline =
                attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId()).getFirst().getDeadlineAt();
        clearInvocations(entitlementPort, overdueCloser, gradingService);
        return new OpenAttempt(userId, attempt.getId(), sessionId, deadline);
    }

    private void assertClosedOnceAtDeadline(OpenAttempt open) {
        Attempt closed = attemptRepository.findById(open.attemptId()).orElseThrow();
        assertThat(closed.getState()).isEqualTo(AttemptState.GRADING);
        assertThat(closed.getEndReason()).isEqualTo(EndReason.TIME_UP);
        assertThat(closed.getFinishedAt()).isEqualTo(open.deadline());
        verify(entitlementPort, times(1)).confirmUse(open.attemptId());
        assertThat(countEntitlementUsage(open.attemptId(), "USED")).isEqualTo(1);
        assertThat(countOutboxEvents(open.attemptId(), "attempt.finished")).isEqualTo(1);
    }

    private void relayUntilGraded(UUID attemptId) {
        for (int round = 0; round < 5 && outboxRow(attemptId).get("processed_at") == null; round++) {
            outboxRelay.relayBatch(500);
        }
    }

    private void assertGradedOnce(UUID attemptId) {
        Attempt graded = attemptRepository.findById(attemptId).orElseThrow();
        assertThat(graded.getState()).isEqualTo(AttemptState.SCORED);
        assertThat(graded.getGradedAt()).isNotNull();
        assertThat(graded.getGradingError()).isNull();
        assertThat(gradedEvents(attemptId)).isEqualTo(1);
        Map<String, Object> outbox = outboxRow(attemptId);
        assertThat(outbox.get("processed_at")).isNotNull();
        assertThat(outbox.get("failed_at")).isNull();
    }

    private int gradedEvents(UUID attemptId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.attempt_event WHERE attempt_id = ? AND type = ?",
                Integer.class,
                attemptId,
                AttemptEventType.GRADED.name());
        return count == null ? 0 : count;
    }

    private Map<String, Object> outboxRow(UUID attemptId) {
        return jdbc.queryForMap(
                """
                SELECT attempts, processed_at, failed_at FROM shared.outbox_event
                WHERE topic = 'attempt.finished' AND payload->>'attemptId' = ?
                """,
                attemptId.toString());
    }

    private void awaitAttemptRowLockWait() throws InterruptedException {
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(WAIT_SECONDS).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            Integer waiting = jdbc.queryForObject(
                    """
                    SELECT COUNT(*) FROM pg_stat_activity
                    WHERE datname = current_database()
                      AND pid <> pg_backend_pid()
                      AND state = 'active'
                      AND wait_event_type = 'Lock'
                      AND query ILIKE '%attempt.attempt%'
                    """,
                    Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Timed out waiting for PostgreSQL FOR UPDATE lock contention");
    }
}
