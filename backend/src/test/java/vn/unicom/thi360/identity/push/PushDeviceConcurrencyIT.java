package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Array;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.push.application.PushDeviceService;
import vn.unicom.thi360.identity.push.domain.PushDeviceInactiveReason;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceLocks;
import vn.unicom.thi360.identity.spi.Delivery;
import vn.unicom.thi360.identity.spi.Delivery.UndeliverableReason;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.identity.spi.RegistrationRef;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(PushDeviceConcurrencyIT.ClockConfig.class)
class PushDeviceConcurrencyIT extends AbstractIntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        FreezableBaseClock freezableBaseClock() {
            return new FreezableBaseClock();
        }

        @Bean
        @Primary
        MutableClock testMutableClock(FreezableBaseClock base) {
            return new MutableClock(base);
        }
    }

    static final class FreezableBaseClock extends Clock {
        private final AtomicReference<Instant> frozenAt = new AtomicReference<>();

        void freeze(Instant at) {
            frozenAt.set(at);
        }

        void unfreeze() {
            frozenAt.set(null);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            Instant frozen = frozenAt.get();
            return frozen != null ? frozen : Instant.now();
        }
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private SessionStore sessionStore;
    @Autowired private PushDeviceDirectory pushDeviceDirectory;
    @Autowired private PushDeviceService pushDeviceService;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private FreezableBaseClock freezableBaseClock;

    @MockitoSpyBean private PushDeviceLocks pushDeviceLocks;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        reset(pushDeviceLocks);
        freezableBaseClock.unfreeze();
        mutableClock.reset();
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void concurrentSameTokenFromTwoUsersSerializedCleanlyRepeated20Times() throws Exception {
        TestStudent userA = createStudent("push-cc-same-a");
        TestStudent userB = createStudent("push-cc-same-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int iter = 0; iter < 20; iter++) {
                UUID i1 = UUID.randomUUID();
                UUID i2 = UUID.randomUUID();
                String tokenX = PushDeviceTestSupport.mockToken();
                CyclicBarrier barrier = new CyclicBarrier(2);
                reset(pushDeviceLocks);
                doAnswer(inv -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return inv.callRealMethod();
                }).when(pushDeviceLocks).lockPutGlobal();

                Future<Integer> f1 = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                                .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                        .andReturn().getResponse().getStatus());
                Future<Integer> f2 = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                                .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                        .andReturn().getResponse().getStatus());

                assertThat(f1.get(10, TimeUnit.SECONDS)).isEqualTo(200);
                assertThat(f2.get(10, TimeUnit.SECONDS)).isEqualTo(200);

                DeviceRow r1 = PushDeviceTestSupport.findByInstallationId(jdbc, i1).orElseThrow();
                DeviceRow r2 = PushDeviceTestSupport.findByInstallationId(jdbc, i2).orElseThrow();
                assertThat(List.of(r1, r2).stream().filter(DeviceRow::active).count()).isEqualTo(1);
                DeviceRow inactive = r1.active() ? r2 : r1;
                assertThat(inactive.inactiveReason()).isEqualTo("TOKEN_MOVED");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void staleFirstPutOlderThan10sRejectedWhileFreshReinstallAndExact10sAndReplaySucceed() throws Exception {
        TestStudent userA = createStudent("push-cc-p16-a");
        TestStudent userB = createStudent("push-cc-p16-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());

        // 1. First PUT of old installation I1 (no row yet) held before global lock > 10s while I2 takes X
        UUID i1 = UUID.randomUUID();
        UUID i2 = UUID.randomUUID();
        String tokenX = PushDeviceTestSupport.mockToken();

        CountDownLatch i1BeforeLock = new CountDownLatch(1);
        CountDownLatch releaseI1 = new CountDownLatch(1);
        AtomicBoolean pausedI1 = new AtomicBoolean(false);
        doAnswer(inv -> {
            if (pausedI1.compareAndSet(false, true)) {
                i1BeforeLock.countDown();
                assertThat(releaseI1.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return inv.callRealMethod();
        }).when(pushDeviceLocks).lockPutGlobal();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<MvcResult> f1 = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andReturn());

            assertThat(i1BeforeLock.await(10, TimeUnit.SECONDS)).isTrue();
            mutableClock.advance(Duration.ofSeconds(11));

            // I2 commits X while I1 is held
            mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.registrationVersion").value(1));

            releaseI1.countDown();
            MvcResult res1 = f1.get(10, TimeUnit.SECONDS);
            assertThat(res1.getResponse().getStatus()).isEqualTo(409);
            assertThat(objectMapper.readTree(res1.getResponse().getContentAsString()).path("code").asText())
                    .isEqualTo("PUSH_DEVICE_STALE");
            assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, i1)).isEmpty();
            assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, i2).orElseThrow().active()).isTrue();
            assertThat(pushDeviceDirectory.activeTargets(List.of(userA.id()))).isEmpty();
        } finally {
            releaseI1.countDown();
            pool.shutdownNow();
        }

        // 2. Replay exempt from P-16 (> 10s still returns 200 v1 without touching timestamps)
        reset(pushDeviceLocks);
        DeviceRow i2BeforeReplay = PushDeviceTestSupport.findByInstallationId(jdbc, i2).orElseThrow();
        CountDownLatch replayBeforeLock = new CountDownLatch(1);
        CountDownLatch releaseReplay = new CountDownLatch(1);
        AtomicBoolean pausedReplay = new AtomicBoolean(false);
        doAnswer(inv -> {
            if (pausedReplay.compareAndSet(false, true)) {
                replayBeforeLock.countDown();
                assertThat(releaseReplay.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return inv.callRealMethod();
        }).when(pushDeviceLocks).lockPutGlobal();

        ExecutorService pool2 = Executors.newSingleThreadExecutor();
        try {
            Future<MvcResult> replayFuture = pool2.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                    .andReturn());

            assertThat(replayBeforeLock.await(10, TimeUnit.SECONDS)).isTrue();
            mutableClock.advance(Duration.ofSeconds(15));
            releaseReplay.countDown();

            MvcResult replayRes = replayFuture.get(10, TimeUnit.SECONDS);
            assertThat(replayRes.getResponse().getStatus()).isEqualTo(200);
            assertThat(objectMapper.readTree(replayRes.getResponse().getContentAsString())
                    .path("registrationVersion").asInt()).isEqualTo(1);
            DeviceRow i2AfterReplay = PushDeviceTestSupport.findByInstallationId(jdbc, i2).orElseThrow();
            assertThat(i2AfterReplay.updatedAt()).isEqualTo(i2BeforeReplay.updatedAt());
            assertThat(i2AfterReplay.lastSeenAt()).isEqualTo(i2BeforeReplay.lastSeenAt());
        } finally {
            releaseReplay.countDown();
            pool2.shutdownNow();
        }

        // 3. Exact 10s boundary still succeeds; DELETE held > 10s still deactivates (DT 9)
        reset(pushDeviceLocks);
        freezableBaseClock.freeze(Instant.parse("2026-12-13T12:00:00Z"));
        mutableClock.reset();
        UUID iBoundary = UUID.randomUUID();
        String tokenBoundary = PushDeviceTestSupport.mockToken();
        CountDownLatch boundBeforeLock = new CountDownLatch(1);
        CountDownLatch releaseBound = new CountDownLatch(1);
        AtomicBoolean pausedBound = new AtomicBoolean(false);
        doAnswer(inv -> {
            if (pausedBound.compareAndSet(false, true)) {
                boundBeforeLock.countDown();
                assertThat(releaseBound.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return inv.callRealMethod();
        }).when(pushDeviceLocks).lockPutGlobal();

        ExecutorService pool3 = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> boundFuture = pool3.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", iBoundary)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenBoundary, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andReturn().getResponse().getStatus());
            assertThat(boundBeforeLock.await(10, TimeUnit.SECONDS)).isTrue();
            mutableClock.advance(Duration.ofSeconds(10));
            releaseBound.countDown();
            assertThat(boundFuture.get(10, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            releaseBound.countDown();
            pool3.shutdownNow();
        }

        // DELETE held > 10s before user lock still deactivates
        reset(pushDeviceLocks);
        CountDownLatch delBeforeLock = new CountDownLatch(1);
        CountDownLatch releaseDel = new CountDownLatch(1);
        AtomicBoolean pausedDel = new AtomicBoolean(false);
        doAnswer(inv -> {
            if (pausedDel.compareAndSet(false, true)) {
                delBeforeLock.countDown();
                assertThat(releaseDel.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return inv.callRealMethod();
        }).when(pushDeviceLocks).lockUser(userA.id());

        ExecutorService pool4 = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> delFuture = pool4.submit(() -> mockMvc.perform(delete("/api/v1/me/push-devices/{id}", iBoundary)
                            .param("registrationVersion", "1")
                            .param("sequence", "2")
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andReturn().getResponse().getStatus());
            assertThat(delBeforeLock.await(10, TimeUnit.SECONDS)).isTrue();
            mutableClock.advance(Duration.ofSeconds(25));
            releaseDel.countDown();
            assertThat(delFuture.get(10, TimeUnit.SECONDS)).isEqualTo(204);
            assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, iBoundary).orElseThrow().active()).isFalse();
        } finally {
            releaseDel.countDown();
            pool4.shutdownNow();
        }
    }

    @Test
    void lockWaitTimeCountsToward10sAgeVerifiedViaPgBlockingPids() throws Exception {
        TestStudent userA = createStudent("push-cc-wait-a");
        TestStudent userB = createStudent("push-cc-wait-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());

        UUID i1 = UUID.randomUUID();
        UUID i2 = UUID.randomUUID();
        String tokenX = PushDeviceTestSupport.mockToken();

        CountDownLatch i2ReadyBeforeCommit = new CountDownLatch(1);
        CountDownLatch releaseI2Commit = new CountDownLatch(1);
        AtomicInteger i2BackendPid = new AtomicInteger(-1);
        AtomicBoolean hookedI2 = new AtomicBoolean(false);

        doAnswer(inv -> {
            inv.callRealMethod();
            if (hookedI2.compareAndSet(false, true)) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void beforeCommit(boolean readOnly) {
                        Integer pid = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                        i2BackendPid.set(pid == null ? -1 : pid);
                        i2ReadyBeforeCommit.countDown();
                        try {
                            assertThat(releaseI2Commit.await(10, TimeUnit.SECONDS)).isTrue();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(ex);
                        }
                    }
                });
            }
            return null;
        }).when(pushDeviceLocks).lockPutGlobal();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> f2 = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                    .andReturn().getResponse().getStatus());

            assertThat(i2ReadyBeforeCommit.await(10, TimeUnit.SECONDS)).isTrue();
            int holderPid = i2BackendPid.get();
            assertThat(holderPid).isPositive();

            // I1 passes PushRequestReceivedFilter while age < 10s, then blocks on global advisory lock held by I2
            Future<MvcResult> f1 = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andReturn());

            // Confirm via pg_blocking_pids that a backend is actively blocked by I2's backend PID
            boolean observedBlocked = false;
            long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadlineNanos) {
                List<List<Integer>> blockers = jdbc.query(
                        """
                        SELECT pg_blocking_pids(pid)
                        FROM pg_stat_activity
                        WHERE pid <> ?
                          AND cardinality(pg_blocking_pids(pid)) > 0
                        """,
                        (rs, rowNum) -> {
                            Array arr = rs.getArray(1);
                            if (arr == null) {
                                return List.of();
                            }
                            Integer[] ints = (Integer[]) arr.getArray();
                            return Arrays.asList(ints);
                        },
                        holderPid);
                if (blockers.stream().anyMatch(list -> list.contains(holderPid))) {
                    observedBlocked = true;
                    break;
                }
                Thread.sleep(25);
            }
            assertThat(observedBlocked).as("pg_blocking_pids của backend I1 phải chứa backend I2").isTrue();

            // Advance clock past 10s while I1 is waiting on the lock, then let I2 commit
            mutableClock.advance(Duration.ofSeconds(11));
            releaseI2Commit.countDown();

            assertThat(f2.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            MvcResult res1 = f1.get(10, TimeUnit.SECONDS);
            assertThat(res1.getResponse().getStatus()).isEqualTo(409);
            assertThat(objectMapper.readTree(res1.getResponse().getContentAsString()).path("code").asText())
                    .isEqualTo("PUSH_DEVICE_STALE");
            assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, i1)).isEmpty();
            assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, i2).orElseThrow().active()).isTrue();
        } finally {
            releaseI2Commit.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void crossSwapSameInstallationRaceAndWorkerForShareHaveNoDeadlock() throws Exception {
        TestStudent userA = createStudent("push-cc-swap-a");
        TestStudent userB = createStudent("push-cc-swap-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());

        // 1. Cross-swap: A(I1, X) requests Y while B(I2, Y) requests X
        UUID i1 = UUID.randomUUID();
        UUID i2 = UUID.randomUUID();
        String tokenX = PushDeviceTestSupport.mockToken();
        String tokenY = PushDeviceTestSupport.mockToken();

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenY, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                .andExpect(status().isOk());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CyclicBarrier swapBarrier = new CyclicBarrier(2);
            doAnswer(inv -> {
                swapBarrier.await(10, TimeUnit.SECONDS);
                return inv.callRealMethod();
            }).when(pushDeviceLocks).lockPutGlobal();

            Future<Integer> swapA = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", tokenY, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andReturn().getResponse().getStatus());
            Future<Integer> swapB = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                    .andReturn().getResponse().getStatus());

            assertThat(swapA.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(swapB.get(10, TimeUnit.SECONDS)).isEqualTo(200);

            DeviceRow r1 = PushDeviceTestSupport.findByInstallationId(jdbc, i1).orElseThrow();
            DeviceRow r2 = PushDeviceTestSupport.findByInstallationId(jdbc, i2).orElseThrow();
            assertThat(r1.active()).isTrue();
            assertThat(r1.token()).isEqualTo(tokenY);
            assertThat(r1.registrationVersion()).isEqualTo(2);
            assertThat(r2.active()).isTrue();
            assertThat(r2.token()).isEqualTo(tokenX);
            assertThat(r2.registrationVersion()).isEqualTo(2);

            // 2. Two concurrent PUTs on the same brand-new installation -> 1 row
            reset(pushDeviceLocks);
            UUID iNew = UUID.randomUUID();
            String tokenNew = PushDeviceTestSupport.mockToken();
            CyclicBarrier newBarrier = new CyclicBarrier(2);
            doAnswer(inv -> {
                newBarrier.await(10, TimeUnit.SECONDS);
                return inv.callRealMethod();
            }).when(pushDeviceLocks).lockPutGlobal();

            Future<Integer> new1 = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", iNew)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenNew, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andReturn().getResponse().getStatus());
            Future<Integer> new2 = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", iNew)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenNew, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andReturn().getResponse().getStatus());

            assertThat(new1.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(new2.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            Integer countNew = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM identity.push_device WHERE installation_id = ?", Integer.class, iNew);
            assertThat(countNew).isEqualTo(1);

            // 3. Token move while worker resolveForSend holds FOR SHARE on both I1 and I2
            reset(pushDeviceLocks);
            CountDownLatch workerHoldingShare = new CountDownLatch(1);
            CountDownLatch releaseWorker = new CountDownLatch(1);
            RegistrationRef ref1 = new RegistrationRef(r1.id(), r1.registrationVersion());
            RegistrationRef ref2 = new RegistrationRef(r2.id(), r2.registrationVersion());

            Future<Map<RegistrationRef, Delivery>> workerFuture = pool.submit(() -> {
                TransactionTemplate tx = new TransactionTemplate(transactionManager);
                return tx.execute(status -> {
                    Map<RegistrationRef, Delivery> map = pushDeviceDirectory.resolveForSend(List.of(ref1, ref2));
                    workerHoldingShare.countDown();
                    try {
                        assertThat(releaseWorker.await(10, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(ex);
                    }
                    return map;
                });
            });

            assertThat(workerHoldingShare.await(10, TimeUnit.SECONDS)).isTrue();

            // I2 (holding X) requests Y (held by I1) while worker holds FOR SHARE on both rows
            Future<Integer> movePut = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 3L, "ANDROID", tokenY, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                    .andReturn().getResponse().getStatus());

            Thread.sleep(150);
            releaseWorker.countDown();

            assertThat(workerFuture.get(10, TimeUnit.SECONDS)).containsKeys(ref1, ref2);
            assertThat(movePut.get(10, TimeUnit.SECONDS)).isEqualTo(200);

            Map<RegistrationRef, Delivery> afterMove = pushDeviceDirectory.resolveForSend(List.of(ref1));
            assertThat(afterMove.get(ref1))
                    .isEqualTo(new Delivery.Undeliverable(UndeliverableReason.REGISTRATION_INACTIVE));
            assertThat(PushDeviceTestSupport.findById(jdbc, r1.id()).orElseThrow().inactiveReason())
                    .isEqualTo("TOKEN_MOVED");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void tokenMovedInvariant2x2MatrixAndRecoveryAndLatePutFromPreviousOwner() throws Exception {
        // 2x2 matrix: (deleteCommitted = false | true) x (i2LoggedOut = false | true)
        for (boolean deleteCommitted : List.of(false, true)) {
            for (boolean i2LoggedOut : List.of(false, true)) {
                verifyTokenMovedCell(deleteCommitted, i2LoggedOut);
            }
        }

        // Contrast without transfer to I2 (DELETE committed -> PUT(7, X) reactivates I1)
        reset(pushDeviceLocks);
        TestStudent userA = createStudent("push-cc-ct");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        UUID i1 = UUID.randomUUID();
        String tokenX = PushDeviceTestSupport.mockToken();
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 5L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/me/push-devices/{id}", i1)
                        .param("registrationVersion", "1")
                        .param("sequence", "6")
                        .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                .andExpect(status().isNoContent());
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 7L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        // AC-8(e): A's delayed PUT(seq 5) arrives after B logged in on same installation with PUT(seq 6) -> 409
        TestStudent userB = createStudent("push-cc-8eb");
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());
        UUID sharedInst = UUID.randomUUID();
        String tokenA = PushDeviceTestSupport.mockToken();
        String tokenB = PushDeviceTestSupport.mockToken();

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", sharedInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 6L, "ANDROID", tokenB, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(1));

        // Delayed PUT from A (session A still live!) with older sequence 5 -> 409 PUSH_DEVICE_STALE
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", sharedInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 5L, "ANDROID", tokenA, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PUSH_DEVICE_STALE"));

        DeviceRow rowShared = PushDeviceTestSupport.findByInstallationId(jdbc, sharedInst).orElseThrow();
        assertThat(rowShared.userId()).isEqualTo(userB.id());
        assertThat(rowShared.token()).isEqualTo(tokenB);
        assertThat(pushDeviceDirectory.resolveForSend(List.of(new RegistrationRef(rowShared.id(), 1)))
                .get(new RegistrationRef(rowShared.id(), 1)))
                .isEqualTo(new Delivery.Deliverable(tokenB, Delivery.Platform.ANDROID, null, "vi"));
    }

    private void verifyTokenMovedCell(boolean deleteCommitted, boolean i2LoggedOut) throws Exception {
        reset(pushDeviceLocks);
        TestStudent userA = createStudent("push-cc-m-a");
        TestStudent userB = createStudent("push-cc-m-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());

        UUID i1 = UUID.randomUUID();
        UUID i2 = UUID.randomUUID();
        String tokenX = PushDeviceTestSupport.mockToken();
        String tokenY = PushDeviceTestSupport.mockToken();

        // I1 of A holds X (v1, seq 5)
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 5L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                .andExpect(status().isOk());

        if (deleteCommitted) {
            mockMvc.perform(delete("/api/v1/me/push-devices/{id}", i1)
                            .param("registrationVersion", "1")
                            .param("sequence", "6")
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andExpect(status().isNoContent());
        }

        // Hold I1's PUT(7, X) before global lock (within 10s so age is NOT the rejection reason)
        CountDownLatch i1Paused = new CountDownLatch(1);
        CountDownLatch releaseI1 = new CountDownLatch(1);
        AtomicBoolean pausedOnce = new AtomicBoolean(false);
        doAnswer(inv -> {
            if (pausedOnce.compareAndSet(false, true)) {
                i1Paused.countDown();
                assertThat(releaseI1.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return inv.callRealMethod();
        }).when(pushDeviceLocks).lockPutGlobal();

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<MvcResult> i1Put7 = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 7L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andReturn());

            assertThat(i1Paused.await(10, TimeUnit.SECONDS)).isTrue();

            // I2 of B takes X -> I1 becomes TOKEN_MOVED in both branches
            mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                    .andExpect(status().isOk());

            if (i2LoggedOut) {
                mockMvc.perform(delete("/api/v1/me/push-devices/{id}", i2)
                                .param("registrationVersion", "1")
                                .param("sequence", "2")
                                .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                        .andExpect(status().isNoContent());
            }

            DeviceRow i2BeforeRelease = PushDeviceTestSupport.findByInstallationId(jdbc, i2).orElseThrow();
            releaseI1.countDown();

            MvcResult res = i1Put7.get(10, TimeUnit.SECONDS);
            assertThat(res.getResponse().getStatus()).isEqualTo(409);
            assertThat(objectMapper.readTree(res.getResponse().getContentAsString()).path("code").asText())
                    .isEqualTo("PUSH_DEVICE_STALE");

            DeviceRow i1After = PushDeviceTestSupport.findByInstallationId(jdbc, i1).orElseThrow();
            assertThat(i1After.active()).isFalse();
            assertThat(i1After.inactiveReason()).isEqualTo("TOKEN_MOVED");

            DeviceRow i2After = PushDeviceTestSupport.findByInstallationId(jdbc, i2).orElseThrow();
            assertThat(i2After.active()).isEqualTo(i2BeforeRelease.active());
            assertThat(i2After.inactiveReason()).isEqualTo(i2BeforeRelease.inactiveReason());
            assertThat(pushDeviceDirectory.activeTargets(List.of(userA.id()))).isEmpty();

            // Logout and account lock do NOT overwrite TOKEN_MOVED marker on inactive row
            pushDeviceService.invalidateBySession(userA.id(), sidA);
            new TransactionTemplate(transactionManager).executeWithoutResult(st ->
                    pushDeviceService.invalidateAllForUser(userA.id(), PushDeviceInactiveReason.ACCOUNT_LOCKED));
            assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, i1).orElseThrow().inactiveReason())
                    .isEqualTo("TOKEN_MOVED");

            // I1 can register a DIFFERENT token Y afterwards -> 200
            mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 8L, "ANDROID", tokenY, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.registrationVersion").value(2));
        } finally {
            releaseI1.countDown();
            pool.shutdownNow();
        }
    }

    private TestStudent createStudent(String prefix) {
        TestStudent s = PushDeviceTestSupport.createStudentInDb(jdbc, prefix);
        createdUserIds.add(s.id());
        return s;
    }
}
