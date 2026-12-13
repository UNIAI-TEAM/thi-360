package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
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
import javax.sql.DataSource;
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
    @Autowired private DataSource dataSource;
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
                ThreadLocal<UUID> currentInstall = new ThreadLocal<>();
                List<UUID> lockOrder = Collections.synchronizedList(new ArrayList<>());
                reset(pushDeviceLocks);
                doAnswer(inv -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    inv.callRealMethod();
                    lockOrder.add(currentInstall.get());
                    return null;
                }).when(pushDeviceLocks).lockPutGlobal();

                Future<Integer> f1 = pool.submit(() -> {
                    currentInstall.set(i1);
                    try {
                        return mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(PushDeviceTestSupport.putBody(
                                                objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                                        .with(PushDeviceTestSupport.asMobileStudent(
                                                userA.id(), userA.username(), sidA)))
                                .andReturn().getResponse().getStatus();
                    } finally {
                        currentInstall.remove();
                    }
                });
                Future<Integer> f2 = pool.submit(() -> {
                    currentInstall.set(i2);
                    try {
                        return mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(PushDeviceTestSupport.putBody(
                                                objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                                        .with(PushDeviceTestSupport.asMobileStudent(
                                                userB.id(), userB.username(), sidB)))
                                .andReturn().getResponse().getStatus();
                    } finally {
                        currentInstall.remove();
                    }
                });

                assertThat(f1.get(10, TimeUnit.SECONDS)).isEqualTo(200);
                assertThat(f2.get(10, TimeUnit.SECONDS)).isEqualTo(200);

                assertThat(lockOrder).hasSize(2);
                UUID firstInst = lockOrder.get(0);
                UUID secondInst = lockOrder.get(1);
                UUID expectedWinnerUser = secondInst.equals(i1) ? userA.id() : userB.id();

                DeviceRow firstRow = PushDeviceTestSupport.findByInstallationId(jdbc, firstInst).orElseThrow();
                DeviceRow secondRow = PushDeviceTestSupport.findByInstallationId(jdbc, secondInst).orElseThrow();
                assertThat(firstRow.active()).isFalse();
                assertThat(firstRow.inactiveReason()).isEqualTo("TOKEN_MOVED");
                assertThat(secondRow.active()).isTrue();
                assertThat(secondRow.inactiveReason()).isNull();
                assertThat(secondRow.userId()).isEqualTo(expectedWinnerUser);
                assertThat(secondRow.token()).isEqualTo(tokenX);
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
        CountDownLatch i1EnteringLock = new CountDownLatch(1);
        AtomicInteger i2BackendPid = new AtomicInteger(-1);
        AtomicInteger i1BackendPid = new AtomicInteger(-1);
        AtomicInteger lockCallSeq = new AtomicInteger(0);

        doAnswer(inv -> {
            int seq = lockCallSeq.incrementAndGet();
            if (seq == 1) {
                inv.callRealMethod();
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void beforeCommit(boolean readOnly) {
                        i2BackendPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                        i2ReadyBeforeCommit.countDown();
                        try {
                            assertThat(releaseI2Commit.await(10, TimeUnit.SECONDS)).isTrue();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(ex);
                        }
                    }
                });
                return null;
            }
            if (seq == 2) {
                i1BackendPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                i1EnteringLock.countDown();
            }
            return inv.callRealMethod();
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

            Future<MvcResult> f1 = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andReturn());

            assertThat(i1EnteringLock.await(10, TimeUnit.SECONDS)).isTrue();
            int waiterPid = i1BackendPid.get();
            assertThat(waiterPid).isPositive().isNotEqualTo(holderPid);

            boolean observedBlocked = PushDeviceTestSupport.awaitLockWait(
                    jdbc, waiterPid, holderPid, Duration.ofSeconds(10));
            assertThat(observedBlocked)
                    .as("backend I1 (pid=%s) phải đang chờ khoá do backend I2 (pid=%s) giữ", waiterPid, holderPid)
                    .isTrue();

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

            reset(pushDeviceLocks);
            CountDownLatch workerHoldingShare = new CountDownLatch(1);
            CountDownLatch releaseWorker = new CountDownLatch(1);
            CountDownLatch putAcquiredGlobal = new CountDownLatch(1);
            AtomicInteger workerPid = new AtomicInteger(-1);
            AtomicInteger putPid = new AtomicInteger(-1);
            RegistrationRef ref1 = new RegistrationRef(r1.id(), r1.registrationVersion());
            RegistrationRef ref2 = new RegistrationRef(r2.id(), r2.registrationVersion());

            doAnswer(inv -> {
                inv.callRealMethod();
                putPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                putAcquiredGlobal.countDown();
                return null;
            }).when(pushDeviceLocks).lockPutGlobal();

            Future<Map<RegistrationRef, Delivery>> workerFuture = pool.submit(() -> {
                TransactionTemplate tx = new TransactionTemplate(transactionManager);
                return tx.execute(status -> {
                    Map<RegistrationRef, Delivery> map = pushDeviceDirectory.resolveForSend(List.of(ref1, ref2));
                    workerPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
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
            assertThat(workerPid.get()).isPositive();

            Future<Integer> movePut = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 3L, "ANDROID", tokenY, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                    .andReturn().getResponse().getStatus());

            assertThat(putAcquiredGlobal.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(putPid.get()).isPositive().isNotEqualTo(workerPid.get());
            assertThat(PushDeviceTestSupport.awaitLockWait(
                            jdbc, putPid.get(), workerPid.get(), Duration.ofSeconds(10)))
                    .as("PUT đổi token phải đang chờ FOR SHARE của worker")
                    .isTrue();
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
        for (boolean deleteCommitted : List.of(false, true)) {
            for (boolean i2LoggedOut : List.of(false, true)) {
                verifyTokenMovedCell(deleteCommitted, i2LoggedOut);
            }
        }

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

            pushDeviceService.invalidateBySession(userA.id(), sidA);
            new TransactionTemplate(transactionManager).executeWithoutResult(st ->
                    pushDeviceService.invalidateAllForUser(userA.id(), PushDeviceInactiveReason.ACCOUNT_LOCKED));
            assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, i1).orElseThrow().inactiveReason())
                    .isEqualTo("TOKEN_MOVED");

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
