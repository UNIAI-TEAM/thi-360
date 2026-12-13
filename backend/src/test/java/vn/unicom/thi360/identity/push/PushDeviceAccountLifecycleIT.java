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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.RoleRepository;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.identity.infrastructure.UserIdentityRepository;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.push.application.PushDeviceService;
import vn.unicom.thi360.identity.push.domain.PushDeviceInactiveReason;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceLocks;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.ExternalServiceException;
import vn.unicom.thi360.shared.security.SessionStore;

class PushDeviceAccountLifecycleIT extends AbstractKeycloakIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private UserIdentityRepository userIdentityRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    @MockitoSpyBean private SessionStore sessionStore;
    @MockitoSpyBean private KeycloakIdentityClient keycloakClient;
    @MockitoSpyBean private PushDeviceLocks pushDeviceLocks;
    @MockitoSpyBean private PushDeviceService pushDeviceService;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void tearDown() {
        reset(sessionStore, keycloakClient, pushDeviceLocks, pushDeviceService);
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, keycloakClient, createdUserIds);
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

        // Unlock does NOT re-enable the device
        mockMvc.perform(post("/api/v1/admin/users/{id}/activate", student.id())
                        .with(asUser(Permissions.USER_MODIFY)))
                .andExpect(status().isOk());

        DeviceRow afterUnlock = PushDeviceTestSupport.findByInstallationId(jdbc, installationId).orElseThrow();
        assertThat(afterUnlock.active()).isFalse();
        assertThat(afterUnlock.inactiveReason()).isEqualTo("ACCOUNT_LOCKED");
    }

    @Test
    void bulkLockAdminDeleteSelfDeleteAndLockRollbackBehaveAtomically() throws Exception {
        // 1. Bulk lock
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

        // 2. Admin delete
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

        // 3. Self-deletion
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

        // 4. Lock rollback keeps device active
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

        assertThat(PushDeviceTestSupport.findByInstallationId(jdbc, rbInst).orElseThrow().active()).isTrue();
    }

    @Test
    void concurrentLogoutAndPutBothOrdersNeverLeaveActiveRowForRevokedSession() throws Exception {
        // Order 1: PUT passes session check under user lock -> logout runs -> PUT commits -> logout invalidates
        TestStudent s1 = createKeycloakStudent("push-life-lo1");
        JsonNode login1 = mobileLogin(s1.username(), PushDeviceTestSupport.DEFAULT_PASSWORD);
        String access1 = login1.required("accessToken").asText();
        String refresh1 = login1.required("refreshToken").asText();
        UUID inst1 = UUID.randomUUID();

        CountDownLatch putPastSessionCheck = new CountDownLatch(1);
        CountDownLatch releasePut = new CountDownLatch(1);
        AtomicBoolean paused = new AtomicBoolean(false);
        doAnswer(inv -> {
            Object res = inv.callRealMethod();
            if (paused.compareAndSet(false, true)) {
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

            Future<Integer> logoutFuture = pool.submit(() -> mockMvc.perform(post("/api/v1/auth/mobile/logout")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("refreshToken", refresh1))))
                    .andReturn().getResponse().getStatus());

            Thread.sleep(200);
            releasePut.countDown();

            int putStatus = putFuture.get(10, TimeUnit.SECONDS);
            int logoutStatus = logoutFuture.get(10, TimeUnit.SECONDS);
            assertThat(logoutStatus).isEqualTo(204);
            assertThat(putStatus).isIn(200, 401);
            assertThat(PushDeviceTestSupport.findAllByUserId(jdbc, s1.id()))
                    .noneMatch(DeviceRow::active);
        } finally {
            releasePut.countDown();
            pool.shutdownNow();
        }

        // Order 2: logout deletes Redis session first, then PUT runs -> PUT returns 401, no active row
        reset(sessionStore);
        TestStudent s2 = createKeycloakStudent("push-life-lo2");
        JsonNode login2 = mobileLogin(s2.username(), PushDeviceTestSupport.DEFAULT_PASSWORD);
        String access2 = login2.required("accessToken").asText();
        String refresh2 = login2.required("refreshToken").asText();
        String sid2 = JWTParser.parse(access2).getJWTClaimsSet().getStringClaim("sid");
        UUID inst2 = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/auth/mobile/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", refresh2))))
                .andExpect(status().isNoContent());

        mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(
                                objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(s2.id(), s2.username(), sid2)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_REVOKED"));
        assertThat(PushDeviceTestSupport.findAllByUserId(jdbc, s2.id())).isEmpty();
    }

    @Test
    void concurrentPutNewInstallationAndAccountLockOrDeleteHaveNoDeadlockInBothOrders() throws Exception {
        // Order A (PUT first, holds FOR SHARE + user lock) with single lock, bulk lock, and self-delete
        verifyPutAheadOfLifecycle("single-lock");
        verifyPutAheadOfLifecycle("bulk-lock");
        verifyPutAheadOfLifecycle("self-delete");

        // Order B (lock holds FOR UPDATE on user_account first -> PUT waits -> 401, no active row)
        reset(sessionStore, pushDeviceLocks, pushDeviceService);
        TestStudent student = createKeycloakStudent("push-life-ordb");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID inst = UUID.randomUUID();

        CountDownLatch lockHoldingForUpdate = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> lockTx = pool.submit(() -> {
                TransactionTemplate tx = new TransactionTemplate(transactionManager);
                tx.executeWithoutResult(status -> {
                    jdbc.query("SELECT id FROM identity.user_account WHERE id = ? FOR UPDATE", rs -> {}, student.id());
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

            Future<Integer> putFuture = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(
                                    objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                    .andReturn().getResponse().getStatus());

            Thread.sleep(200);
            assertThat(putFuture.isDone()).isFalse();

            releaseLock.countDown();
            lockTx.get(10, TimeUnit.SECONDS);
            assertThat(putFuture.get(10, TimeUnit.SECONDS)).isEqualTo(401);
            assertThat(PushDeviceTestSupport.findAllByUserId(jdbc, student.id())).isEmpty();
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

        // B takes over installation
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", sharedInst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 2L, "ANDROID", token, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(studentB.id(), studentB.username(), sidB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationVersion").value(2));

        // A logs out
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
        reset(sessionStore, pushDeviceLocks, pushDeviceService);
        TestStudent student = createKeycloakStudent("push-life-" + mode.replace("-", ""));
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        UUID inst = UUID.randomUUID();

        CountDownLatch putPastSessionCheck = new CountDownLatch(1);
        CountDownLatch releasePut = new CountDownLatch(1);
        AtomicBoolean paused = new AtomicBoolean(false);
        doAnswer(inv -> {
            Object res = inv.callRealMethod();
            if (paused.compareAndSet(false, true)) {
                putPastSessionCheck.countDown();
                assertThat(releasePut.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return res;
        }).when(sessionStore).liveSessions(any());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> putFuture = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", inst)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(
                                    objectMapper, 1L, "ANDROID", PushDeviceTestSupport.mockToken(), null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(student.id(), student.username(), sid)))
                    .andReturn().getResponse().getStatus());

            assertThat(putPastSessionCheck.await(10, TimeUnit.SECONDS)).isTrue();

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

            Thread.sleep(200);
            releasePut.countDown();

            assertThat(putFuture.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            int lcStatus = lifecycleFuture.get(10, TimeUnit.SECONDS);
            assertThat(lcStatus).isIn(200, 204);

            DeviceRow row = PushDeviceTestSupport.findByInstallationId(jdbc, inst).orElseThrow();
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
