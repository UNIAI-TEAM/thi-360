package vn.unicom.thi360.notification.announcement.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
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
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport.TestStudent;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.notification.announcement.AnnouncementTestSupport;
import vn.unicom.thi360.notification.announcement.api.AnnouncementAudienceRequest;
import vn.unicom.thi360.notification.announcement.api.AnnouncementTimingRequest;
import vn.unicom.thi360.notification.announcement.api.CancelAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.api.UpdateAnnouncementRequest;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;
import vn.unicom.thi360.notification.announcement.infrastructure.AnnouncementJdbcRepository;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AnnouncementTestSupport.MutableClockConfig.class)
class AnnouncementEditRaceIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private SessionStore sessionStore;

    @Autowired
    private MutableClock mutableClock;

    @Autowired
    private AnnouncementDispatcher announcementDispatcher;

    @MockitoSpyBean
    private AnnouncementDispatchStore dispatchStore;

    @MockitoSpyBean
    private AnnouncementJdbcRepository announcementJdbcRepository;

    private final List<UUID> createdAnnouncements = new ArrayList<>();
    private final List<UUID> createdUsers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        reset(dispatchStore, announcementJdbcRepository);
        mutableClock.setAt(AnnouncementTestSupport.DEFAULT_NOW);
    }

    @AfterEach
    void tearDown() {
        reset(dispatchStore, announcementJdbcRepository);
        mutableClock.reset();
        for (UUID id : new ArrayList<>(createdAnnouncements)) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE announcement_id = ?", id);
        }
        AnnouncementTestSupport.cleanupAnnouncements(jdbc, createdAnnouncements);
        createdAnnouncements.clear();
        for (UUID userId : createdUsers) {
            sessionStore.deleteAllSessions(userId);
        }
        AnnouncementDispatchTestSupport.cleanupOrdersAndUsersBulk(jdbc, transactionManager, createdUsers);
    }

    @Test
    void editDuringStartDueWaitsOnRowLockThenReceives409AlreadyStartedAndOldAudienceIsDelivered() throws Exception {
        Instant now = mutableClock.instant();
        TestStudent oldRecipient = createStudent("race-a-old");
        TestStudent newRecipient = createStudent("race-a-new");

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Noi dung cu", "Chi tiet cu",
                null, null, null, null,
                "SELECTED", null, null,
                "NOW", now, 1, List.of(oldRecipient.id()));
        createdAnnouncements.add(announcementId);

        CountDownLatch startDueLockedRow = new CountDownLatch(1);
        CountDownLatch releaseStartDue = new CountDownLatch(1);
        AtomicReference<Integer> startDuePid = new AtomicReference<>();

        doAnswer(inv -> {
                    Object res = inv.callRealMethod();
                    startDuePid.set(PushDeviceTestSupport.currentBackendPid(dataSource));
                    startDueLockedRow.countDown();
                    assertThat(releaseStartDue.await(15, TimeUnit.SECONDS)).isTrue();
                    return res;
                })
                .when(dispatchStore)
                .lockScheduledForStart(eq(announcementId), any());

        UpdateAnnouncementRequest editReq = new UpdateAnnouncementRequest(
                "Noi dung moi",
                "Chi tiet moi",
                null,
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(newRecipient.id())),
                new AnnouncementTimingRequest(TimingMode.NOW, null),
                0);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> startFuture = pool.submit(announcementDispatcher::startDue);
            assertThat(startDueLockedRow.await(15, TimeUnit.SECONDS)).isTrue();

            Future<MvcResult> editFuture = pool.submit(() -> mockMvc.perform(
                            put("/api/v1/admin/announcements/" + announcementId)
                                    .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(editReq)))
                    .andReturn());

            assertThat(AnnouncementDispatchTestSupport.awaitAnyWaiterBlockedBy(
                            jdbc, startDuePid.get(), Duration.ofSeconds(10)))
                    .as("edit transaction must wait on startDue row lock")
                    .isTrue();
            assertThat(editFuture.isDone()).isFalse();

            releaseStartDue.countDown();
            assertThat(startFuture.get(15, TimeUnit.SECONDS)).isEqualTo(1);

            MvcResult editResult = editFuture.get(15, TimeUnit.SECONDS);
            assertThat(editResult.getResponse().getStatus()).isEqualTo(409);
            assertThat(objectMapper.readTree(editResult.getResponse().getContentAsString()).path("code").asText())
                    .isEqualTo("ANNOUNCEMENT_ALREADY_STARTED");
        } finally {
            pool.shutdownNow();
        }

        reset(dispatchStore);
        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("SENT");
        assertThat(jdbc.queryForList(
                "SELECT user_id FROM attempt.student_notification WHERE announcement_id = ?",
                UUID.class,
                announcementId))
                .containsExactly(oldRecipient.id());
        String payload = jdbc.queryForObject(
                "SELECT payload::text FROM attempt.student_notification WHERE announcement_id = ?",
                String.class,
                announcementId);
        assertThat(objectMapper.readTree(payload).path("title").asText()).isEqualTo("Noi dung cu");
    }

    @Test
    void editHoldingRowLockFirstCausesStartDueSkipLockedThenRunsNewVersionOrSkipsFutureSchedule() throws Exception {
        Instant now = mutableClock.instant();
        TestStudent oldRecipient = createStudent("race-b-old");
        TestStudent newRecipient = createStudent("race-b-new");

        // Sub-case 1: edit keeps timing NOW with updated audience -> SKIP LOCKED during edit, then runs new version
        UUID ann1 = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Truoc sua", "Cu",
                null, null, null, null,
                "SELECTED", null, null,
                "NOW", now, 1, List.of(oldRecipient.id()));
        createdAnnouncements.add(ann1);

        CountDownLatch editLocked1 = new CountDownLatch(1);
        CountDownLatch releaseEdit1 = new CountDownLatch(1);
        doAnswer(inv -> {
                    Object res = inv.callRealMethod();
                    editLocked1.countDown();
                    assertThat(releaseEdit1.await(15, TimeUnit.SECONDS)).isTrue();
                    return res;
                })
                .when(announcementJdbcRepository)
                .lockForUpdate(eq(ann1));

        UpdateAnnouncementRequest editNow = new UpdateAnnouncementRequest(
                "Sau sua NOW",
                "Moi",
                null,
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(newRecipient.id())),
                new AnnouncementTimingRequest(TimingMode.NOW, null),
                0);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<MvcResult> editFuture = pool.submit(() -> mockMvc.perform(
                            put("/api/v1/admin/announcements/" + ann1)
                                    .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(editNow)))
                    .andReturn());
            assertThat(editLocked1.await(15, TimeUnit.SECONDS)).isTrue();

            assertThat(announcementDispatcher.startDue()).isZero();
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM notification.announcement_recipient WHERE announcement_id = ?",
                    Integer.class,
                    ann1)).isZero();

            releaseEdit1.countDown();
            assertThat(editFuture.get(15, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }

        reset(announcementJdbcRepository);
        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(announcementDispatcher.runOnce()).isTrue();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, ann1)).isEqualTo("SENT");
        assertThat(jdbc.queryForList(
                "SELECT user_id FROM attempt.student_notification WHERE announcement_id = ?",
                UUID.class,
                ann1))
                .containsExactly(newRecipient.id());

        // Sub-case 2: edit moves scheduled_at into the future -> SKIP LOCKED during edit, next cycle does NOT start
        UUID ann2 = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Truoc doi gio", "Cu",
                null, null, null, null,
                "SELECTED", null, null,
                "NOW", now, 1, List.of(oldRecipient.id()));
        createdAnnouncements.add(ann2);

        CountDownLatch editLocked2 = new CountDownLatch(1);
        CountDownLatch releaseEdit2 = new CountDownLatch(1);
        doAnswer(inv -> {
                    Object res = inv.callRealMethod();
                    editLocked2.countDown();
                    assertThat(releaseEdit2.await(15, TimeUnit.SECONDS)).isTrue();
                    return res;
                })
                .when(announcementJdbcRepository)
                .lockForUpdate(eq(ann2));

        UpdateAnnouncementRequest editFutureReq = new UpdateAnnouncementRequest(
                "Doi sang tuong lai",
                "Moi",
                null,
                new AnnouncementAudienceRequest(AudienceType.SELECTED, null, List.of(newRecipient.id())),
                new AnnouncementTimingRequest(TimingMode.SCHEDULED, now.plus(Duration.ofHours(2))),
                0);

        ExecutorService pool2 = Executors.newSingleThreadExecutor();
        try {
            Future<MvcResult> editFuture = pool2.submit(() -> mockMvc.perform(
                            put("/api/v1/admin/announcements/" + ann2)
                                    .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(editFutureReq)))
                    .andReturn());
            assertThat(editLocked2.await(15, TimeUnit.SECONDS)).isTrue();

            assertThat(announcementDispatcher.startDue()).isZero();
            releaseEdit2.countDown();
            assertThat(editFuture.get(15, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
        } finally {
            pool2.shutdownNow();
        }

        reset(announcementJdbcRepository);
        assertThat(announcementDispatcher.startDue()).isZero();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, ann2)).isEqualTo("SCHEDULED");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.announcement_recipient WHERE announcement_id = ?",
                Integer.class,
                ann2)).isZero();
    }

    @Test
    void cancelWinningLeavesCancelledWithZeroRecipientsNotificationsAndPushJobs() throws Exception {
        Instant now = mutableClock.instant();
        TestStudent student = createStudent("race-c-stu");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student.id());
        PushDeviceTestSupport.insertDeviceRow(
                jdbc, UUID.randomUUID(), student.id(), sid, "ANDROID", PushDeviceTestSupport.mockToken(),
                null, "vi", "1.0.1", 1, 1L, true, null, now);

        UUID announcementId = AnnouncementDispatchTestSupport.insertAnnouncementSql(
                jdbc, "Huy thang", "Noi dung",
                null, null, null, null,
                "SELECTED", null, null,
                "NOW", now, 1, List.of(student.id()));
        createdAnnouncements.add(announcementId);

        CountDownLatch cancelLocked = new CountDownLatch(1);
        CountDownLatch releaseCancel = new CountDownLatch(1);
        doAnswer(inv -> {
                    Object res = inv.callRealMethod();
                    cancelLocked.countDown();
                    assertThat(releaseCancel.await(15, TimeUnit.SECONDS)).isTrue();
                    return res;
                })
                .when(announcementJdbcRepository)
                .lockForUpdate(eq(announcementId));

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<MvcResult> cancelFuture = pool.submit(() -> mockMvc.perform(
                            post("/api/v1/admin/announcements/" + announcementId + "/cancel")
                                    .with(asUser(Permissions.ANNOUNCEMENT_MODIFY))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(new CancelAnnouncementRequest(0))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"))
                    .andReturn());
            assertThat(cancelLocked.await(15, TimeUnit.SECONDS)).isTrue();

            assertThat(announcementDispatcher.startDue()).isZero();
            releaseCancel.countDown();
            cancelFuture.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        reset(announcementJdbcRepository);
        assertThat(announcementDispatcher.runOnce()).isFalse();
        assertThat(AnnouncementDispatchTestSupport.readStatus(jdbc, announcementId)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.announcement_recipient WHERE announcement_id = ?",
                Integer.class,
                announcementId)).isZero();
        assertThat(AnnouncementDispatchTestSupport.countNotifications(jdbc, announcementId)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification.push_job WHERE announcement_id = ?",
                Integer.class,
                announcementId)).isZero();
    }

    private TestStudent createStudent(String prefix) {
        TestStudent s = PushDeviceTestSupport.createStudentInDb(jdbc, prefix, "vi");
        createdUsers.add(s.id());
        return s;
    }
}
