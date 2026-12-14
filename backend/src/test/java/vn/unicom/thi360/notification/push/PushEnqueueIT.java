package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.api.AttemptChoiceController.ConfirmPartChoiceRequest;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayGradeRepository;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter.Kind;
import vn.unicom.thi360.attempt.spi.AnnouncementContent;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;
import vn.unicom.thi360.attempt.spi.StudentNotificationListener;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.identity.push.PushDeviceTestSupport;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.notification.push.PushJobTestSupport.PushJobRow;
import vn.unicom.thi360.notification.push.application.PushDispatcher;
import vn.unicom.thi360.notification.push.application.PushJobEnqueuer;
import vn.unicom.thi360.notification.push.application.PushWorker;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore.NewPushJob;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.push.PushOutcome;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@ActiveProfiles(value = {"api", "test"}, inheritProfiles = false)
@Import(PushTestConfig.class)
class PushEnqueueIT extends AbstractIntegrationTest {

    @DynamicPropertySource
    static void dsDatabase(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.useDatabase(registry, POSTGRES);
    }

    @Autowired private ApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private PublishedExamPort publishedExamPort;
    @Autowired private AttemptRepository attemptRepository;
    @Autowired private AttemptPartRepository attemptPartRepository;
    @Autowired private AttemptItemRepository attemptItemRepository;
    @Autowired private EssayGradeRepository essayGradeRepository;
    @Autowired private StudentNotificationWriter studentNotificationWriter;
    @Autowired private AnnouncementNotificationSink announcementNotificationSink;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private SessionStore sessionStore;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private PushDispatcher pushDispatcher;
    @Autowired private FakePushChannel fakeIosPushChannel;
    @Autowired private FakePushChannel fakeAndroidPushChannel;

    @MockitoSpyBean private PushJobStore pushJobStore;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdRoleIds = new ArrayList<>();
    private final List<UUID> createdAnnouncementIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        AttemptTestFixtures.bindJdbc(jdbc);
        AttemptTestFixtures.ensureDsBuilt(context);
        mutableClock.setAt(PushTestConfig.DEFAULT_START);
        fakeIosPushChannel.reset();
        fakeAndroidPushChannel.reset();
        reset(pushJobStore);
        PushJobTestSupport.deleteAllPushJobs(jdbc);
    }

    @AfterEach
    void tearDown() {
        reset(pushJobStore);
        PushJobTestSupport.deleteAllPushJobs(jdbc);
        for (UUID annId : createdAnnouncementIds) {
            jdbc.update("DELETE FROM notification.announcement WHERE id = ?", annId);
        }
        createdAnnouncementIds.clear();
        for (UUID userId : createdUserIds) {
            try {
                sessionStore.deleteAllSessions(userId);
            } catch (RuntimeException ignored) {
            }
            jdbc.update("DELETE FROM identity.push_device WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_permission WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM identity.user_role WHERE user_id = ?", userId);
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUserIds.clear();
        for (UUID roleId : createdRoleIds) {
            jdbc.update("DELETE FROM identity.role_permission WHERE role_id = ?", roleId);
            jdbc.update("DELETE FROM identity.role WHERE id = ?", roleId);
        }
        createdRoleIds.clear();
    }

    @Test
    void gradingCreatesOneJobPerActiveDevice() throws Exception {
        assertThat(context.getBeansOfType(PushWorker.class)).isEmpty();
        Map<String, StudentNotificationListener> listeners =
                context.getBeansOfType(StudentNotificationListener.class);
        assertThat(listeners).hasSize(1);
        assertThat(listeners.values().iterator().next()).isInstanceOf(PushJobEnqueuer.class);

        UUID student = createStudent("push-enq-2dev");
        UUID grader = createEligibleGrader("push-enq-g1");
        String sid1 = PushDeviceTestSupport.createMobileSession(sessionStore, student);
        String sid2 = PushDeviceTestSupport.createMobileSession(sessionStore, student);

        UUID regIos = PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                student,
                sid1,
                "IOS",
                PushDeviceTestSupport.mockToken(),
                "development",
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                mutableClock.instant());
        UUID regAndroid = PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                student,
                sid2,
                "ANDROID",
                PushDeviceTestSupport.mockToken(),
                null,
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                mutableClock.instant());
        PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                student,
                "dead-sid",
                "ANDROID",
                PushDeviceTestSupport.mockToken(),
                null,
                "vi",
                "1.0.1",
                1,
                1L,
                false,
                "UNREGISTERED",
                mutableClock.instant());

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài tự luận kiểm lập việc push</p>");
        assertThat(performClaim(asModifyOnly(grader), sub.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinalize(
                        asModifyOnly(grader),
                        sub.essayItemId(),
                        new FinalizeEssayRequest(null, null, new BigDecimal("8.50"), "Tốt"))
                .getResponse()
                .getStatus())
                .isEqualTo(200);

        List<UUID> notifIds = jdbc.queryForList(
                "SELECT id FROM attempt.student_notification WHERE user_id = ? AND kind = 'ESSAY_GRADED'",
                UUID.class,
                student);
        assertThat(notifIds).hasSize(1);
        UUID notificationId = notifIds.getFirst();

        List<PushJobRow> jobs = PushJobTestSupport.findByNotificationId(jdbc, notificationId);
        assertThat(jobs)
                .as("expected 2 push jobs for 2 active devices")
                .hasSize(2);
        assertThat(jobs).extracting(PushJobRow::registrationId).containsExactlyInAnyOrder(regIos, regAndroid);
        assertThat(jobs).allSatisfy(job -> {
            assertThat(job.userId()).isEqualTo(student);
            assertThat(job.announcementId()).isNull();
            assertThat(job.status()).isEqualTo("PENDING");
            assertThat(job.attempts()).isZero();
            assertThat(job.deadlineAt()).isEqualTo(job.createdAt().plus(Duration.ofHours(1)));
            assertThat(job.nextAttemptAt()).isEqualTo(job.createdAt());
            assertThat(job.claimToken()).isNull();
            assertThat(job.finalReason()).isNull();
        });

        // Replay with same source_key creates no new notification and no new push jobs
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> studentNotificationWriter.record(
                student,
                Kind.ESSAY_GRADED,
                "ESSAY_GRADED:" + sub.attemptId(),
                sub.attemptId(),
                Map.of("examName", "Dup")));
        assertThat(PushJobTestSupport.findByUserId(jdbc, student)).hasSize(2);
    }

    @Test
    void studentWithoutActiveDevicesGetsBellNotificationAndZeroPushJobs() throws Exception {
        UUID student = createStudent("push-enq-0dev");
        UUID grader = createEligibleGrader("push-enq-g2");

        EssaySubmission sub = submitBcaEssay(student, "<p>Không có thiết bị</p>");
        assertThat(performClaim(asModifyOnly(grader), sub.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinalize(
                        asModifyOnly(grader),
                        sub.essayItemId(),
                        new FinalizeEssayRequest(null, null, new BigDecimal("9.00"), "OK"))
                .getResponse()
                .getStatus())
                .isEqualTo(200);

        Integer notifCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE user_id = ? AND kind = 'ESSAY_GRADED'",
                Integer.class,
                student);
        assertThat(notifCount).isEqualTo(1);
        assertThat(PushJobTestSupport.findByUserId(jdbc, student)).isEmpty();
    }

    @Test
    void channelFailuresDoNotAlterBellNotificationOrAnnouncement() {
        UUID student = createStudent("push-enq-chanfail");
        String sid = PushDeviceTestSupport.createMobileSession(sessionStore, student);
        PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                student,
                sid,
                "ANDROID",
                PushDeviceTestSupport.mockToken(),
                null,
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                mutableClock.instant());

        UUID announcementId = insertStubAnnouncement(student, "Tin kiểm lỗi kênh", "Nội dung kiểm");
        Map<UUID, UUID> inserted = announcementNotificationSink.insert(
                announcementId, new AnnouncementContent("Tin kiểm lỗi kênh", "Nội dung kiểm", null), List.of(student));
        UUID notificationId = inserted.get(student);
        assertThat(notificationId).isNotNull();

        fakeAndroidPushChannel.setOutcome(new PushOutcome.Failed(PushOutcome.FailureReason.PAYLOAD_REJECTED));
        mutableClock.setAt(PushJobTestSupport.dbNow(jdbc).plusSeconds(1));
        pushDispatcher.runOnce();

        List<PushJobRow> jobs = PushJobTestSupport.findByNotificationId(jdbc, notificationId);
        assertThat(jobs).hasSize(1);
        assertThat(jobs.getFirst().status()).isEqualTo("FAILED");
        assertThat(jobs.getFirst().finalReason()).isEqualTo("PAYLOAD_REJECTED");

        Integer bellCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE id = ?", Integer.class, notificationId);
        assertThat(bellCount).isEqualTo(1);
        String annStatus = jdbc.queryForObject(
                "SELECT status FROM notification.announcement WHERE id = ?", String.class, announcementId);
        assertThat(annStatus).isEqualTo("SENDING");
    }

    @Test
    void sqlFailureDuringJobInsertRollsBackNotificationAndGradingAndRetrySucceeds() throws Exception {
        UUID student = createStudent("push-enq-rb");
        UUID grader = createEligibleGrader("push-enq-g3");
        String sid1 = PushDeviceTestSupport.createMobileSession(sessionStore, student);
        String sid2 = PushDeviceTestSupport.createMobileSession(sessionStore, student);

        PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                student,
                sid1,
                "IOS",
                PushDeviceTestSupport.mockToken(),
                "development",
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                mutableClock.instant());
        PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                student,
                sid2,
                "ANDROID",
                PushDeviceTestSupport.mockToken(),
                null,
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                mutableClock.instant());

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm rollback Q-6</p>");
        assertThat(performClaim(asModifyOnly(grader), sub.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);

        doAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    List<NewPushJob> jobs = (List<NewPushJob>) inv.getArgument(0);
                    assertThat(jobs).hasSize(2);
                    new PushJobStore(jdbc).insertBatch(jobs.subList(0, 1));
                    throw new DataIntegrityViolationException("simulated push_job insert failure");
                })
                .when(pushJobStore)
                .insertBatch(anyList());

        MvcResult failedFinalize = performFinalize(
                asModifyOnly(grader),
                sub.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("7.50"), "Lỗi"));
        assertThat(failedFinalize.getResponse().getStatus()).isEqualTo(500);

        Integer notifAfterRollback = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE user_id = ? AND kind = 'ESSAY_GRADED'",
                Integer.class,
                student);
        assertThat(notifAfterRollback).isZero();
        assertThat(PushJobTestSupport.findByUserId(jdbc, student)).isEmpty();
        EssayGrade grade = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(sub.essayItemId())
                .orElseThrow();
        assertThat(grade.getState()).isEqualTo(EssayGradeState.DRAFT);

        // Retry grading finalize after removing failure -> 1 bell row + 2 push jobs
        reset(pushJobStore);
        MvcResult retryFinalize = performFinalize(
                asModifyOnly(grader),
                sub.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("7.50"), "OK"));
        assertThat(retryFinalize.getResponse().getStatus()).isEqualTo(200);

        Integer notifAfterRetry = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE user_id = ? AND kind = 'ESSAY_GRADED'",
                Integer.class,
                student);
        assertThat(notifAfterRetry).isEqualTo(1);
        assertThat(PushJobTestSupport.findByUserId(jdbc, student)).hasSize(2);
    }

    @Test
    void enqueueUsesDatabaseTransactionNowAndFixedOneHourDeadlineAcrossClockShift() {
        UUID student = createStudent("push-enq-pgnow");
        String sid1 = PushDeviceTestSupport.createMobileSession(sessionStore, student);
        String sid2 = PushDeviceTestSupport.createMobileSession(sessionStore, student);
        Instant deviceCreated = mutableClock.instant();
        PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                student,
                sid1,
                "IOS",
                PushDeviceTestSupport.mockToken(),
                "development",
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                deviceCreated);
        PushDeviceTestSupport.insertDeviceRow(
                jdbc,
                UUID.randomUUID(),
                student,
                sid2,
                "ANDROID",
                PushDeviceTestSupport.mockToken(),
                null,
                "vi",
                "1.0.1",
                1,
                1L,
                true,
                null,
                deviceCreated);

        mutableClock.setAt(Instant.parse("2020-01-01T00:00:00Z"));

        record TxResult(Instant txNow, UUID notif1, UUID notif2) {}
        TxResult result = new TransactionTemplate(transactionManager).execute(status -> {
            Instant txNow = jdbc.queryForObject("SELECT now()", OffsetDateTime.class).toInstant();
            UUID attempt1 = UUID.randomUUID();
            UUID notif1 = studentNotificationWriter
                    .record(student, Kind.ESSAY_GRADED, "PG_NOW_1:" + attempt1, attempt1, Map.of("examName", "Đề 1"))
                    .orElseThrow();
            mutableClock.advance(Duration.ofSeconds(45));
            UUID attempt2 = UUID.randomUUID();
            UUID notif2 = studentNotificationWriter
                    .record(student, Kind.ESSAY_GRADED, "PG_NOW_2:" + attempt2, attempt2, Map.of("examName", "Đề 2"))
                    .orElseThrow();
            return new TxResult(txNow, notif1, notif2);
        });

        assertThat(result).isNotNull();
        List<PushJobRow> jobs1 = PushJobTestSupport.findByNotificationId(jdbc, result.notif1());
        List<PushJobRow> jobs2 = PushJobTestSupport.findByNotificationId(jdbc, result.notif2());
        assertThat(jobs1).hasSize(2);
        assertThat(jobs2).hasSize(2);

        List<PushJobRow> allJobs = new ArrayList<>(4);
        allJobs.addAll(jobs1);
        allJobs.addAll(jobs2);
        assertThat(allJobs).allSatisfy(job -> {
            assertThat(job.createdAt())
                    .as("created_at must equal PostgreSQL transaction now()")
                    .isEqualTo(result.txNow());
            assertThat(job.deadlineAt())
                    .as("deadline_at must equal PostgreSQL transaction now() + 1 hour")
                    .isEqualTo(result.txNow().plus(Duration.ofHours(1)));
            assertThat(job.nextAttemptAt())
                    .as("next_attempt_at must equal PostgreSQL transaction now()")
                    .isEqualTo(result.txNow());
        });
        assertThat(jobs1.getFirst().createdAt()).isEqualTo(jobs2.getFirst().createdAt());
    }

    private record EssaySubmission(UUID examId, UUID attemptId, UUID essayItemId) {}

    private UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    private UUID createEligibleGrader(String label) {
        UUID id = AttemptTestFixtures.createManageAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        UUID roleId = Ids.newId();
        String code = "gr-p-" + UUID.randomUUID().toString().substring(0, 6);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO identity.role (id, code, code_normalized, name, access, is_system, status, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, 1, false, 1, ?, ?, 0)
                """,
                roleId,
                code,
                code.toLowerCase(),
                code,
                now,
                now);
        createdRoleIds.add(roleId);
        jdbc.update(
                """
                INSERT INTO identity.role_permission (role_id, permission_id)
                SELECT ?, p.id FROM identity.permission p WHERE p.code = ?
                ON CONFLICT DO NOTHING
                """,
                roleId,
                Permissions.GRADING_MODIFY);
        jdbc.update("INSERT INTO identity.user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING", id, roleId);
        return id;
    }

    private UUID insertStubAnnouncement(UUID creatorId, String title, String body) {
        UUID id = Ids.newId();
        Timestamp now = Timestamp.from(mutableClock.instant());
        jdbc.update(
                """
                INSERT INTO notification.announcement (
                    id, title, body, audience_type, timing_mode, scheduled_at, status,
                    version, estimated_count, idempotency_key, created_by, created_at
                ) VALUES (?, ?, ?, 'ALL_STUDENTS', 'NOW', ?, 'SENDING', 0, 1, ?, ?, ?)
                """,
                id,
                title,
                body,
                now,
                "idem-" + id,
                creatorId,
                now);
        createdAnnouncementIds.add(id);
        return id;
    }

    private RequestPostProcessor asModifyOnly(UUID graderId) {
        return asUser(graderId, "grader", Permissions.GRADING_MODIFY, Permissions.GRADING_VIEW);
    }

    private MvcResult performClaim(RequestPostProcessor user, UUID itemId) throws Exception {
        return mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/claim", itemId).with(user))
                .andReturn();
    }

    private MvcResult performFinalize(RequestPostProcessor user, UUID itemId, FinalizeEssayRequest req)
            throws Exception {
        return mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/finalize", itemId)
                        .with(user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andReturn();
    }

    private EssaySubmission submitBcaEssay(UUID studentId, String html) throws Exception {
        UUID examId = AttemptTestFixtures.dsExamId(jdbc, "DS-BCA-FULL-MINI");
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line grant = AttemptTestFixtures.grantExam(
                grantService, studentId, examId, 2, List.of(), serving.version().versionNo());
        Attempt attempt = startAndAwaitOpen(studentId, grant.entitlementId());
        UUID sessionId = claimSession(studentId, attempt.getId());
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        AttemptItem essayItem = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId())
                .stream()
                .filter(i -> i.getQuestionType() == QuestionType.ESSAY)
                .findFirst()
                .orElseThrow();

        List<FinalAnswerChange> essayAnswer = List.of(new FinalAnswerChange(essayItem.getId(), 1L, new AnswerValue.Essay(html, null)));
        for (int idx = 0; idx < parts.size() - 1; idx++) {
            AttemptPart p = parts.get(idx);
            List<FinalAnswerChange> partFinals = p.getId().equals(essayItem.getPartId()) ? essayAnswer : List.of();
            MvcResult fin = mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/parts/{partId}/finish", attempt.getId(), p.getId())
                            .with(AttemptTestFixtures.asExamUser(studentId, "learner"))
                            .header("X-Attempt-Session", sessionId.toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new FinishPartRequest(partFinals))))
                    .andReturn();
            assertThat(fin.getResponse().getStatus()).isEqualTo(200);
        }
        AttemptPart lastPart = parts.getLast();
        MvcResult choiceRes = mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/parts/{partId}/choice", attempt.getId(), lastPart.getId())
                        .with(AttemptTestFixtures.asExamUser(studentId, "learner"))
                        .header("Idempotency-Key", "ch-" + UUID.randomUUID())
                        .header("X-Attempt-Session", sessionId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ConfirmPartChoiceRequest("CA2", null))))
                .andReturn();
        assertThat(choiceRes.getResponse().getStatus()).isEqualTo(202);
        awaitPartState(lastPart.getId(), PartState.OPEN);

        List<FinalAnswerChange> submitFinals = lastPart.getId().equals(essayItem.getPartId()) ? essayAnswer : List.of();
        MvcResult subRes = mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/submit", attempt.getId())
                        .with(AttemptTestFixtures.asExamUser(studentId, "learner"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("X-Attempt-Session", sessionId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SubmitAttemptRequest(submitFinals))))
                .andReturn();
        assertThat(subRes.getResponse().getStatus()).isEqualTo(200);
        for (int i = 0; i < 20; i++) {
            if (outboxRelay.relayBatch(200) == 0) {
                break;
            }
        }
        Attempt reloaded = attemptRepository.findById(attempt.getId()).orElseThrow();
        return new EssaySubmission(reloaded.getExamId(), reloaded.getId(), essayItem.getId());
    }

    private Attempt startAndAwaitOpen(UUID userId, UUID entitlementId) throws Exception {
        MvcResult startRes = mockMvc.perform(post("/api/v1/me/attempts")
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", "st-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new StartAttemptRequest(entitlementId, null))))
                .andReturn();
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        JsonNode node = objectMapper.readTree(startRes.getResponse().getContentAsString());
        UUID attemptId = UUID.fromString(node.path("attemptId").asText());
        return awaitAttemptState(attemptId, AttemptState.IN_PROGRESS);
    }

    private UUID claimSession(UUID userId, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/session", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        JsonNode node = objectMapper.readTree(res.getResponse().getContentAsString());
        return UUID.fromString(node.path("sessionId").asText());
    }

    private Attempt awaitAttemptState(UUID attemptId, AttemptState... targets) throws InterruptedException {
        Set<AttemptState> targetSet = EnumSet.noneOf(AttemptState.class);
        targetSet.addAll(List.of(targets));
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            Attempt current = attemptRepository.findById(attemptId).orElse(null);
            if (current != null && targetSet.contains(current.getState())) {
                return current;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for attempt " + attemptId);
    }

    private AttemptPart awaitPartState(UUID partId, PartState... targets) throws InterruptedException {
        Set<PartState> targetSet = EnumSet.noneOf(PartState.class);
        targetSet.addAll(List.of(targets));
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            AttemptPart current = attemptPartRepository.findById(partId).orElse(null);
            if (current != null && targetSet.contains(current.getState())) {
                return current;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for part " + partId);
    }
}
