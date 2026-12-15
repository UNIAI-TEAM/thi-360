package vn.unicom.thi360.notification.announcement.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.notification.announcement.AnnouncementTestSupport;
import vn.unicom.thi360.notification.announcement.api.AnnouncementAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementTimingRequest;
import vn.unicom.thi360.notification.announcement.api.UpdateAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.application.AudienceResolver;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AnnouncementDispatchConcurrencyIT extends AbstractIntegrationTest {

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
    private MutableClock mutableClock;

    @Autowired
    private AnnouncementDispatcher announcementDispatcher;

    @Autowired
    private AudienceResolver audienceResolver;

    @MockitoSpyBean
    private AnnouncementDispatchStore dispatchStore;

    @MockitoSpyBean
    private AnnouncementNotificationSink notificationSink;

    @MockitoSpyBean
    private StudentDirectory studentDirectory;

    @MockitoSpyBean
    private ProductAudiencePort productAudiencePort;

    private CommerceTestFixtures fixtures;
    private final List<UUID> createdAnnouncements = new ArrayList<>();
    private final List<UUID> createdUsers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        reset(dispatchStore, notificationSink, studentDirectory, productAudiencePort);
        mutableClock.setAt(AnnouncementTestSupport.DEFAULT_NOW);
        fixtures = new CommerceTestFixtures(
                jdbc, objectMapper, catalogLookup, promotionRepository, testSecuritySupport, transactionManager);
    }

    @AfterEach
    void tearDown() {
        reset(dispatchStore, notificationSink, studentDirectory, productAudiencePort);
        mutableClock.reset();
        for (UUID id : new ArrayList<>(createdAnnouncements)) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE announcement_id = ?", id);
        }
        AnnouncementTestSupport.cleanupAnnouncements(jdbc, createdAnnouncements);
        createdAnnouncements.clear();
        AnnouncementDispatchTestSupport.cleanupOrdersAndUsersBulk(jdbc, transactionManager, createdUsers);
        fixtures.cleanup();
    }

    @Test
    void twoParallelWorkersDeliver1200RecipientsWithNoDuplicatesAndNoMisses() throws Exception {
        final int total = 1200;
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        Instant now = mutableClock.instant();
        List<UUID> users = AnnouncementDispatchTestSupport.bulkInsertStudents(jdbc, total, "cc1200", now);
        createdUsers.addAll(users);
        AnnouncementDispatchTestSupport.bulkInsertPaidOrders(jdbc, transactionManager, users, exam.examId(), now);

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Song song 1200", "Noi dung",
                null, null, null, null,
                "BUYERS", "EXAM", exam.examId(),
                "NOW", now, total, null);
        createdAnnouncements.add(announcementId);

        assertThat(announcementDispatcher.startDue()).isEqualTo(1);
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENDING");

        AnnouncementDispatcher workerA = newDispatcher();
        AnnouncementDispatcher workerB = newDispatcher();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> fA = pool.submit(() -> drainUntilSent(workerA, announcementId));
            Future<?> fB = pool.submit(() -> drainUntilSent(workerB, announcementId));
            fA.get(30, TimeUnit.SECONDS);
            fB.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENT");
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(total);
        Integer distinctUsers = jdbc.queryForObject(
                "SELECT COUNT(DISTINCT user_id) FROM attempt.student_notification WHERE announcement_id = ?",
                Integer.class,
                announcementId);
        assertThat(distinctUsers).isEqualTo(total);
    }

    @Test
    void workerBSkipsLockedSendingAnnouncementViaSkipLockedAndDoesNotMarkSentPrematurely() throws Exception {
        final int total = 700;
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        Instant now = mutableClock.instant();
        List<UUID> users = AnnouncementDispatchTestSupport.bulkInsertStudents(jdbc, total, "ccskip", now);
        createdUsers.addAll(users);
        AnnouncementDispatchTestSupport.bulkInsertPaidOrders(jdbc, transactionManager, users, exam.examId(), now);

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Skip locked 700", "Noi dung",
                null, null, null, null,
                "BUYERS", "EXAM", exam.examId(),
                "NOW", now, total, null);
        createdAnnouncements.add(announcementId);

        assertThat(announcementDispatcher.startDue()).isEqualTo(1);

        CountDownLatch workerAHoldsLock = new CountDownLatch(1);
        CountDownLatch releaseWorkerA = new CountDownLatch(1);
        AtomicBoolean interceptOnce = new AtomicBoolean(true);

        doAnswer(inv -> {
                    if (interceptOnce.compareAndSet(true, false)) {
                        workerAHoldsLock.countDown();
                        assertThat(releaseWorkerA.await(15, TimeUnit.SECONDS)).isTrue();
                        throw new CannotSerializeTransactionException(
                                "worker A rollback", new SQLException("rollback", "40001"));
                    }
                    return inv.callRealMethod();
                })
                .when(notificationSink)
                .insert(eq(announcementId), any(), anyList());

        AnnouncementDispatcher workerA = newDispatcher();
        AnnouncementDispatcher workerB = newDispatcher();

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> futureA = pool.submit(workerA::runOnce);
            assertThat(workerAHoldsLock.await(15, TimeUnit.SECONDS)).isTrue();

            // Worker B must skip locked announcement immediately via SKIP LOCKED and NOT mark SENT
            assertThat(workerB.runOnce()).isFalse();
            assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENDING");
            assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isZero();

            releaseWorkerA.countDown();
            assertThat(futureA.get(15, TimeUnit.SECONDS)).isFalse();
        } finally {
            pool.shutdownNow();
        }

        // After A rolled back, B picks up batch 1 (500): must stay SENDING (200 still missing)
        assertThat(workerB.runOnce()).isTrue();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENDING");
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(500);

        // Next cycle B finishes remaining 200 and marks SENT
        assertThat(workerB.runOnce()).isTrue();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENT");
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isEqualTo(total);
    }

    @Test
    void repeatableReadSnapshotFreezesAudienceAcrossMultipleResolvePages() throws Exception {
        final int seededCount = 1150;
        Instant now = mutableClock.instant();
        List<UUID> seeded = AnnouncementDispatchTestSupport.bulkInsertStudents(jdbc, seededCount, "ccsnap", now);
        createdUsers.addAll(seeded);

        List<UUID> sortedSeeded = jdbc.query(
                con -> {
                    var ps = con.prepareStatement(
                            "SELECT id FROM identity.user_account WHERE id = ANY(?) ORDER BY id ASC");
                    ps.setArray(1, con.createArrayOf("uuid", seeded.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> rs.getObject("id", UUID.class));
        UUID page2StudentToLock = sortedSeeded.getLast();
        UUID lateInsertedStudentId = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff");
        createdUsers.add(lateInsertedStudentId);

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Snapshot repeatable read", "Noi dung",
                null, null, null, null,
                "ALL_STUDENTS", null, null,
                "NOW", now, seededCount, null);
        createdAnnouncements.add(announcementId);

        AtomicBoolean mutatedAfterPage1 = new AtomicBoolean(false);
        ExecutorService sidePool = Executors.newSingleThreadExecutor();
        try {
            doAnswer(inv -> {
                        UUID afterCursor = inv.getArgument(0);
                        @SuppressWarnings("unchecked")
                        List<UUID> page = (List<UUID>) inv.callRealMethod();
                        if (afterCursor == null && mutatedAfterPage1.compareAndSet(false, true)) {
                            sidePool.submit(() -> {
                                        jdbc.update(
                                                "UPDATE identity.user_account SET status = 3 WHERE id = ?",
                                                page2StudentToLock);
                                        Timestamp ts = Timestamp.from(now);
                                        String uname = "ccsnap.late." + lateInsertedStudentId.toString().substring(0, 6);
                                        jdbc.update("""
                                                INSERT INTO identity.user_account (
                                                    id, code, username, username_normalized, full_name,
                                                    email, email_normalized, source, status, must_change_password,
                                                    preferred_locale, created_at, updated_at, version
                                                ) VALUES (?, 'SNLATE01', ?, ?, 'Late Student', ?, ?, 1, 2, false, 'vi', ?, ?, 0)
                                                """,
                                                lateInsertedStudentId, uname, uname, uname + "@thi360.test",
                                                uname + "@thi360.test", ts, ts);
                                    })
                                    .get(15, TimeUnit.SECONDS);
                        }
                        return page;
                    })
                    .when(studentDirectory)
                    .activeStudentIdsAfter(any(), anyInt());

            assertThat(announcementDispatcher.startDue()).isEqualTo(1);
        } finally {
            sidePool.shutdownNow();
        }

        assertThat(mutatedAfterPage1.get()).isTrue();
        Set<UUID> frozenRecipients = Set.copyOf(jdbc.queryForList(
                "SELECT user_id FROM notification.announcement_recipient WHERE announcement_id = ?",
                UUID.class,
                announcementId));
        assertThat(frozenRecipients)
                .as("student locked after page 1 must remain in REPEATABLE READ snapshot")
                .contains(page2StudentToLock);
        assertThat(frozenRecipients)
                .as("student added after page 1 must not appear in REPEATABLE READ snapshot")
                .doesNotContain(lateInsertedStudentId);
    }

    @Test
    void repeatableReadSnapshotFreezesBuyerAudienceAcrossConcurrentPurchaseAndLock() throws Exception {
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 1);
        Instant now = mutableClock.instant();
        TestStudent existingBuyer = PushDeviceTestSupport.createStudentInDb(jdbc, "ccbuy-old", "vi");
        TestStudent lateBuyer = PushDeviceTestSupport.createStudentInDb(jdbc, "ccbuy-new", "vi");
        createdUsers.add(existingBuyer.id());
        createdUsers.add(lateBuyer.id());
        AnnouncementDispatchTestSupport.bulkInsertPaidOrders(jdbc, transactionManager, List.of(existingBuyer.id()), exam.examId(), now);

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Snapshot buyers", "Noi dung",
                null, null, null, null,
                "BUYERS", "EXAM", exam.examId(),
                "NOW", now, 1, null);
        createdAnnouncements.add(announcementId);

        AtomicBoolean mutated = new AtomicBoolean(false);
        ExecutorService sidePool = Executors.newSingleThreadExecutor();
        try {
            doAnswer(inv -> {
                        @SuppressWarnings("unchecked")
                        List<UUID> buyerIds = (List<UUID>) inv.callRealMethod();
                        if (mutated.compareAndSet(false, true)) {
                            sidePool.submit(() -> {
                                        jdbc.update(
                                                "UPDATE identity.user_account SET status = 3 WHERE id = ?",
                                                existingBuyer.id());
                                        AnnouncementDispatchTestSupport.bulkInsertPaidOrders(
                                                jdbc, transactionManager, List.of(lateBuyer.id()), exam.examId(), now);
                                    })
                                    .get(15, TimeUnit.SECONDS);
                        }
                        return buyerIds;
                    })
                    .when(productAudiencePort)
                    .buyerIds(any(), eq(exam.examId()));

            assertThat(announcementDispatcher.startDue()).isEqualTo(1);
        } finally {
            sidePool.shutdownNow();
        }

        List<UUID> frozenRecipients = jdbc.queryForList(
                "SELECT user_id FROM notification.announcement_recipient WHERE announcement_id = ?",
                UUID.class,
                announcementId);
        assertThat(frozenRecipients).containsExactly(existingBuyer.id());
    }

    @Test
    void serializationFailure40001FromConcurrentEditDoesNotMarkFailedAndNextCycleRunsNewVersion() throws Exception {
        Instant now = mutableClock.instant();
        TestStudent studentV0 = PushDeviceTestSupport.createStudentInDb(jdbc, "cc40001-v0", "vi");
        TestStudent studentV1 = PushDeviceTestSupport.createStudentInDb(jdbc, "cc40001-v1", "vi");
        createdUsers.add(studentV0.id());
        createdUsers.add(studentV1.id());

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Ban v0", "Noi dung v0",
                null, null, null, null,
                "SELECTED", null, null,
                "NOW", now, 1, List.of(studentV0.id()));
        createdAnnouncements.add(announcementId);

        CountDownLatch snapshotTaken = new CountDownLatch(1);
        CountDownLatch editCommitted = new CountDownLatch(1);
        AtomicReference<Throwable> lockError = new AtomicReference<>();

        doAnswer(inv -> {
                    Object res = inv.callRealMethod();
                    snapshotTaken.countDown();
                    assertThat(editCommitted.await(15, TimeUnit.SECONDS)).isTrue();
                    return res;
                })
                .when(dispatchStore)
                .readScheduledVersion(eq(announcementId), any());

        doAnswer(inv -> {
                    try {
                        return inv.callRealMethod();
                    } catch (Throwable t) {
                        lockError.set(t);
                        throw t;
                    }
                })
                .when(dispatchStore)
                .lockScheduledForStart(eq(announcementId), any());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> startFuture = pool.submit(announcementDispatcher::startDue);
            assertThat(snapshotTaken.await(15, TimeUnit.SECONDS)).isTrue();

            UpdateAnnouncementRequest editReq = new UpdateAnnouncementRequest(
                    "Ban v1 sau sua",
                    "Noi dung v1",
                    null,
                    new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(studentV1.id())),
                    new AnnouncementTimingRequest(TimingMode.NOW, null),
                    0);
            mockMvc.perform(put("/api/v1/admin/announcements/" + announcementId)
                            .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(editReq)))
                    .andExpect(status().isOk());

            editCommitted.countDown();
            assertThat(startFuture.get(15, TimeUnit.SECONDS)).isZero();
        } finally {
            pool.shutdownNow();
        }

        assertThat(lockError.get())
                .as("PostgreSQL must raise 40001 serialization conflict on concurrent update under REPEATABLE READ")
                .isNotNull();
        assertThat(DispatchFailureClassifier.analyze("START", lockError.get()).failureCode())
                .isEqualTo("START_SQL_40001");

        var afterConflict = jdbc.queryForMap(
                "SELECT status, version, failure_code FROM notification.announcement WHERE id = ?",
                announcementId);
        assertThat(afterConflict.get("status")).isEqualTo("SCHEDULED");
        assertThat(afterConflict.get("version")).isEqualTo(1);
        assertThat(afterConflict.get("failure_code")).isNull();

        reset(dispatchStore);
        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(announcementDispatcher.runOnce()).isTrue();

        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENT");
        assertThat(jdbc.queryForList(
                "SELECT user_id FROM attempt.student_notification WHERE announcement_id = ?",
                UUID.class,
                announcementId))
                .containsExactly(studentV1.id());
        String payload = jdbc.queryForObject(
                "SELECT payload::text FROM attempt.student_notification WHERE announcement_id = ?",
                String.class,
                announcementId);
        assertThat(objectMapper.readTree(payload).path("title").asText()).isEqualTo("Ban v1 sau sua");
    }

    private AnnouncementDispatcher newDispatcher() {
        return new AnnouncementDispatcher(
                dispatchStore, audienceResolver, notificationSink, transactionManager, mutableClock);
    }

    private void drainUntilSent(AnnouncementDispatcher worker, UUID announcementId) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        while (System.nanoTime() < deadline) {
            if ("SENT".equals(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId))) {
                return;
            }
            if (!worker.runOnce()) {
                try {
                    TimeUnit.MILLISECONDS.sleep(20);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
