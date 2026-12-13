package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.spi.NotificationPushContentPort;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceLocks;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.notification.push.PushJobTestSupport.PushJobRow;
import vn.unicom.thi360.notification.push.application.PushChannelRegistry;
import vn.unicom.thi360.notification.push.application.PushDispatcher;
import vn.unicom.thi360.notification.push.application.PushMetrics;
import vn.unicom.thi360.notification.push.application.PushWorker;
import vn.unicom.thi360.notification.push.application.PushWorkerProperties;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore.NewPushJob;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.push.PushChannel;
import vn.unicom.thi360.shared.push.PushOutcome;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(PushTestConfig.class)
class PushDispatchConcurrencyIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SessionStore sessionStore;
    @Autowired private MutableClock mutableClock;
    @Autowired private PushDispatcher pushDispatcher;
    @Autowired private PushChannelRegistry channelRegistry;
    @Autowired private PushMetrics pushMetrics;
    @Autowired private PushWorkerProperties workerProperties;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private FakePushChannel fakeIosPushChannel;
    @Autowired private FakePushChannel fakeAndroidPushChannel;

    @MockitoSpyBean private PushJobStore pushJobStore;
    @MockitoSpyBean private PushDeviceDirectory pushDeviceDirectory;
    @MockitoSpyBean private NotificationPushContentPort contentPort;
    @MockitoSpyBean private PushDeviceLocks pushDeviceLocks;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        reset(pushJobStore, pushDeviceDirectory, contentPort, pushDeviceLocks);
        mutableClock.setAt(PushTestConfig.DEFAULT_START);
        fakeIosPushChannel.reset();
        fakeAndroidPushChannel.reset();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
    }

    @AfterEach
    void tearDown() {
        reset(pushJobStore, pushDeviceDirectory, contentPort, pushDeviceLocks);
        PushJobTestSupport.deleteAllPushJobs(jdbc);
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void twoWorkersProcess1000JobsEachExactlyOnce() throws Exception {
        TestStudent student = createStudent("push-cc-1k");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        Instant now = mutableClock.instant();
        UUID androidReg = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID iosReg = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "IOS", PushDeviceTestSupport.mockToken(),
                "development", "vi", "1.0.1", 1, 1L, true, null, now);

        int totalJobs = 1000;
        List<NewPushJob> jobs = new ArrayList<>(totalJobs);
        for (int i = 0; i < totalJobs; i++) {
            boolean ios = (i % 2 == 0);
            UUID notifId = PushJobTestSupport.insertSystemNotification(
                    jdbc, student.id(), "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề " + i), now);
            jobs.add(new NewPushJob(
                    Ids.newId(),
                    notifId,
                    student.id(),
                    null,
                    ios ? iosReg : androidReg,
                    1,
                    ios ? PushChannel.Platform.IOS : PushChannel.Platform.ANDROID,
                    now,
                    now.plus(Duration.ofHours(1)),
                    now));
        }
        pushJobStore.insertBatch(jobs);

        Set<UUID> seenNotifs = ConcurrentHashMap.newKeySet();
        AtomicInteger totalSent = new AtomicInteger();
        fakeIosPushChannel.setSendHandler(msg -> {
            totalSent.incrementAndGet();
            assertThat(seenNotifs.add(msg.notificationId())).as("duplicate ios send").isTrue();
            return CompletableFuture.completedFuture(new PushOutcome.Accepted());
        });
        fakeAndroidPushChannel.setSendHandler(msg -> {
            totalSent.incrementAndGet();
            assertThat(seenNotifs.add(msg.notificationId())).as("duplicate android send").isTrue();
            return CompletableFuture.completedFuture(new PushOutcome.Accepted());
        });

        PushDispatcher workerA = newDispatcher(workerProperties);
        PushDispatcher workerB = newDispatcher(workerProperties);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                while (workerA.runOnce() > 0) {
                    // drain A
                }
            });
            Future<?> f2 = pool.submit(() -> {
                while (workerB.runOnce() > 0) {
                    // drain B
                }
            });
            f1.get(60, TimeUnit.SECONDS);
            f2.get(60, TimeUnit.SECONDS);
        } finally {
            workerA.shutdown();
            workerB.shutdown();
            pool.shutdownNow();
        }

        assertThat(totalSent.get()).isEqualTo(totalJobs);
        assertThat(seenNotifs).hasSize(totalJobs);
        Integer acceptedCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.push_job WHERE status = 'ACCEPTED'", Integer.class);
        assertThat(acceptedCount).isEqualTo(totalJobs);
    }

    @Test
    void lateResponseAfterLeaseReclaimCannotOverwriteResultOrInvalidateToken() throws Exception {
        TestStudent student = createStudent("push-cc-lease");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        Instant now = mutableClock.instant();
        UUID regId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID jobId = createJob(student.id(), regId, "ANDROID", now);

        CountDownLatch workerAInSend = new CountDownLatch(1);
        CompletableFuture<PushOutcome> workerAOutcome = new CompletableFuture<>();
        AtomicInteger calls = new AtomicInteger();

        fakeAndroidPushChannel.setSendHandler(msg -> {
            if (calls.incrementAndGet() == 1) {
                workerAInSend.countDown();
                return workerAOutcome;
            }
            return CompletableFuture.completedFuture(new PushOutcome.Accepted());
        });

        PushDispatcher workerA = newDispatcher(workerProperties);
        PushDispatcher workerB = newDispatcher(workerProperties);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> fA = pool.submit(workerA::runOnce);
            assertThat(workerAInSend.await(10, TimeUnit.SECONDS)).isTrue();

            // Push clock past lease_until (30s) and next_attempt_at (15s) -> Worker B reclaims and succeeds
            mutableClock.advance(Duration.ofSeconds(31));
            assertThat(workerB.runOnce()).isEqualTo(1);
            assertThat(PushJobTestSupport.findById(jdbc, jobId).orElseThrow().status()).isEqualTo("ACCEPTED");

            // Worker A now gets a late TokenInvalid response -> must NOT overwrite ACCEPTED and must NOT invalidate device!
            workerAOutcome.complete(new PushOutcome.TokenInvalid());
            fA.get(10, TimeUnit.SECONDS);

            PushJobRow finalRow = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
            assertThat(finalRow.status()).isEqualTo("ACCEPTED");
            assertThat(finalRow.finalReason()).isNull();
            assertThat(PushDeviceTestSupport.findById(jdbc, regId).orElseThrow().active()).isTrue();
        } finally {
            workerA.shutdown();
            workerB.shutdown();
            pool.shutdownNow();
        }
    }

    @Test
    void releasingOnePermitFrom64InFlightClaimsNextJobWithoutWaitingPollDelay() throws Exception {
        TestStudent student = createStudent("push-cc-64");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        Instant now = mutableClock.instant();
        UUID regId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);

        int total = 65;
        List<NewPushJob> jobs = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            UUID notifId = PushJobTestSupport.insertSystemNotification(
                    jdbc, student.id(), "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề " + i), now);
            jobs.add(new NewPushJob(
                    Ids.newId(), notifId, student.id(), null, regId, 1, PushChannel.Platform.ANDROID,
                    now, now.plus(Duration.ofHours(1)), now));
        }
        pushJobStore.insertBatch(jobs);

        CountDownLatch all64InFlight = new CountDownLatch(64);
        CountDownLatch job65Started = new CountDownLatch(1);
        List<CompletableFuture<PushOutcome>> first64Futures =
                java.util.Collections.synchronizedList(new ArrayList<>(64));
        AtomicInteger seq = new AtomicInteger();

        fakeAndroidPushChannel.setSendHandler(msg -> {
            int idx = seq.incrementAndGet();
            if (idx <= 64) {
                CompletableFuture<PushOutcome> f = new CompletableFuture<>();
                first64Futures.add(f);
                all64InFlight.countDown();
                return f;
            }
            job65Started.countDown();
            return CompletableFuture.completedFuture(new PushOutcome.Accepted());
        });

        // Use a long pollDelay (10s) so sleeping pollDelay would clearly fail the < 2s assertion
        PushWorkerProperties longPollProps = new PushWorkerProperties(
                true,
                Duration.ofSeconds(10),
                64,
                Duration.ofSeconds(30),
                Duration.ofSeconds(15),
                Duration.ofSeconds(5),
                Duration.ofSeconds(10),
                Duration.ofHours(1));
        PushDispatcher dispatcher = newDispatcher(longPollProps);
        PushWorker worker = new PushWorker(dispatcher, longPollProps);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> workerFuture = pool.submit(worker::poll);
            assertThat(all64InFlight.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(job65Started.getCount()).isEqualTo(1);

            long releaseStart = System.nanoTime();
            first64Futures.getFirst().complete(new PushOutcome.Accepted());
            boolean startedFast = job65Started.await(1900, TimeUnit.MILLISECONDS);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - releaseStart);

            assertThat(startedFast)
                    .as("job 65 must start without waiting poll-delay (elapsed=%dms)", elapsedMs)
                    .isTrue();
            assertThat(elapsedMs).isLessThan(2000L);

            for (int i = 1; i < first64Futures.size(); i++) {
                first64Futures.get(i).complete(new PushOutcome.Accepted());
            }
            workerFuture.get(15, TimeUnit.SECONDS);

            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                Integer accepted = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM notification.push_job WHERE status = 'ACCEPTED'", Integer.class);
                assertThat(accepted).isEqualTo(total);
            });
        } finally {
            dispatcher.shutdown();
            pool.shutdownNow();
        }
    }

    @Test
    void newSessionPutBetweenStep3CommitAndInvalidateIfSessionEndedPreservesNewRegistration() throws Exception {
        TestStudent student = createStudent("push-cc-put-clean");
        Instant now = mutableClock.instant();
        UUID installationId = UUID.randomUUID();
        String token = PushDeviceTestSupport.mockToken();
        UUID regId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, installationId, student.id(), "dead-sid-" + UUID.randomUUID(), "ANDROID",
                token, null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID jobId = createJob(student.id(), regId, "ANDROID", now);

        CountDownLatch beforeCleanup = new CountDownLatch(1);
        CountDownLatch releaseCleanup = new CountDownLatch(1);
        doAnswer(inv -> {
                    beforeCleanup.countDown();
                    assertThat(releaseCleanup.await(10, TimeUnit.SECONDS)).isTrue();
                    return inv.callRealMethod();
                })
                .when(pushDeviceDirectory)
                .invalidateIfSessionEnded(anyCollection());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> f = pool.submit(pushDispatcher::runOnce);
            assertThat(beforeCleanup.await(10, TimeUnit.SECONDS)).isTrue();

            // Commit PUT with a brand-new live session for the same installation before cleanup runs
            String newSid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
            mockMvc.perform(put("/api/v1/me/push-devices/{id}", installationId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", token, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), newSid)))
                    .andExpect(status().isOk());

            releaseCleanup.countDown();
            f.get(10, TimeUnit.SECONDS);

            assertThat(PushJobTestSupport.findById(jdbc, jobId).orElseThrow().finalReason())
                    .isEqualTo("SESSION_ENDED");
            DeviceRow deviceAfter = PushDeviceTestSupport.findById(jdbc, regId).orElseThrow();
            assertThat(deviceAfter.active()).isTrue();
            assertThat(deviceAfter.registrationVersion()).isEqualTo(2);
            assertThat(deviceAfter.sessionId()).isEqualTo(newSid);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void pausedAfterClaimBeforeResolveObservesOwnerTakeoverAndAccountLockWithZeroSends() throws Exception {
        TestStudent userA = createStudent("push-cc-pa-a");
        TestStudent userB = createStudent("push-cc-pa-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());
        Instant now = mutableClock.instant();

        // Case 1: User B takes over installation with same token while dispatcher is paused after claim
        UUID inst1 = UUID.randomUUID();
        String token1 = PushDeviceTestSupport.mockToken();
        UUID reg1 = PushDeviceTestSupport.insertDeviceRow(
                jdbc, inst1, userA.id(), sidA, "ANDROID", token1, null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID job1 = createJob(userA.id(), reg1, "ANDROID", now);

        CountDownLatch paused1 = new CountDownLatch(1);
        CountDownLatch release1 = new CountDownLatch(1);
        doAnswer(inv -> {
                    paused1.countDown();
                    assertThat(release1.await(10, TimeUnit.SECONDS)).isTrue();
                    return inv.callRealMethod();
                })
                .when(contentPort)
                .find(anyCollection());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> f1 = pool.submit(pushDispatcher::runOnce);
            assertThat(paused1.await(10, TimeUnit.SECONDS)).isTrue();

            mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", token1, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                    .andExpect(status().isOk());

            release1.countDown();
            f1.get(10, TimeUnit.SECONDS);

            assertThat(fakeAndroidPushChannel.receivedCount()).isZero();
            PushJobRow r1 = PushJobTestSupport.findById(jdbc, job1).orElseThrow();
            assertThat(r1.status()).isEqualTo("FAILED");
            assertThat(r1.finalReason()).isEqualTo("REGISTRATION_CHANGED");
            assertThat(r1.attempts()).isZero();
            DeviceRow bDevice = PushDeviceTestSupport.findByInstallationId(jdbc, inst1).orElseThrow();
            assertThat(bDevice.active()).isTrue();
            assertThat(bDevice.userId()).isEqualTo(userB.id());

            // Case 2: Lock account A while dispatcher is paused after claim -> ACCOUNT_INACTIVE, 0 sends
            reset(contentPort);
            UUID inst2 = UUID.randomUUID();
            UUID reg2 = PushDeviceTestSupport.insertDeviceRow(
                    jdbc, inst2, userA.id(), sidA, "ANDROID", PushDeviceTestSupport.mockToken(),
                    null, "vi", "1.0.1", 1, 1L, true, null, now);
            UUID job2 = createJob(userA.id(), reg2, "ANDROID", now);

            CountDownLatch paused2 = new CountDownLatch(1);
            CountDownLatch release2 = new CountDownLatch(1);
            doAnswer(inv -> {
                        paused2.countDown();
                        assertThat(release2.await(10, TimeUnit.SECONDS)).isTrue();
                        return inv.callRealMethod();
                    })
                    .when(contentPort)
                    .find(anyCollection());

            Future<Integer> f2 = pool.submit(pushDispatcher::runOnce);
            assertThat(paused2.await(10, TimeUnit.SECONDS)).isTrue();

            jdbc.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", userA.id());
            release2.countDown();
            f2.get(10, TimeUnit.SECONDS);

            assertThat(fakeAndroidPushChannel.receivedCount()).isZero();
            PushJobRow r2 = PushJobTestSupport.findById(jdbc, job2).orElseThrow();
            assertThat(r2.status()).isEqualTo("FAILED");
            assertThat(r2.finalReason()).isEqualTo("ACCOUNT_INACTIVE");
            assertThat(r2.attempts()).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentPutWaitsForWorkerResolveForShareLockUntilCommitAndAuthorizedSendProceeds() throws Exception {
        TestStudent userA = createStudent("push-cc-share-a");
        TestStudent userB = createStudent("push-cc-share-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());
        Instant now = mutableClock.instant();

        UUID inst = UUID.randomUUID();
        String token = PushDeviceTestSupport.mockToken();
        UUID regId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, inst, userA.id(), sidA, "ANDROID", token, null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID jobId = createJob(userA.id(), regId, "ANDROID", now);

        CountDownLatch workerHoldingShare = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        AtomicReference<Integer> workerPid = new AtomicReference<>();
        AtomicReference<Integer> putPid = new AtomicReference<>();
        CountDownLatch putEnteredLock = new CountDownLatch(1);

        doAnswer(inv -> {
                    Object res = inv.callRealMethod();
                    workerPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                    workerHoldingShare.countDown();
                    assertThat(releaseWorker.await(10, TimeUnit.SECONDS)).isTrue();
                    return res;
                })
                .when(pushDeviceDirectory)
                .resolveForSend(anyCollection());

        doAnswer(inv -> {
                    putPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                    putEnteredLock.countDown();
                    return inv.callRealMethod();
                })
                .when(pushDeviceLocks)
                .lockPutGlobal();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> workerFuture = pool.submit(pushDispatcher::runOnce);
            assertThat(workerHoldingShare.await(10, TimeUnit.SECONDS)).isTrue();

            Future<MvcResult> putFuture = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", token, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                    .andReturn());

            assertThat(putEnteredLock.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(PushDeviceTestSupport.awaitLockWait(
                            jdbc, putPid.get(), workerPid.get(), Duration.ofSeconds(5)))
                    .as("PUT must block on worker FOR SHARE row lock until commit")
                    .isTrue();
            assertThat(putFuture.isDone()).isFalse();

            releaseWorker.countDown();
            workerFuture.get(10, TimeUnit.SECONDS);
            assertThat(putFuture.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);

            // Already-authorized send proceeded cleanly, and B now owns the installation at v2
            PushJobRow jobRow = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
            assertThat(jobRow.status()).isEqualTo("ACCEPTED");
            assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
            DeviceRow deviceAfter = PushDeviceTestSupport.findByInstallationId(jdbc, inst).orElseThrow();
            assertThat(deviceAfter.userId()).isEqualTo(userB.id());
            assertThat(deviceAfter.registrationVersion()).isEqualTo(2);
            assertThat(deviceAfter.active()).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    private PushDispatcher newDispatcher(PushWorkerProperties props) {
        return new PushDispatcher(
                pushJobStore,
                pushDeviceDirectory,
                contentPort,
                channelRegistry,
                pushMetrics,
                props,
                transactionManager,
                mutableClock);
    }

    private TestStudent createStudent(String prefix) {
        TestStudent student = PushDeviceTestSupport.createStudentInDb(jdbc, prefix, "vi");
        createdUserIds.add(student.id());
        return student;
    }

    private UUID createJob(UUID userId, UUID regId, String platform, Instant now) throws Exception {
        UUID notifId = PushJobTestSupport.insertSystemNotification(
                jdbc, userId, "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề đồng thời"), now);
        return PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, userId, null, regId, 1, platform, now, now.plus(Duration.ofHours(1)), now);
    }
}
