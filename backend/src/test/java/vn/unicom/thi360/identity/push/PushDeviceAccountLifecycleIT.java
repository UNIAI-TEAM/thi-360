package vn.unicom.thi360.identity.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTParser;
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
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.domain.UserStatus;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.RoleRepository;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.identity.infrastructure.UserIdentityRepository;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.push.application.PushDeviceService;
import vn.unicom.thi360.identity.push.domain.PushDeviceInactiveReason;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceJdbcRepository;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceLocks;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ExternalServiceException;
import vn.unicom.thi360.shared.security.SessionStore;

class PushDeviceAccountLifecycleIT extends AbstractKeycloakIntegrationTest {

    @Autowired private DataSource dataSource;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private UserIdentityRepository userIdentityRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private PushDeviceService pushDeviceService;

    @MockitoSpyBean private JdbcTemplate jdbc;
    @MockitoSpyBean private SessionStore sessionStore;
    @MockitoSpyBean private KeycloakIdentityClient keycloakClient;
    @MockitoSpyBean private PushDeviceLocks pushDeviceLocks;
    @MockitoSpyBean private PushDeviceJdbcRepository pushDeviceJdbcRepository;

    private JdbcTemplate observerJdbc;
    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void initObserver() {
        observerJdbc = new JdbcTemplate(dataSource);
    }

    @AfterEach
    void tearDown() {
        reset(jdbc, sessionStore, keycloakClient, pushDeviceLocks, pushDeviceJdbcRepository);
        PushDeviceTestSupport.cleanupUsers(observerJdbc, sessionStore, keycloakClient, createdUserIds);
    }

    @Test
    void lockDeactivatesDevices() throws Exception {
        TestStudent student = createKeycloakStudent("push-life-lock");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID installationId = UUID.randomUUID();
        PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                installationId,
                student.id(),
                sid,
                "IOS",
                PushDeviceTestSupport.mockToken(),
                "development",
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                Instant.now());

        mockMvc.perform(post("/api/v1/admin/users/{id}/deactivate", student.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Vi phạm quy chế")))
                        .with(asUser(Permissions.USER_MODIFY)))
                .andExpect(status().isOk());

        DeviceRow row = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(row.active()).as("dòng inactive ACCOUNT_LOCKED").isFalse();
        assertThat(row.inactiveReason()).as("dòng inactive ACCOUNT_LOCKED").isEqualTo("ACCOUNT_LOCKED");

        mockMvc.perform(post("/api/v1/admin/users/{id}/activate", student.id())
                        .with(asUser(Permissions.USER_MODIFY)))
                .andExpect(status().isOk());

        DeviceRow afterUnlock = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(afterUnlock.active()).isFalse();
        assertThat(afterUnlock.inactiveReason()).isEqualTo("ACCOUNT_LOCKED");
    }

    @Test
    void bulkLockAdminDeleteSelfDeleteAndLockRollbackBehaveAtomically() throws Exception {
        TestStudent bulkStudent = createKeycloakStudent("push-life-bulk");
        String bulkSid = PushDeviceTestSupport.createMobileSession(sessionStore, bulkStudent.id());
        UUID bulkInst = UUID.randomUUID();
        PushDeviceTestSupport.insertDeviceRow(
                jdbc, bulkInst, bulkStudent.id(), bulkSid, "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, Instant.now());

        mockMvc.perform(post("/api/v1/admin/users/bulk-actions")
                        .header("Idempotency-Key", "bulk-lock-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "action", "DEACTIVATE",
                                "userIds", List.of(bulkStudent.id().toString()),
                                "reason", "Khoá hàng loạt")))
                        .with(asUser(Permissions.USER_MODIFY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.succeeded").value(1));

        DeviceRow afterBulk = PushDeviceTestSupport.findByInstallationId(jdbc, bulkInst).orElseThrow();
        assertThat(afterBulk.active()).isFalse();
        assertThat(afterBulk.inactiveReason()).isEqualTo("ACCOUNT_LOCKED");

        TestStudent delStudent = createKeycloakStudent("push-life-admdel");
        String delSid = PushDeviceTestSupport.createMobileSession(sessionStore, delStudent.id());
        UUID delInst = UUID.randomUUID();
        PushDeviceTestSupport.insertDeviceRow(
                jdbc, delInst, delStudent.id(), delSid, "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, Instant.now());

        mockMvc.perform(delete("/api/v1/admin/users/{id}", delStudent.id())
                        .param("reason", "Xoá bởi quản trị")
                        .with(asUser(Permissions.USER_MODIFY)))
                .andExpect(status().isNoContent());

        DeviceRow afterAdmDel = PushDeviceTestSupport.findByInstallationId(jdbc, delInst).orElseThrow();
        assertThat(afterAdmDel.active()).isFalse();
        assertThat(afterAdmDel.inactiveReason()).isEqualTo("ACCOUNT_DELETED");

        TestStudent selfStudent = createKeycloakStudent("push-life-selfdel");
        String selfSid = PushDeviceTestSupport.createMobileSession(sessionStore, selfStudent.id());
        UUID selfInst = UUID.randomUUID();
        PushDeviceTestSupport.insertDeviceRow(
                jdbc, selfInst, selfStudent.id(), selfSid, "IOS",
                PushDeviceTestSupport.mockToken(), "production", "vi", "1.0.1", 1, 1L, true, null, Instant.now());

        mockMvc.perform(post("/api/v1/me/account/deletion")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", PushDeviceTestSupport.DEFAULT_PASSWORD)))
                        .with(PushDeviceTestSupport.asMobileStudent(selfStudent.id(), selfStudent.username(), selfSid)))
                .andExpect(status().isNoContent());

        DeviceRow afterSelfDel = PushDeviceTestSupport.findByInstallationId(jdbc, selfInst).orElseThrow();
        assertThat(afterSelfDel.active()).isFalse();
        assertThat(afterSelfDel.inactiveReason()).isEqualTo("ACCOUNT_DELETED");

        TestStudent rbStudent = createKeycloakStudent("push-life-rb");
        String rbSid = PushDeviceTestSupport.createMobileSession(sessionStore, rbStudent.id());
        UUID rbInst = UUID.randomUUID();
        PushDeviceTestSupport.insertDeviceRow(
                jdbc, rbInst, rbStudent.id(), rbSid, "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, Instant.now());

        doThrow(new ExternalServiceException("IDENTITY_PROVIDER_ERROR", null, null))
                .when(keycloakClient).setEnabled(eq(rbStudent.id()), eq(false));

        mockMvc.perform(post("/api/v1/admin/users/{id}/deactivate", rbStudent.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Lỗi IdP")))
                        .with(asUser(Permissions.USER_MODIFY)))
                .andExpect(status().isBadGateway());

        assertThat(PushDeviceTestSupport.findByInstallationId(observerJdbc, rbInst).orElseThrow().active()).isTrue();
    }

    @Test
    void deactivateRollbackAfterSaveAndFlushAndDeviceInvalidationRevertsAccountDeviceAndAudit() throws Exception {
        TestStudent student = createKeycloakStudent("push-life-rbtx");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID inst = UUID.randomUUID();
        UUID deviceId = PushDeviceTestSupport.insertDeviceRow(
                observerJdbc, inst, student.id(), sid, "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, Instant.now());

        AtomicBoolean observedAccountInactiveInTx = new AtomicBoolean(false);
        AtomicBoolean observedDeviceInactiveInTx = new AtomicBoolean(false);

        doAnswer(inv -> {
            inv.callRealMethod();
            Short statusInTx = jdbc.queryForObject(
                    "SELECT status FROM identity.user_account WHERE id = ?", Short.class, student.id());
            observedAccountInactiveInTx.set(statusInTx != null && statusInTx == UserStatus.INACTIVE.code());

            DeviceRow deviceInTx = PushDeviceTestSupport.findById(jdbc, deviceId).orElseThrow();
            observedDeviceInactiveInTx.set(!deviceInTx.active()
                    && "ACCOUNT_LOCKED".equals(deviceInTx.inactiveReason()));

            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    throw new IllegalStateException("forced-deactivate-rollback-before-commit");
                }
            });
            return null;
        }).when(pushDeviceJdbcRepository)
                .markInactive(eq(deviceId), eq(PushDeviceInactiveReason.ACCOUNT_LOCKED), any());

        mockMvc.perform(post("/api/v1/admin/users/{id}/deactivate", student.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Ép rollback trước commit")))
                        .with(asUser(Permissions.USER_MODIFY)))
                .andExpect(status().isInternalServerError());

        assertThat(observedAccountInactiveInTx.get())
                .as("tài khoản đã đổi sang INACTIVE trong giao dịch trước khi rollback")
                .isTrue();
        assertThat(observedDeviceInactiveInTx.get())
                .as("thiết bị đã vô hiệu ACCOUNT_LOCKED trong giao dịch trước khi rollback")
                .isTrue();

        Short persistedStatus = observerJdbc.queryForObject(
                "SELECT status FROM identity.user_account WHERE id = ?", Short.class, student.id());
        String persistedInactiveReason = observerJdbc.queryForObject(
                "SELECT inactive_reason FROM identity.user_account WHERE id = ?", String.class, student.id());
        assertThat(persistedStatus).isEqualTo(UserStatus.ACTIVE.code());
        assertThat(persistedInactiveReason).isNull();

        DeviceRow persistedDevice = PushDeviceTestSupport.findById(observerJdbc, deviceId).orElseThrow();
        assertThat(persistedDevice.active()).isTrue();
        assertThat(persistedDevice.inactiveReason()).isNull();

        Integer outboxAuditCount = observerJdbc.queryForObject(
                """
                SELECT COUNT(*) FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND (
                      (payload->>'action' = 'PUSH_DEVICE_INVALIDATED' AND payload->>'targetId' = ?)
                      OR (payload->>'action' = 'USER_DEACTIVATED' AND payload->>'targetId' = ?)
                  )
                """,
                Integer.class,
                deviceId.toString(),
                student.id().toString());
        assertThat(outboxAuditCount).isZero();
    }

    @Test
    void concurrentLogoutAndPutBothOrdersNeverLeaveActiveRowForRevokedSession() throws Exception {
        TestStudent s1 = createKeycloakStudent("push-life-lo1");
        JsonNode login1 = mobileLogin(s1.username(), PushDeviceTestSupport.DEFAULT_PASSWORD);
        String access1 = login1.required("accessToken").asText();
        String refresh1 = login1.required("refreshToken").asText();
        UUID inst1 = UUID.randomUUID();

        CountDownLatch putPastSessionCheck = new CountDownLatch(1);
        CountDownLatch releasePut = new CountDownLatch(1);
        CountDownLatch logoutEnteringUserLock = new CountDownLatch(1);
        AtomicInteger putPid1 = new AtomicInteger(-1);
        AtomicInteger logoutPid1 = new AtomicInteger(-1);
        AtomicBoolean pausedPut1 = new AtomicBoolean(false);
        AtomicInteger userLockSeq1 = new AtomicInteger(0);

        doAnswer(inv -> {
            int seq = userLockSeq1.incrementAndGet();
            if (seq == 2) {
                logoutPid1.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                logoutEnteringUserLock.countDown();
            }
            return inv.callRealMethod();
        }).when(pushDeviceLocks).lockUser(eq(s1.id()));

        doAnswer(inv -> {
            Object res = inv.callRealMethod();
            if (pausedPut1.compareAndSet(false, true)) {
                putPid1.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                putPastSessionCheck.countDown();
                assertThat(releasePut.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return res;
        }).when(sessionStore).liveSessions(any());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> putFuture = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst1)
                            .header("Authorization", "Bearer " + access1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(
                                    objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "vi")))
                    .andReturn().getResponse().getStatus());

            assertThat(putPastSessionCheck.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(putPid1.get()).isPositive();

            Future<Integer> logoutFuture = pool.submit(() -> mockMvc.perform(post("/api/v1/auth/mobile/logout")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", refresh1))))
                    .andReturn().getResponse().getStatus());

            assertThat(logoutEnteringUserLock.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(logoutPid1.get()).isPositive().isNotEqualTo(putPid1.get());
            assertThat(PushDeviceTestSupport.awaitLockWait(
                            observerJdbc, logoutPid1.get(), putPid1.get(), Duration.ofSeconds(10)))
                    .as("logout phải đang chờ khoá user do PUT giữ")
                    .isTrue();

            releasePut.countDown();

            int putStatus = putFuture.get(10, TimeUnit.SECONDS);
            int logoutStatus = logoutFuture.get(10, TimeUnit.SECONDS);
            assertThat(logoutStatus).isEqualTo(204);
            assertThat(putStatus).isEqualTo(200);
            assertThat(PushDeviceTestSupport.findAllByUserId(observerJdbc, s1.id()))
                    .hasSize(1)
                    .noneMatch(DeviceRow::active);
        } finally {
            releasePut.countDown();
            pool.shutdownNow();
        }

        reset(sessionStore, pushDeviceLocks);
        TestStudent s2 = createKeycloakStudent("push-life-lo2");
        JsonNode login2 = mobileLogin(s2.username(), PushDeviceTestSupport.DEFAULT_PASSWORD);
        String access2 = login2.required("accessToken").asText();
        String refresh2 = login2.required("refreshToken").asText();
        String sid2 = JWTParser.parse(access2).getJWTClaimsSet().getStringClaim("sid");
        UUID inst2 = UUID.randomUUID();

        CountDownLatch logoutHoldingUserLock = new CountDownLatch(1);
        CountDownLatch releaseLogout = new CountDownLatch(1);
        CountDownLatch putEnteringUserLock = new CountDownLatch(1);
        AtomicInteger logoutPid2 = new AtomicInteger(-1);
        AtomicInteger putPid2 = new AtomicInteger(-1);
        AtomicInteger userLockSeq2 = new AtomicInteger(0);

        doAnswer(inv -> {
            int seq = userLockSeq2.incrementAndGet();
            if (seq == 1) {
                inv.callRealMethod();
                logoutPid2.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                logoutHoldingUserLock.countDown();
                assertThat(releaseLogout.await(10, TimeUnit.SECONDS)).isTrue();
                return null;
            }
            if (seq == 2) {
                putPid2.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                putEnteringUserLock.countDown();
            }
            return inv.callRealMethod();
        }).when(pushDeviceLocks).lockUser(eq(s2.id()));

        ExecutorService pool2 = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> logoutFuture2 = pool2.submit(() -> mockMvc.perform(post("/api/v1/auth/mobile/logout")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", refresh2))))
                    .andReturn().getResponse().getStatus());

            assertThat(logoutHoldingUserLock.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(logoutPid2.get()).isPositive();

            Future<MvcResult> putFuture2 = pool2.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(
                                    objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(s2.id(), s2.username(), sid2)))
                    .andReturn());

            assertThat(putEnteringUserLock.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(putPid2.get()).isPositive().isNotEqualTo(logoutPid2.get());
            assertThat(PushDeviceTestSupport.awaitLockWait(
                            observerJdbc, putPid2.get(), logoutPid2.get(), Duration.ofSeconds(10)))
                    .as("PUT phải đang chờ khoá user do logout giữ")
                    .isTrue();

            releaseLogout.countDown();

            assertThat(logoutFuture2.get(10, TimeUnit.SECONDS)).isEqualTo(204);
            MvcResult putRes2 = putFuture2.get(10, TimeUnit.SECONDS);
            assertThat(putRes2.getResponse().getStatus()).isEqualTo(401);
            assertThat(objectMapper.readTree(putRes2.getResponse().getContentAsString()).path("code").asText())
                    .isEqualTo("SESSION_REVOKED");
            assertThat(PushDeviceTestSupport.findAllByUserId(observerJdbc, s2.id())).isEmpty();
        } finally {
            releaseLogout.countDown();
            pool2.shutdownNow();
        }
    }

    @Test
    void concurrentPutNewInstallationAndAccountLockOrDeleteHaveNoDeadlockInBothOrders() throws Exception {
        verifyPutAheadOfLifecycle("single-lock");
        verifyPutAheadOfLifecycle("bulk-lock");
        verifyPutAheadOfLifecycle("self-delete");

        reset(jdbc, sessionStore, pushDeviceLocks, pushDeviceJdbcRepository);
        TestStudent student = createKeycloakStudent("push-life-ordb");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID inst = UUID.randomUUID();

        CountDownLatch lockHoldingForUpdate = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        CountDownLatch putAcquiredGlobal = new CountDownLatch(1);
        AtomicInteger lockPid = new AtomicInteger(-1);
        AtomicInteger putPid = new AtomicInteger(-1);

        doAnswer(inv -> {
            inv.callRealMethod();
            putPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
            putAcquiredGlobal.countDown();
            return null;
        }).when(pushDeviceLocks).lockPutGlobal();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> lockTx = pool.submit(() -> {
                TransactionTemplate tx = new TransactionTemplate(transactionManager);
                tx.executeWithoutResult(status -> {
                    jdbc.query("SELECT id FROM identity.user_account WHERE id = ? FOR UPDATE", rs -> {}, student.id());
                    lockPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                    lockHoldingForUpdate.countDown();
                    try {
                        assertThat(releaseLock.await(10, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(ex);
                    }
                    jdbc.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", student.id());
                    pushDeviceService.invalidateAllForUser(student.id(), PushDeviceInactiveReason.ACCOUNT_LOCKED);
                });
                return null;
            });

            assertThat(lockHoldingForUpdate.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(lockPid.get()).isPositive();

            Future<Integer> putFuture = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(
                                    objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                    .andReturn().getResponse().getStatus());

            assertThat(putAcquiredGlobal.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(putPid.get()).isPositive().isNotEqualTo(lockPid.get());
            assertThat(PushDeviceTestSupport.awaitLockWait(
                            observerJdbc, putPid.get(), lockPid.get(), Duration.ofSeconds(10)))
                    .as("PUT phải đang chờ FOR UPDATE trên user_account do giao dịch khoá giữ")
                    .isTrue();
            assertThat(putFuture.isDone()).isFalse();

            releaseLock.countDown();
            lockTx.get(10, TimeUnit.SECONDS);
            assertThat(putFuture.get(10, TimeUnit.SECONDS)).isEqualTo(401);
            assertThat(PushDeviceTestSupport.findAllByUserId(observerJdbc, student.id())).isEmpty();
        } finally {
            releaseLock.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void previousOwnerLogoutAfterDeviceSwitchedToUserBDoesNotTouchUserB() throws Exception {
        TestStudent studentA = createKeycloakStudent("push-life-swa");
        TestStudent studentB = createKeycloakStudent("push-life-swb");
        JsonNode loginA = mobileLogin(studentA.username(), PushDeviceTestSupport.DEFAULT_PASSWORD);
        String accessA = loginA.required("accessToken").asText();
        String refreshA = loginA.required("refreshToken").asText();
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, studentB.id());

        UUID sharedInst = UUID.randomUUID();
        String token = PushDeviceTestSupport.mockToken();

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", sharedInst)
                        .header("Authorization", "Bearer " + accessA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", token, null, "1.0.1", "vi")))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", sharedInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", token, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentB.id(), studentB.username(), sidB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        mockMvc.perform(post("/api/v1/auth/mobile/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", refreshA))))
                .andExpect(status().isNoContent());

        DeviceRow row = PushDeviceTestSupport.findByInstallationId(jdbc, sharedInst).orElseThrow();
        assertThat(row.active()).isTrue();
        assertThat(row.userId()).isEqualTo(studentB.id());
        assertThat(row.registrationVersion()).isEqualTo(2);
    }

    private void verifyPutAheadOfLifecycle(String mode) throws Exception {
        reset(jdbc, sessionStore, pushDeviceLocks, pushDeviceJdbcRepository);
        TestStudent student = createKeycloakStudent("push-life-" + mode.replace("-", ""));
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID inst = UUID.randomUUID();

        CountDownLatch putPastSessionCheck = new CountDownLatch(1);
        CountDownLatch releasePut = new CountDownLatch(1);
        CountDownLatch lifecycleEnteringForUpdate = new CountDownLatch(1);
        AtomicInteger putPid = new AtomicInteger(-1);
        AtomicInteger lifecyclePid = new AtomicInteger(-1);
        AtomicBoolean paused = new AtomicBoolean(false);

        doAnswer(inv -> {
            Object res = inv.callRealMethod();
            if (paused.compareAndSet(false, true)) {
                putPid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                putPastSessionCheck.countDown();
                assertThat(releasePut.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return res;
        }).when(sessionStore).liveSessions(any());

        doAnswer(inv -> {
            lifecyclePid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
            lifecycleEnteringForUpdate.countDown();
            return inv.callRealMethod();
        }).when(jdbc).query(
                eq("SELECT id FROM identity.user_account WHERE id = ? FOR UPDATE"),
                any(RowCallbackHandler.class),
                eq(student.id()));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> putFuture = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(
                                    objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                    .andReturn().getResponse().getStatus());

            assertThat(putPastSessionCheck.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(putPid.get()).isPositive();

            Future<Integer> lifecycleFuture = pool.submit(() -> switch (mode) {
                case "single-lock" -> mockMvc.perform(post("/api/v1/admin/users/{id}/deactivate", student.id())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("reason", "Khoá đồng thời")))
                                .with(asUser(Permissions.USER_MODIFY)))
                        .andReturn().getResponse().getStatus();
                case "bulk-lock" -> mockMvc.perform(post("/api/v1/admin/users/bulk-actions")
                                .header("Idempotency-Key", "bulk-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "action", "DEACTIVATE",
                                        "userIds", List.of(student.id().toString()),
                                        "reason", "Khoá lô đồng thời")))
                                .with(asUser(Permissions.USER_MODIFY)))
                        .andReturn().getResponse().getStatus();
                case "self-delete" -> mockMvc.perform(post("/api/v1/me/account/deletion")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "currentPassword", PushDeviceTestSupport.DEFAULT_PASSWORD)))
                                .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                        .andReturn().getResponse().getStatus();
                default -> throw new IllegalArgumentException(mode);
            });

            assertThat(lifecycleEnteringForUpdate.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(lifecyclePid.get()).isPositive().isNotEqualTo(putPid.get());
            assertThat(PushDeviceTestSupport.awaitLockWait(
                            observerJdbc, lifecyclePid.get(), putPid.get(), Duration.ofSeconds(10)))
                    .as("%s phải đang chờ khoá FOR SHARE của PUT trên user_account", mode)
                    .isTrue();

            releasePut.countDown();

            assertThat(putFuture.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            int lcStatus = lifecycleFuture.get(10, TimeUnit.SECONDS);
            assertThat(lcStatus).isIn(200, 204);

            DeviceRow row = PushDeviceTestSupport.findByInstallationId(observerJdbc, inst).orElseThrow();
            assertThat(row.active()).isFalse();
            assertThat(row.inactiveReason()).isEqualTo(
                    "self-delete".equals(mode) ? "ACCOUNT_DELETED" : "ACCOUNT_LOCKED");
        } finally {
            releasePut.countDown();
            pool.shutdownNow();
        }
    }

    private JsonNode mobileLogin(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/mobile/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "identifier", username,
                                "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private TestStudent createKeycloakStudent(String prefix) {
        TestStudent s = PushDeviceTestSupport.createStudentWithKeycloak(
                keycloakClient, userAccountRepository, userIdentityRepository, roleRepository, jdbc, prefix, "vi");
        createdUserIds.add(s.id());
        return s;
    }
}
