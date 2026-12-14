package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter.Kind;
import vn.unicom.thi360.attempt.spi.NotificationPushContentPort;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.DeviceRow;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.push.application.PushDeviceService;
import vn.unicom.thi360.identity.push.infrastructure.PushDeviceLocks;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.notification.push.EmbeddedPushHttpServer.ScriptedResponse;
import vn.unicom.thi360.notification.push.PushJobTestSupport.PushJobRow;
import vn.unicom.thi360.notification.push.application.PushChannelRegistry;
import vn.unicom.thi360.notification.push.application.PushDispatcher;
import vn.unicom.thi360.notification.push.application.PushMetrics;
import vn.unicom.thi360.notification.push.application.PushWorkerProperties;
import vn.unicom.thi360.notification.push.domain.PushJobFailureReason;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore;
import vn.unicom.thi360.shared.push.ApnsJwtSigner;
import vn.unicom.thi360.shared.push.ApnsPushChannel;
import vn.unicom.thi360.shared.push.ChannelState;
import vn.unicom.thi360.shared.push.FcmAccessTokenProvider;
import vn.unicom.thi360.shared.push.FcmPushChannel;
import vn.unicom.thi360.shared.push.PushChannel;
import vn.unicom.thi360.shared.push.PushOutcome;
import vn.unicom.thi360.shared.push.PushProperties;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(PushTestConfig.class)
class PushDispatchIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SessionStore sessionStore;
    @Autowired private MutableClock mutableClock;
    @Autowired private PushDispatcher pushDispatcher;
    @Autowired private PushJobStore pushJobStore;
    @Autowired private PushDeviceDirectory pushDeviceDirectory;
    @Autowired private PushDeviceService pushDeviceService;
    @Autowired private NotificationPushContentPort contentPort;
    @Autowired private PushMetrics pushMetrics;
    @Autowired private PushWorkerProperties workerProperties;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private StudentNotificationWriter studentNotificationWriter;
    @Autowired private MeterRegistry meterRegistry;
    @Autowired private FakePushChannel fakeIosPushChannel;
    @Autowired private FakePushChannel fakeAndroidPushChannel;

    @MockitoSpyBean private PushDeviceLocks pushDeviceLocks;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        reset(pushDeviceLocks);
        mutableClock.setAt(PushTestConfig.DEFAULT_START);
        fakeIosPushChannel.reset();
        fakeAndroidPushChannel.reset();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
    }

    @AfterEach
    void tearDown() {
        reset(pushDeviceLocks);
        PushJobTestSupport.deleteAllPushJobs(jdbc);
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        PushDeviceTestSupport.cleanupUsers(jdbc, sessionStore, null, createdUserIds);
    }

    @Test
    void sessionEndedFailsWithoutAttempt() throws Exception {
        TestStudent student = createStudent("push-disp-red");
        Instant now = mutableClock.instant();
        UUID regId = PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                student.id(),
                "missing-redis-sid-" + UUID.randomUUID(),
                "ANDROID",
                PushDeviceTestSupport.mockToken(),
                null,
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                now);
        UUID notificationId = PushJobTestSupport.insertSystemNotification(
                jdbc,
                student.id(),
                "ESSAY_GRADED",
                UUID.randomUUID(),
                Map.of("examName", "Đề tự luận 1"),
                now);
        UUID jobId = PushJobTestSupport.insertPendingPushJob(
                jdbc,
                notificationId,
                student.id(),
                null,
                regId,
                1,
                "ANDROID",
                now,
                now.plus(Duration.ofHours(1)),
                now);

        fakeAndroidPushChannel.setChannelState(ChannelState.READY);

        pushDispatcher.runOnce();

        PushJobRow updated = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
        assertThat(updated.status()).as("job status").isEqualTo("FAILED");
        assertThat(updated.finalReason()).as("job final_reason").isEqualTo("SESSION_ENDED");
        assertThat(updated.attempts()).as("job attempts").isZero();
        assertThat(fakeAndroidPushChannel.receivedCount()).isZero();
    }

    @Test
    void batchWithDeadAndLiveSessionFinishesFastInvalidatesDeadAndSendsLive() throws Exception {
        TestStudent deadStudent = createStudent("push-disp-dead");
        TestStudent liveStudent = createStudent("push-disp-live");
        Instant now = mutableClock.instant();

        String liveSid = PushDeviceTestSupport.createMobileSession(sessionStore, liveStudent.id());
        UUID deadReg = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), deadStudent.id(), "dead-sid-" + UUID.randomUUID(), "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID liveReg = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), liveStudent.id(), liveSid, "ANDROID",
                PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, now);

        UUID deadNotif = PushJobTestSupport.insertSystemNotification(
                jdbc, deadStudent.id(), "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề chết"), now);
        UUID liveNotif = PushJobTestSupport.insertSystemNotification(
                jdbc, liveStudent.id(), "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề sống"), now);

        UUID deadJob = PushJobTestSupport.insertPendingPushJob(
                jdbc, deadNotif, deadStudent.id(), null, deadReg, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);
        UUID liveJob = PushJobTestSupport.insertPendingPushJob(
                jdbc, liveNotif, liveStudent.id(), null, liveReg, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);

        long startNanos = System.nanoTime();
        pushDispatcher.runOnce();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertThat(elapsedMs).isLessThan(10_000L);

        PushJobRow deadRow = PushJobTestSupport.findById(jdbc, deadJob).orElseThrow();
        assertThat(deadRow.status()).isEqualTo("FAILED");
        assertThat(deadRow.finalReason()).isEqualTo("SESSION_ENDED");
        assertThat(deadRow.attempts()).isZero();
        DeviceRow deadDeviceAfter = PushDeviceTestSupport.findById(jdbc, deadReg).orElseThrow();
        assertThat(deadDeviceAfter.active()).isFalse();
        assertThat(deadDeviceAfter.inactiveReason()).isEqualTo("SESSION_ENDED");

        PushJobRow liveRow = PushJobTestSupport.findById(jdbc, liveJob).orElseThrow();
        assertThat(liveRow.status()).isEqualTo("ACCEPTED");
        assertThat(liveRow.finalReason()).isNull();
        assertThat(liveRow.attempts()).isEqualTo(1);
        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(1);
        assertThat(fakeAndroidPushChannel.received().getFirst().notificationId()).isEqualTo(liveNotif);
    }

    @ParameterizedTest
    @CsvSource({
        "false, true",
        "false, false",
        "true, true",
        "true, false"
    })
    void afterLatePutMatrixUserANeverReceivesPushOnTokenX(boolean deleteCommitted, boolean i2StillActive)
            throws Exception {
        TestStudent userA = createStudent("push-m-a");
        TestStudent userB = createStudent("push-m-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());

        UUID i1 = UUID.randomUUID();
        UUID i2 = UUID.randomUUID();
        String tokenX = PushDeviceTestSupport.mockToken();

        // A registers I1 with token X (seq 1)
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                .andExpect(status().isOk());

        if (deleteCommitted) {
            mockMvc.perform(delete("/api/v1/me/push-devices/{id}", i1)
                            .param("registrationVersion", "1")
                            .param("sequence", "2")
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andExpect(status().isNoContent());
        }

        // B claims token X on I2 (marks I1 as TOKEN_MOVED)
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                .andExpect(status().isOk());

        if (!i2StillActive) {
            pushDeviceService.invalidateBySession(userB.id(), sidB);
            sessionStore.deleteSession(sidB);
        }

        // Late PUT from A on I1 with seq 7 and same tokenX -> rejected with 409 PUSH_DEVICE_STALE
        mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PushDeviceTestSupport.putBody(objectMapper, 7L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                        .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PUSH_DEVICE_STALE"));

        // Record new notifications for A (and for B when I2 is still active) via real writer -> enqueuer -> dispatcher
        UUID notifA = recordSystemNotification(userA.id(), "Đề A");
        UUID notifB = i2StillActive ? recordSystemNotification(userB.id(), "Đề B") : null;

        pushDispatcher.runOnce();

        assertThat(fakeAndroidPushChannel.received())
                .noneMatch(m -> m.token().equals(tokenX) && m.notificationId().equals(notifA));
        if (i2StillActive) {
            assertThat(fakeAndroidPushChannel.received())
                    .anyMatch(m -> m.token().equals(tokenX) && m.notificationId().equals(notifB));
        } else {
            assertThat(fakeAndroidPushChannel.received()).isEmpty();
        }
    }

    @Test
    void afterStaleAgePutOnlyUserBReceivesPushOnTokenX() throws Exception {
        TestStudent userA = createStudent("push-age-a");
        TestStudent userB = createStudent("push-age-b");
        String sidA = PushDeviceTestSupport.createMobileSession(sessionStore, userA.id());
        String sidB = PushDeviceTestSupport.createMobileSession(sessionStore, userB.id());

        UUID i1 = UUID.randomUUID();
        UUID i2 = UUID.randomUUID();
        String tokenX = PushDeviceTestSupport.mockToken();

        CountDownLatch i1Paused = new CountDownLatch(1);
        CountDownLatch releaseI1 = new CountDownLatch(1);
        AtomicBoolean pausedOnce = new AtomicBoolean(false);
        doAnswer(inv -> {
                    if (pausedOnce.compareAndSet(false, true)) {
                        i1Paused.countDown();
                        assertThat(releaseI1.await(10, TimeUnit.SECONDS)).isTrue();
                    }
                    return inv.callRealMethod();
                })
                .when(pushDeviceLocks)
                .lockPutGlobal();

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<MvcResult> f1 = pool.submit(() -> mockMvc.perform(put("/api/v1/me/push-devices/{id}", i1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userA.id(), userA.username(), sidA)))
                    .andReturn());

            assertThat(i1Paused.await(10, TimeUnit.SECONDS)).isTrue();
            mutableClock.advance(Duration.ofSeconds(11));

            mockMvc.perform(put("/api/v1/me/push-devices/{id}", i2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(PushDeviceTestSupport.putBody(objectMapper, 1L, "ANDROID", tokenX, null, "1.0.1", "vi"))
                            .with(PushDeviceTestSupport.asMobileStudent(userB.id(), userB.username(), sidB)))
                    .andExpect(status().isOk());

            releaseI1.countDown();
            assertThat(f1.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(409);
        } finally {
            pool.shutdownNow();
            reset(pushDeviceLocks);
        }

        UUID notifA = recordSystemNotification(userA.id(), "Đề A");
        UUID notifB = recordSystemNotification(userB.id(), "Đề B");

        pushDispatcher.runOnce();

        assertThat(fakeAndroidPushChannel.received()).hasSize(1);
        assertThat(fakeAndroidPushChannel.received().getFirst().token()).isEqualTo(tokenX);
        assertThat(fakeAndroidPushChannel.received().getFirst().notificationId()).isEqualTo(notifB);
        assertThat(fakeAndroidPushChannel.received()).noneMatch(m -> m.notificationId().equals(notifA));
    }

    @Test
    void retryThenSessionDeletedOrAccountLockedFailsWithoutCallingChannelAndPreservesAttemptCount() throws Exception {
        TestStudent s1 = createStudent("push-r-sess");
        TestStudent s2 = createStudent("push-r-lock");
        Instant now = mutableClock.instant();

        String sid1 = PushDeviceTestSupport.createMobileSession(sessionStore, s1.id());
        String sid2 = PushDeviceTestSupport.createMobileSession(sessionStore, s2.id());
        UUID reg1 = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), s1.id(), sid1, "ANDROID", PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID reg2 = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), s2.id(), sid2, "ANDROID", PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, now);

        UUID n1 = PushJobTestSupport.insertSystemNotification(jdbc, s1.id(), "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề 1"), now);
        UUID n2 = PushJobTestSupport.insertSystemNotification(jdbc, s2.id(), "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề 2"), now);
        UUID j1 = PushJobTestSupport.insertPendingPushJob(jdbc, n1, s1.id(), null, reg1, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);
        UUID j2 = PushJobTestSupport.insertPendingPushJob(jdbc, n2, s2.id(), null, reg2, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);

        fakeAndroidPushChannel.setOutcome(PushOutcome.Retry.withoutDelay());
        pushDispatcher.runOnce();
        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(2);

        // Delete session for s1 and lock account for s2
        sessionStore.deleteSession(sid1);
        jdbc.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", s2.id());

        mutableClock.advance(Duration.ofSeconds(16));
        pushDispatcher.runOnce();

        assertThat(fakeAndroidPushChannel.receivedCount()).isEqualTo(2);
        PushJobRow r1 = PushJobTestSupport.findById(jdbc, j1).orElseThrow();
        assertThat(r1.status()).isEqualTo("FAILED");
        assertThat(r1.finalReason()).isEqualTo("SESSION_ENDED");
        assertThat(r1.attempts()).isEqualTo(1);

        PushJobRow r2 = PushJobTestSupport.findById(jdbc, j2).orElseThrow();
        assertThat(r2.status()).isEqualTo("FAILED");
        assertThat(r2.finalReason()).isEqualTo("ACCOUNT_INACTIVE");
        assertThat(r2.attempts()).isEqualTo(1);
    }

    @Test
    void tokenInvalidForOldVersionDoesNotInvalidateNewVersion() throws Exception {
        TestStudent student = createStudent("push-tok-v1v2");
        Instant now = mutableClock.instant();
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());

        UUID regId = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "IOS", PushDeviceTestSupport.mockToken(), "development", "vi", "1.0.1", 1, 1L, true, null, now);
        UUID notifId = PushJobTestSupport.insertSystemNotification(
                jdbc, student.id(), "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề v1"), now);
        UUID jobId = PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, student.id(), null, regId, 1, "IOS", now, now.plus(Duration.ofHours(1)), now);

        // Simulate registration upgrading to v2 while the v1 send is in flight, then channel returns TokenInvalid
        fakeIosPushChannel.setSendHandler(msg -> {
            jdbc.update(
                    "UPDATE identity.push_device SET registration_version = 2, token = ? WHERE id = ?",
                    PushDeviceTestSupport.mockToken(),
                    regId);
            return java.util.concurrent.CompletableFuture.completedFuture(new PushOutcome.TokenInvalid());
        });

        pushDispatcher.runOnce();

        PushJobRow jobRow = PushJobTestSupport.findById(jdbc, jobId).orElseThrow();
        assertThat(jobRow.status()).isEqualTo("FAILED");
        assertThat(jobRow.finalReason()).isEqualTo("TOKEN_INVALID");
        assertThat(jobRow.attempts()).isEqualTo(1);

        DeviceRow deviceAfter = PushDeviceTestSupport.findById(jdbc, regId).orElseThrow();
        assertThat(deviceAfter.registrationVersion()).isEqualTo(2);
        assertThat(deviceAfter.active()).isTrue();
    }

    @Test
    void realT3AdaptersHandleConfigError401And403AndTemporaryUnavailableAndNotConfigured(@TempDir Path tempDir)
            throws Exception {
        TestStudent student = createStudent("push-t3-real");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        Instant now = mutableClock.instant();

        UUID iosReg = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "IOS", PushDeviceTestSupport.mockToken(), "development", "vi", "1.0.1", 1, 1L, true, null, now);
        UUID androidReg = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "ANDROID", PushDeviceTestSupport.mockToken(), null, "vi", "1.0.1", 1, 1L, true, null, now);

        try (EmbeddedPushHttpServer oauthServer = new EmbeddedPushHttpServer();
                EmbeddedPushHttpServer fcmPushServer = new EmbeddedPushHttpServer();
                EmbeddedPushHttpServer apnsPushServer = new EmbeddedPushHttpServer()) {

            Path apnsKey = EmbeddedPushHttpServer.writeEcP256KeyFile(tempDir.resolve("apns.p8"));
            Path fcmSa = EmbeddedPushHttpServer.writeServiceAccountFile(
                    tempDir.resolve("sa.json"), "thi360-test", oauthServer.baseUrl() + "/token");

            HttpClient httpClient = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_2)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();

            // (1) Push returns 403 (APNs) and 401 (FCM) -> 1 attempt, CHANNEL_CONFIG, registrations stay active
            oauthServer.setHandler(req -> ScriptedResponse.okJson("{\"access_token\":\"tok-1\",\"expires_in\":3600}"));
            apnsPushServer.setHandler(req -> ScriptedResponse.statusJson(403, "{\"reason\":\"InvalidProviderToken\"}"));
            fcmPushServer.setHandler(req -> ScriptedResponse.statusJson(401, "{\"error\":{\"status\":\"UNAUTHENTICATED\"}}"));

            PushProperties props1 = new PushProperties(
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(5),
                    new PushProperties.Apns("KEY1234567", "TEAM123456", apnsKey.toString(), "vn.unicom.thi360",
                            apnsPushServer.baseUrl(), apnsPushServer.baseUrl()),
                    new PushProperties.Fcm(fcmSa.toString(), fcmPushServer.baseUrl(), null));
            PushDispatcher realDispatcher1 = buildRealDispatcher(props1, httpClient);

            UUID jIos403 = createJob(student.id(), iosReg, "IOS", now);
            UUID jFcm401 = createJob(student.id(), androidReg, "ANDROID", now);
            realDispatcher1.runOnce();

            assertThat(apnsPushServer.requests()).hasSize(1);
            assertThat(fcmPushServer.requests()).hasSize(1);
            assertThat(oauthServer.requests()).hasSize(1);

            PushJobRow rIos403 = PushJobTestSupport.findById(jdbc, jIos403).orElseThrow();
            assertThat(rIos403.status()).isEqualTo("FAILED");
            assertThat(rIos403.finalReason()).isEqualTo("CHANNEL_CONFIG");
            assertThat(rIos403.attempts()).isEqualTo(1);
            PushJobRow rFcm401 = PushJobTestSupport.findById(jdbc, jFcm401).orElseThrow();
            assertThat(rFcm401.status()).isEqualTo("FAILED");
            assertThat(rFcm401.finalReason()).isEqualTo("CHANNEL_CONFIG");
            assertThat(rFcm401.attempts()).isEqualTo(1);
            assertThat(PushDeviceTestSupport.findById(jdbc, iosReg).orElseThrow().active()).isTrue();
            assertThat(PushDeviceTestSupport.findById(jdbc, androidReg).orElseThrow().active()).isTrue();
            realDispatcher1.shutdown();

            // (2) prepare() CONFIG_ERROR (OAuth 401 + corrupt APNs key) -> CHANNEL_CONFIG, 0 attempts, 0 push requests
            oauthServer.clearRequests();
            fcmPushServer.clearRequests();
            apnsPushServer.clearRequests();
            oauthServer.setHandler(req -> ScriptedResponse.statusJson(401, "{\"error\":\"invalid_grant\"}"));
            Path badKey = Files.writeString(tempDir.resolve("bad.p8"), "not-a-pem-key");
            PushProperties props2 = new PushProperties(
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(5),
                    new PushProperties.Apns("KEY1234567", "TEAM123456", badKey.toString(), "vn.unicom.thi360",
                            apnsPushServer.baseUrl(), apnsPushServer.baseUrl()),
                    new PushProperties.Fcm(fcmSa.toString(), fcmPushServer.baseUrl(), null));
            PushDispatcher realDispatcher2 = buildRealDispatcher(props2, httpClient);

            UUID jIosCfg = createJob(student.id(), iosReg, "IOS", now);
            UUID jFcmCfg = createJob(student.id(), androidReg, "ANDROID", now);
            realDispatcher2.runOnce();

            assertThat(oauthServer.requests()).hasSize(1);
            assertThat(fcmPushServer.requests()).isEmpty();
            assertThat(apnsPushServer.requests()).isEmpty();
            assertThat(PushJobTestSupport.findById(jdbc, jIosCfg).orElseThrow())
                    .satisfies(r -> {
                        assertThat(r.status()).isEqualTo("FAILED");
                        assertThat(r.finalReason()).isEqualTo("CHANNEL_CONFIG");
                        assertThat(r.attempts()).isZero();
                    });
            assertThat(PushJobTestSupport.findById(jdbc, jFcmCfg).orElseThrow())
                    .satisfies(r -> {
                        assertThat(r.status()).isEqualTo("FAILED");
                        assertThat(r.finalReason()).isEqualTo("CHANNEL_CONFIG");
                        assertThat(r.attempts()).isZero();
                    });
            realDispatcher2.shutdown();

            // (3) prepare() TEMPORARILY_UNAVAILABLE (OAuth 503) -> stays PENDING, 0 attempts, 0 push requests
            oauthServer.clearRequests();
            fcmPushServer.clearRequests();
            oauthServer.setHandler(req -> ScriptedResponse.statusJson(503, "{}"));
            PushProperties props3 = new PushProperties(
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(5),
                    PushProperties.Apns.empty(),
                    new PushProperties.Fcm(fcmSa.toString(), fcmPushServer.baseUrl(), null));
            PushDispatcher realDispatcher3 = buildRealDispatcher(props3, httpClient);

            UUID jTemp = createJob(student.id(), androidReg, "ANDROID", now);
            UUID jNotCfg = createJob(student.id(), iosReg, "IOS", now);
            realDispatcher3.runOnce();

            assertThat(oauthServer.requests()).hasSize(1);
            assertThat(fcmPushServer.requests()).isEmpty();
            assertThat(PushJobTestSupport.findById(jdbc, jTemp).orElseThrow())
                    .satisfies(r -> {
                        assertThat(r.status()).isEqualTo("PENDING");
                        assertThat(r.attempts()).isZero();
                    });
            assertThat(PushJobTestSupport.findById(jdbc, jNotCfg).orElseThrow())
                    .satisfies(r -> {
                        assertThat(r.status()).isEqualTo("PENDING");
                        assertThat(r.attempts()).isZero();
                    });

            // (4) Advance past deadline_at -> NOT_CONFIGURED (IOS) becomes CHANNEL_DISABLED, 0 attempts
            mutableClock.advance(Duration.ofHours(1).plusSeconds(1));
            realDispatcher3.runOnce();
            assertThat(PushJobTestSupport.findById(jdbc, jNotCfg).orElseThrow())
                    .satisfies(r -> {
                        assertThat(r.status()).isEqualTo("FAILED");
                        assertThat(r.finalReason()).isEqualTo("CHANNEL_DISABLED");
                        assertThat(r.attempts()).isZero();
                    });
            assertThat(PushJobTestSupport.findById(jdbc, jTemp).orElseThrow())
                    .satisfies(r -> {
                        assertThat(r.status()).isEqualTo("FAILED");
                        assertThat(r.finalReason()).isEqualTo("DEADLINE_EXCEEDED");
                        assertThat(r.attempts()).isZero();
                    });
            realDispatcher3.shutdown();
        }
    }

    @Test
    void sameNotificationTwoDevicesDeviceAAcceptedOnceWhileDeviceBRetriesToExhaustionAndValidatesMetricsAndReasons()
            throws Exception {
        TestStudent student = createStudent("push-2dev-ab");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        Instant now = mutableClock.instant();

        String tokenA = PushDeviceTestSupport.mockToken();
        String tokenB = PushDeviceTestSupport.mockToken();
        UUID regA = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "ANDROID", tokenA, null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID regB = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "ANDROID", tokenB, null, "vi", "1.0.1", 1, 1L, true, null, now);

        UUID notifId = PushJobTestSupport.insertSystemNotification(
                jdbc, student.id(), "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề 2 máy"), now);
        UUID jobA = PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, student.id(), null, regA, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);
        UUID jobB = PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, student.id(), null, regB, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);

        AtomicInteger sentToA = new AtomicInteger();
        AtomicInteger sentToB = new AtomicInteger();
        fakeAndroidPushChannel.setSendHandler(msg -> {
            if (msg.token().equals(tokenA)) {
                sentToA.incrementAndGet();
                return java.util.concurrent.CompletableFuture.completedFuture(new PushOutcome.Accepted());
            }
            sentToB.incrementAndGet();
            return java.util.concurrent.CompletableFuture.completedFuture(PushOutcome.Retry.withoutDelay());
        });

        // Attempt 1: A accepted, B retry -> 1 accepted, 1 pending, 0 failed
        pushDispatcher.runOnce();
        assertCountsForNotification(notifId, 1, 1, 0);
        assertThat(sentToA.get()).isEqualTo(1);
        assertThat(sentToB.get()).isEqualTo(1);

        // Attempts 2..5 for B
        Duration[] waits = {Duration.ofSeconds(15), Duration.ofMinutes(1), Duration.ofMinutes(4), Duration.ofMinutes(16)};
        for (Duration wait : waits) {
            mutableClock.advance(wait);
            pushDispatcher.runOnce();
        }

        // Now 1 accepted, 0 pending, 1 failed (A never re-sent!)
        assertCountsForNotification(notifId, 1, 0, 1);
        assertThat(sentToA.get()).isEqualTo(1);
        assertThat(sentToB.get()).isEqualTo(5);

        PushJobRow rowA = PushJobTestSupport.findById(jdbc, jobA).orElseThrow();
        PushJobRow rowB = PushJobTestSupport.findById(jdbc, jobB).orElseThrow();
        assertThat(rowA.status()).isEqualTo("ACCEPTED");
        assertThat(rowA.finalReason()).isNull();
        assertThat(rowA.attempts()).isEqualTo(1);

        Set<String> validReasons = EnumSet.allOf(PushJobFailureReason.class).stream()
                .map(Enum::name)
                .collect(java.util.stream.Collectors.toSet());
        assertThat(rowB.status()).isEqualTo("FAILED");
        assertThat(rowB.finalReason()).isIn(validReasons).isEqualTo("RETRIES_EXHAUSTED");
        assertThat(rowB.attempts()).isEqualTo(5);

        assertThat(meterRegistry.find("thi360.push.pending").gauge()).isNotNull();
        assertThat(meterRegistry.find("thi360.push.jobs").tag("platform", "android").tag("outcome", "accepted").counter())
                .isNotNull();
    }

    @Test
    void sameNotificationTwoDevicesDeviceAAcceptedOnceWhileDeviceBExpiresAtDeadline() throws Exception {
        TestStudent student = createStudent("push-2dev-dl");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        Instant now = mutableClock.instant();

        String tokenA = PushDeviceTestSupport.mockToken();
        String tokenB = PushDeviceTestSupport.mockToken();
        UUID regA = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "ANDROID", tokenA, null, "vi", "1.0.1", 1, 1L, true, null, now);
        UUID regB = PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "ANDROID", tokenB, null, "vi", "1.0.1", 1, 1L, true, null, now);

        UUID notifId = PushJobTestSupport.insertSystemNotification(
                jdbc, student.id(), "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề 2 máy hết hạn"), now);
        UUID jobA = PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, student.id(), null, regA, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);
        UUID jobB = PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, student.id(), null, regB, 1, "ANDROID", now, now.plus(Duration.ofHours(1)), now);

        AtomicInteger sentToA = new AtomicInteger();
        AtomicInteger sentToB = new AtomicInteger();
        fakeAndroidPushChannel.setSendHandler(msg -> {
            if (msg.token().equals(tokenA)) {
                sentToA.incrementAndGet();
                return java.util.concurrent.CompletableFuture.completedFuture(new PushOutcome.Accepted());
            }
            sentToB.incrementAndGet();
            return java.util.concurrent.CompletableFuture.completedFuture(PushOutcome.Retry.withoutDelay());
        });

        pushDispatcher.runOnce();
        assertCountsForNotification(notifId, 1, 1, 0);
        assertThat(sentToA.get()).isEqualTo(1);
        assertThat(sentToB.get()).isEqualTo(1);

        mutableClock.advance(Duration.ofSeconds(15));
        pushDispatcher.runOnce();
        assertCountsForNotification(notifId, 1, 1, 0);
        assertThat(sentToA.get()).isEqualTo(1);
        assertThat(sentToB.get()).isEqualTo(2);

        mutableClock.setAt(now.plus(Duration.ofHours(1)).plusSeconds(1));
        pushDispatcher.runOnce();
        assertCountsForNotification(notifId, 1, 0, 1);
        assertThat(sentToA.get()).isEqualTo(1);
        assertThat(sentToB.get()).isEqualTo(2);

        pushDispatcher.runOnce();
        assertCountsForNotification(notifId, 1, 0, 1);
        assertThat(sentToA.get()).isEqualTo(1);
        assertThat(sentToB.get()).isEqualTo(2);

        PushJobRow rowA = PushJobTestSupport.findById(jdbc, jobA).orElseThrow();
        PushJobRow rowB = PushJobTestSupport.findById(jdbc, jobB).orElseThrow();
        assertThat(rowA.status()).isEqualTo("ACCEPTED");
        assertThat(rowA.finalReason()).isNull();
        assertThat(rowA.attempts()).isEqualTo(1);
        assertThat(rowB.status()).isEqualTo("FAILED");
        assertThat(rowB.finalReason()).isEqualTo("DEADLINE_EXCEEDED");
        assertThat(rowB.attempts()).isEqualTo(2);
    }

    private void assertCountsForNotification(UUID notifId, int accepted, int pending, int failed) {
        List<PushJobRow> rows = PushJobTestSupport.findByNotificationId(jdbc, notifId);
        assertThat(rows.stream().filter(r -> r.status().equals("ACCEPTED")).count()).isEqualTo(accepted);
        assertThat(rows.stream().filter(r -> r.status().equals("PENDING")).count()).isEqualTo(pending);
        assertThat(rows.stream().filter(r -> r.status().equals("FAILED")).count()).isEqualTo(failed);
    }

    private PushDispatcher buildRealDispatcher(PushProperties props, HttpClient httpClient) {
        ApnsJwtSigner signer = new ApnsJwtSigner(props.apns(), mutableClock);
        ApnsPushChannel apns = new ApnsPushChannel(props, signer, httpClient, objectMapper, mutableClock);
        FcmAccessTokenProvider tokenProvider = new FcmAccessTokenProvider(
                props.fcm(), props.requestTimeout(), httpClient, objectMapper, mutableClock);
        FcmPushChannel fcm = new FcmPushChannel(props, tokenProvider, httpClient, objectMapper, mutableClock);
        PushChannelRegistry registry = PushChannelRegistry.of(Map.of(
                PushChannel.Platform.IOS, apns,
                PushChannel.Platform.ANDROID, fcm));
        return new PushDispatcher(
                pushJobStore,
                pushDeviceDirectory,
                contentPort,
                registry,
                pushMetrics,
                workerProperties,
                transactionManager,
                mutableClock);
    }

    private UUID recordSystemNotification(UUID userId, String examName) {
        UUID attemptId = UUID.randomUUID();
        return new TransactionTemplate(transactionManager)
                .execute(status -> studentNotificationWriter.record(
                        userId, Kind.ESSAY_GRADED, "ESSAY_GRADED:" + attemptId, attemptId, Map.of("examName", examName)))
                .orElseThrow();
    }

    private UUID createJob(UUID userId, UUID regId, String platform, Instant now) throws Exception {
        UUID notifId = PushJobTestSupport.insertSystemNotification(
                jdbc, userId, "ESSAY_GRADED", UUID.randomUUID(), Map.of("examName", "Đề T3"), now);
        return PushJobTestSupport.insertPendingPushJob(
                jdbc, notifId, userId, null, regId, 1, platform, now, now.plus(Duration.ofHours(1)), now);
    }

    private TestStudent createStudent(String prefix) {
        TestStudent student = PushDeviceTestSupport.createStudentInDb(jdbc, prefix, "vi");
        createdUserIds.add(student.id());
        return student;
    }
}
