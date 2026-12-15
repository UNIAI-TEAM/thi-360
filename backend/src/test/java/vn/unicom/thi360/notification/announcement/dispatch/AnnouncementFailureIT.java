package vn.unicom.thi360.notification.announcement.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.notification.announcement.AnnouncementTestSupport;
import vn.unicom.thi360.notification.announcement.api.AnnouncementAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementTimingRequest;
import vn.unicom.thi360.notification.announcement.api.UpdateAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.application.AudienceResolver;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.notification.push.FakePushChannel;
import vn.unicom.thi360.notification.push.PushJobTestSupport;
import vn.unicom.thi360.notification.push.PushTestConfig;
import vn.unicom.thi360.notification.push.application.PushDispatcher;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore;
import vn.unicom.thi360.shared.push.PushOutcome;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(PushTestConfig.class)
class AnnouncementFailureIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CatalogLookup catalogLookup;

    @Autowired
    private PromotionRepository promotionRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private SessionStore sessionStore;

    @Autowired
    private MutableClock mutableClock;

    @Autowired
    private AnnouncementDispatcher announcementDispatcher;

    @Autowired
    private PushDispatcher pushDispatcher;

    @Autowired
    private FakePushChannel fakeIosPushChannel;

    @Autowired
    private FakePushChannel fakeAndroidPushChannel;

    @MockitoSpyBean
    private AnnouncementDispatchStore dispatchStore;

    @MockitoSpyBean
    private AudienceResolver audienceResolver;

    @MockitoSpyBean
    private AnnouncementNotificationSink notificationSink;

    @MockitoSpyBean
    private PushJobStore pushJobStore;

    private CommerceTestFixtures fixtures;
    private final List<UUID> createdAnnouncements = new ArrayList<>();
    private final List<UUID> createdUsers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        reset(dispatchStore, audienceResolver, notificationSink, pushJobStore);
        mutableClock.setAt(PushTestConfig.DEFAULT_START);
        fakeIosPushChannel.reset();
        fakeAndroidPushChannel.reset();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
        fixtures = new CommerceTestFixtures(
                jdbc, objectMapper, catalogLookup, promotionRepository, testSecuritySupport, transactionManager);
    }

    @AfterEach
    void tearDown() {
        reset(dispatchStore, audienceResolver, notificationSink, pushJobStore);
        mutableClock.reset();
        PushJobTestSupport.deleteAllPushJobs(jdbc);
        for (UUID id : new ArrayList<>(createdAnnouncements)) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE announcement_id = ?", id);
        }
        AnnouncementTestSupport.cleanupAnnouncements(jdbc, createdAnnouncements);
        createdAnnouncements.clear();
        for (UUID userId : createdUsers) {
            sessionStore.deleteAllSessions(userId);
        }
        AnnouncementDispatchTestSupport.cleanupOrdersAndUsersBulk(jdbc, transactionManager, createdUsers);
        fixtures.cleanup();
    }

    @Test
    void permanentStartFailureMarksFailedOnlyIfVersionMatchesAndNeverOverwritesWinningEdit() throws Exception {
        Instant now = mutableClock.instant();
        TestStudent s1 = createStudent("fail-start-1");
        TestStudent s2 = createStudent("fail-start-2");

        // Sub-case 1: no concurrent edit -> SCHEDULED -> FAILED with failure_code and started_at = null
        UUID ann1 = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Loi chot 1", "Noi dung",
                null, null, null, null,
                "SELECTED", null, null,
                "NOW", now, 1, List.of(s1.id()));
        createdAnnouncements.add(ann1);

        doThrow(new DataIntegrityViolationException("check", new SQLException("check violation", "23514")))
                .when(audienceResolver)
                .resolveInBatches(any(), anyInt(), any());

        assertThat(announcementDispatcher.startDue()).isZero();
        var row1 = jdbc.queryForMap(
                "SELECT status, version, failure_code, started_at, finished_at, recipient_count FROM notification.announcement WHERE id = ?",
                ann1);
        assertThat(row1.get("status")).isEqualTo("FAILED");
        assertThat(row1.get("version")).isEqualTo(1);
        assertThat(row1.get("failure_code")).isEqualTo("START_SQL_23514");
        assertThat(row1.get("started_at")).isNull();
        assertThat(row1.get("finished_at")).isNotNull();
        assertThat(row1.get("recipient_count")).isNull();

        // Sub-case 2: edit wins before markFailed runs -> 0 rows updated, edit stays SCHEDULED v1
        reset(audienceResolver, dispatchStore);
        UUID ann2 = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Loi chot bi sua de", "Noi dung",
                null, null, null, null,
                "SELECTED", null, null,
                "NOW", now, 1, List.of(s1.id()));
        createdAnnouncements.add(ann2);

        doThrow(new DataIntegrityViolationException("check", new SQLException("check violation", "23514")))
                .when(audienceResolver)
                .resolveInBatches(any(), anyInt(), any());

        CountDownLatch beforeMarkFailed = new CountDownLatch(1);
        CountDownLatch releaseMarkFailed = new CountDownLatch(1);
        AtomicInteger markFailedResult = new AtomicInteger(-1);

        doAnswer(inv -> {
                    beforeMarkFailed.countDown();
                    assertThat(releaseMarkFailed.await(15, TimeUnit.SECONDS)).isTrue();
                    int updated = (Integer) inv.callRealMethod();
                    markFailedResult.set(updated);
                    return updated;
                })
                .when(dispatchStore)
                .markFailedIfStatusAndVersion(eq(ann2), eq(AnnouncementStatus.SCHEDULED), eq(0), anyString(), any());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> startFuture = pool.submit(announcementDispatcher::startDue);
            assertThat(beforeMarkFailed.await(15, TimeUnit.SECONDS)).isTrue();

            UpdateAnnouncementRequest editReq = new UpdateAnnouncementRequest(
                    "Sua thang truoc",
                    "Moi",
                    null,
                    new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(s2.id())),
                    new AnnouncementTimingRequest(TimingMode.NOW, null),
                    0);
            mockMvc.perform(put("/api/v1/admin/announcements/" + ann2)
                            .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(editReq)))
                    .andExpect(status().isOk());

            releaseMarkFailed.countDown();
            assertThat(startFuture.get(15, TimeUnit.SECONDS)).isZero();
        } finally {
            pool.shutdownNow();
        }

        assertThat(markFailedResult.get()).isZero();
        var row2 = jdbc.queryForMap(
                "SELECT status, version, failure_code, title FROM notification.announcement WHERE id = ?",
                ann2);
        assertThat(row2.get("status")).isEqualTo("SCHEDULED");
        assertThat(row2.get("version")).isEqualTo(1);
        assertThat(row2.get("failure_code")).isNull();
        assertThat(row2.get("title")).isEqualTo("Sua thang truoc");
    }

    @Test
    void permanentBatchFailure23514MarksSendingFailedPreservingRecipientCountAndDeliveredRows() {
        final int total = 700;
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        Instant now = mutableClock.instant();
        List<UUID> users = AnnouncementDispatchTestSupport.bulkInsertStudents(jdbc, total, "failb", now);
        createdUsers.addAll(users);
        AnnouncementDispatchTestSupport.bulkInsertPaidOrders(jdbc, transactionManager, users, exam.examId(), now);

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Loi lo 2", "Noi dung",
                null, null, null, null,
                "BUYERS", "EXAM", exam.examId(),
                "NOW", now, total, null);
        createdAnnouncements.add(announcementId);

        assertThat(announcementDispatcher.startDue()).isEqualTo(1);
        assertThat(announcementDispatcher.deliverBatch(announcementId)).isTrue();
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(500);

        doThrow(new DataIntegrityViolationException("check", new SQLException("check violation", "23514")))
                .when(notificationSink)
                .insert(eq(announcementId), any(), anyList());

        assertThat(announcementDispatcher.deliverBatch(announcementId)).isFalse();

        var row = jdbc.queryForMap(
                "SELECT status, version, recipient_count, failure_code, started_at, finished_at FROM notification.announcement WHERE id = ?",
                announcementId);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("version")).isEqualTo(3);
        assertThat(row.get("recipient_count")).isEqualTo(total);
        assertThat(row.get("failure_code")).isEqualTo("DELIVER_SQL_23514");
        assertThat(row.get("started_at")).isNotNull();
        assertThat(row.get("finished_at")).isNotNull();
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(500);
    }

    @Test
    void stalePermanentFailureFromWorkerADoesNotOverwriteBatchProgressMadeByWorkerB() throws Exception {
        final int total = 1200;
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        Instant now = mutableClock.instant();
        List<UUID> users = AnnouncementDispatchTestSupport.bulkInsertStudents(jdbc, total, "failst", now);
        createdUsers.addAll(users);
        AnnouncementDispatchTestSupport.bulkInsertPaidOrders(jdbc, transactionManager, users, exam.examId(), now);

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Loi tre worker A", "Noi dung",
                null, null, null, null,
                "BUYERS", "EXAM", exam.examId(),
                "NOW", now, total, null);
        createdAnnouncements.add(announcementId);

        assertThat(announcementDispatcher.startDue()).isEqualTo(1);

        AtomicReference<Thread> workerAThread = new AtomicReference<>();
        CountDownLatch beforeWorkerAMarkFailed = new CountDownLatch(1);
        CountDownLatch releaseWorkerAMarkFailed = new CountDownLatch(1);
        AtomicInteger markFailedRows = new AtomicInteger(-1);

        doAnswer(inv -> {
                    if (Thread.currentThread() == workerAThread.get()) {
                        throw new DataIntegrityViolationException(
                                "check", new SQLException("check violation", "23514"));
                    }
                    return inv.callRealMethod();
                })
                .when(notificationSink)
                .insert(eq(announcementId), any(), anyList());

        doAnswer(inv -> {
                    beforeWorkerAMarkFailed.countDown();
                    assertThat(releaseWorkerAMarkFailed.await(15, TimeUnit.SECONDS)).isTrue();
                    int updated = (Integer) inv.callRealMethod();
                    markFailedRows.set(updated);
                    return updated;
                })
                .when(dispatchStore)
                .markFailedIfStatusAndVersion(eq(announcementId), eq(AnnouncementStatus.SENDING), eq(1), anyString(), any());

        AnnouncementDispatcher workerA = new AnnouncementDispatcher(
                dispatchStore, audienceResolver, notificationSink, transactionManager, mutableClock);
        AnnouncementDispatcher workerB = new AnnouncementDispatcher(
                dispatchStore, audienceResolver, notificationSink, transactionManager, mutableClock);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> futureA = pool.submit(() -> {
                workerAThread.set(Thread.currentThread());
                return workerA.deliverBatch(announcementId);
            });
            assertThat(beforeWorkerAMarkFailed.await(15, TimeUnit.SECONDS)).isTrue();

            // Worker B delivers batch 1 (500 rows), advancing version 1 -> 2 while remaining SENDING (700 left)
            assertThat(workerB.deliverBatch(announcementId)).isTrue();
            assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENDING");
            assertThat(jdbc.queryForObject(
                    "SELECT version FROM notification.announcement WHERE id = ?", Integer.class, announcementId))
                    .isEqualTo(2);

            releaseWorkerAMarkFailed.countDown();
            assertThat(futureA.get(15, TimeUnit.SECONDS)).isFalse();
        } finally {
            pool.shutdownNow();
        }

        assertThat(markFailedRows.get()).isZero();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENDING");
        assertThat(jdbc.queryForObject(
                "SELECT failure_code FROM notification.announcement WHERE id = ?", String.class, announcementId))
                .isNull();

        reset(notificationSink, dispatchStore);
        while (workerB.runOnce()) {
            // drain remaining batches
        }
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENT");
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(total);
    }

    @Test
    void tenConsecutiveTransientErrorsKeepSendingAndThenCompleteToSent() {
        Instant now = mutableClock.instant();
        TestStudent s1 = createStudent("fail-tr-1");
        TestStudent s2 = createStudent("fail-tr-2");
        TestStudent s3 = createStudent("fail-tr-3");

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Loi tam 10 lan", "Noi dung",
                null, null, null, null,
                "SELECTED", null, null,
                "NOW", now, 3, List.of(s1.id(), s2.id(), s3.id()));
        createdAnnouncements.add(announcementId);

        assertThat(announcementDispatcher.startDue()).isEqualTo(1);

        AtomicInteger attempts = new AtomicInteger();
        doAnswer(inv -> {
                    int attempt = attempts.incrementAndGet();
                    if (attempt <= 10) {
                        if (attempt % 2 == 1) {
                            throw new CannotSerializeTransactionException(
                                    "40001 #" + attempt, new SQLException("serialization", "40001"));
                        }
                        throw new PessimisticLockingFailureException(
                                "55P03 #" + attempt, new SQLException("lock not available", "55P03"));
                    }
                    return inv.callRealMethod();
                })
                .when(notificationSink)
                .insert(eq(announcementId), any(), anyList());

        for (int i = 1; i <= 10; i++) {
            assertThat(announcementDispatcher.runOnce()).isFalse();
            assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENDING");
            assertThat(jdbc.queryForObject(
                    "SELECT failure_code FROM notification.announcement WHERE id = ?", String.class, announcementId))
                    .isNull();
            assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isZero();
        }

        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENT");
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(3);
    }

    @Test
    void transientPushJobInsertFailureRollsBackEntireBatchAndRetryDeliversAllWithoutDuplicates() {
        Instant now = mutableClock.instant();
        TestStudent s1 = createStudent("fail-pj-1");
        TestStudent s2 = createStudent("fail-pj-2");
        TestStudent s3 = createStudent("fail-pj-3");

        for (TestStudent s : List.of(s1, s2, s3)) {
            String sid = PushDeviceTestSupport.createMobileSession(sessionStore, s.id());
            PushDeviceTestSupport.insertDeviceRow(
                    jdbc, UUID.randomUUID(), s.id(), sid, "ANDROID", PushDeviceTestSupport.mockToken(),
                    null, "vi", "1.0.1", 1, 1L, true, null, now);
        }

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Rollback push_job", "Noi dung",
                null, null, null, null,
                "SELECTED", null, null,
                "NOW", now, 3, List.of(s1.id(), s2.id(), s3.id()));
        createdAnnouncements.add(announcementId);

        assertThat(announcementDispatcher.startDue()).isEqualTo(1);

        AtomicInteger calls = new AtomicInteger();
        doAnswer(inv -> {
                    if (calls.incrementAndGet() == 1) {
                        throw new CannotSerializeTransactionException(
                                "push_job transient", new SQLException("serialization", "40001"));
                    }
                    return inv.callRealMethod();
                })
                .when(pushJobStore)
                .insertBatch(anyList());

        assertThat(announcementDispatcher.deliverBatch(announcementId)).isFalse();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENDING");
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.announcement_recipient WHERE announcement_id = ? AND notification_id IS NOT NULL",
                Integer.class,
                announcementId)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.push_job WHERE announcement_id = ?",
                Integer.class,
                announcementId)).isZero();

        assertThat(announcementDispatcher.deliverBatch(announcementId)).isTrue();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENT");
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.push_job WHERE announcement_id = ?",
                Integer.class,
                announcementId)).isEqualTo(3);
    }

    @Test
    void pushChannelFailureDoesNotMarkAnnouncementFailed() {
        Instant now = mutableClock.instant();
        TestStudent s1 = createStudent("fail-ch-1");
        TestStudent s2 = createStudent("fail-ch-2");

        String sid1 = PushDeviceTestSupport.createMobileSession(sessionStore, s1.id());
        String sid2 = PushDeviceTestSupport.createMobileSession(sessionStore, s2.id());
        PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), s1.id(), sid1, "IOS", PushDeviceTestSupport.mockToken(),
                "development", "vi", "1.0.1", 1, 1L, true, null, now);
        PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), s2.id(), sid2, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Kenh push loi", "Thong bao van SENT",
                null, null, null, null,
                "SELECTED", null, null,
                "NOW", now, 2, List.of(s1.id(), s2.id()));
        createdAnnouncements.add(announcementId);

        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENT");

        fakeIosPushChannel.setOutcome(new PushOutcome.Failed(PushOutcome.FailureReason.CHANNEL_CONFIG));
        fakeAndroidPushChannel.setOutcome(new PushOutcome.TokenInvalid());
        mutableClock.setAt(PushJobTestSupport.dbNow(jdbc).plusSeconds(1));

        assertThat(pushDispatcher.runOnce()).isEqualTo(2);

        Integer failedJobs = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.push_job WHERE announcement_id = ? AND status = 'FAILED'",
                Integer.class,
                announcementId);
        assertThat(failedJobs).isEqualTo(2);

        var row = jdbc.queryForMap(
                "SELECT status, failure_code FROM notification.announcement WHERE id = ?",
                announcementId);
        assertThat(row.get("status")).isEqualTo("SENT");
        assertThat(row.get("failure_code")).isNull();
    }

    private TestStudent createStudent(String prefix) {
        TestStudent s = PushDeviceTestSupport.createStudentInDb(jdbc, prefix, "vi");
        createdUsers.add(s.id());
        return s;
    }
}
