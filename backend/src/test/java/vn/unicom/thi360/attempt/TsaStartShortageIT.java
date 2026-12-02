package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.application.AttemptStaleWorker;
import vn.unicom.thi360.attempt.application.GenerationExecutor;
import vn.unicom.thi360.attempt.domain.AbortReason;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptEvent;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.ExamListingFixture;
import vn.unicom.thi360.exam.application.ExamPreviewStore;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ItemShape;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.exam.tsa.TsaSourceFixture;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.testapi.MutableClock;

@ExtendWith(OutputCaptureExtension.class)
@Import(AttemptTestFixtures.MutableClockConfig.class)
@TestPropertySource(
        properties = {
            "thi360.attempt.generation.threads=1",
            "thi360.attempt.generation.queue-capacity=4",
            "thi360.attempt.generation.max-queue-wait=60s",
            "thi360.attempt.generation.stale-starting-after=2m",
            // Keeps 3-candidate science sets solvable while 5 candidates on one position trigger UNCONFIRMED.
            "thi360.exam.solver.generate.max-candidates-per-block=4"
        })
class TsaStartShortageIT extends AbstractIntegrationTest {

    private static final String PART_NAME_MATH = "Tư duy Toán học";
    private static final String PART_NAME_SCIENCE = "Tư duy Khoa học";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private PublishedExamPort publishedExamPort;
    @Autowired private AttemptRepository attemptRepository;
    @Autowired private AttemptEventRepository attemptEventRepository;
    @Autowired private AttemptStaleWorker staleWorker;
    @Autowired private GenerationExecutor generationExecutor;
    @MockitoSpyBean private ExamPreviewStore examPreviewStore;

    private final List<UUID> createdUsers = new ArrayList<>();
    private final List<UUID> createdExams = new ArrayList<>();
    private final List<UUID> createdQuestions = new ArrayList<>();
    private final List<UUID> createdKnowledgeNodes = new ArrayList<>();
    private final List<String> createdIdempotencyKeys = new ArrayList<>();

    @BeforeEach
    void setUp() {
        AttemptTestFixtures.bindJdbc(jdbc);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
    }

    @AfterEach
    void cleanUp() {
        Mockito.reset(examPreviewStore);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);

        for (UUID userId : createdUsers) {
            jdbc.update(
                    "DELETE FROM attempt.attempt_audio_play WHERE attempt_id IN (SELECT id FROM attempt.attempt WHERE user_id = ?)",
                    userId);
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUsers.clear();

        for (UUID examId : createdExams) {
            jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
            for (String table : List.of(
                    "questionbank.question_usage_ledger",
                    "exam.exam_check_unit",
                    "exam.exam_check_job",
                    "exam.exam_block_ref",
                    "exam.exam_version",
                    "exam.exam_check_run",
                    "exam.exam_structure",
                    "exam.exam_listing",
                    "exam.exam_cover_asset")) {
                jdbc.update("DELETE FROM " + table + " WHERE exam_id = ?", examId);
            }
            jdbc.update(
                    "DELETE FROM shared.outbox_event WHERE payload->>'examId' = ? OR payload->>'targetId' = ?",
                    examId.toString(),
                    examId.toString());
            jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
        }
        createdExams.clear();

        AttemptTestFixtures.cleanupSyntheticQuestions(jdbc, createdQuestions);
        createdQuestions.clear();

        for (UUID nodeId : createdKnowledgeNodes) {
            jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", nodeId);
        }
        createdKnowledgeNodes.clear();

        for (String key : createdIdempotencyKeys) {
            jdbc.update("DELETE FROM shared.idempotency_key WHERE key = ?", key);
        }
        createdIdempotencyKeys.clear();
    }

    @Test
    void position26ShortageReportsLabelPreservesAttemptsAndReplaysIdempotently(CapturedOutput output)
            throws Exception {
        PublishedTsaMath exam = publishTsaMath40PositionExam("ac1");
        UUID student = createStudent("tsa-shortage");
        GrantOrderResult.Line line = grant(student, exam.examId(), 2);
        assertThat(prepareAttemptsLeft(student, line.entitlementId())).isEqualTo(2);

        exam.fixture().retireQuestions(List.of(exam.pos26QuestionId()));

        String idempotencyKey = "tsa-ac1-" + UUID.randomUUID();
        MvcResult startRes = performStart(student, idempotencyKey, line.entitlementId());
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        UUID attemptId = UUID.fromString(json(startRes).path("attemptId").asText());

        Attempt aborted = awaitAttemptState(attemptId, AttemptState.ABORTED);
        assertThat(aborted.getAbortReason()).isEqualTo(AbortReason.GENERATION_FAILED);

        MvcResult stateRes1 = performGetState(student, attemptId);
        assertThat(stateRes1.getResponse().getStatus()).isEqualTo(200);
        JsonNode state1 = json(stateRes1);
        assertThat(state1.path("state").asText()).isEqualTo("ABORTED");
        assertThat(state1.path("abortReason").asText()).isEqualTo("GENERATION_FAILED");
        assertThat(state1.path("retryable").asBoolean()).isTrue();
        assertPosition26Shortage(state1);

        assertNoEntitlementDeducted(student, line, attemptId, 2);

        MvcResult stateRes2 = performGetState(student, attemptId);
        assertThat(stateRes2.getResponse().getStatus()).isEqualTo(200);
        JsonNode state2 = json(stateRes2);
        assertThat(state2.path("shortage")).isEqualTo(state1.path("shortage"));

        MvcResult replayRes = performStart(student, idempotencyKey, line.entitlementId());
        assertThat(replayRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode replay = json(replayRes);
        assertThat(replay.path("attemptId").asText()).isEqualTo(attemptId.toString());
        assertThat(replay.path("state").asText()).isEqualTo("ABORTED");
        assertThat(replay.path("abortReason").asText()).isEqualTo("GENERATION_FAILED");
        assertThat(replay.path("retryable").asBoolean()).isTrue();
        assertPosition26Shortage(replay);
        assertThat(replay.path("shortage")).isEqualTo(state1.path("shortage"));

        List<String> lines = abortedLogLines(output, attemptId);
        assertThat(lines).isNotEmpty();
        assertThat(lines).anySatisfy(lineText -> assertThat(lineText)
                .contains("shortagePart=" + PART_NAME_MATH)
                .contains("shortagePosition=26"));
    }

    @Test
    void concurrentStartsWithSameKeyProduceSingleAttemptAndSingleLabel() throws Exception {
        PublishedTsaMath exam = publishTsaMath40PositionExam("ac1-conc");
        UUID student = createStudent("tsa-conc");
        GrantOrderResult.Line line = grant(student, exam.examId(), 2);

        exam.fixture().retireQuestions(List.of(exam.pos26QuestionId()));

        String sharedKey = "tsa-conc-" + UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch fire = new CountDownLatch(1);
        try {
            Callable<MvcResult> task = () -> {
                ready.countDown();
                assertThat(fire.await(10, TimeUnit.SECONDS)).isTrue();
                return performStart(student, sharedKey, line.entitlementId());
            };
            Future<MvcResult> f1 = pool.submit(task);
            Future<MvcResult> f2 = pool.submit(task);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            fire.countDown();

            MvcResult r1 = f1.get(15, TimeUnit.SECONDS);
            MvcResult r2 = f2.get(15, TimeUnit.SECONDS);
            assertThat(List.of(r1.getResponse().getStatus(), r2.getResponse().getStatus()))
                    .containsExactlyInAnyOrder(202, 200);

            JsonNode j1 = json(r1);
            JsonNode j2 = json(r2);
            UUID attemptId = UUID.fromString(j1.path("attemptId").asText());
            assertThat(j2.path("attemptId").asText()).isEqualTo(attemptId.toString());

            if ("ABORTED".equals(j1.path("state").asText())) {
                assertPosition26Shortage(j1);
            }
            if ("ABORTED".equals(j2.path("state").asText())) {
                assertPosition26Shortage(j2);
            }

            awaitAttemptState(attemptId, AttemptState.ABORTED);

            Integer attemptCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM attempt.attempt WHERE user_id = ? AND exam_id = ?",
                    Integer.class,
                    student,
                    exam.examId());
            assertThat(attemptCount).isEqualTo(1);
            List<AttemptEvent> events = attemptEventRepository.findByAttemptIdOrderByAtAscIdAsc(attemptId).stream()
                    .filter(ev -> ev.getType() == AttemptEventType.GENERATION_FAILED)
                    .toList();
            assertThat(events).hasSize(1);

            JsonNode state = json(performGetState(student, attemptId));
            assertPosition26Shortage(state);
            MvcResult replayRes = performStart(student, sharedKey, line.entitlementId());
            assertThat(replayRes.getResponse().getStatus()).isEqualTo(200);
            JsonNode replay = json(replayRes);
            assertThat(replay.path("shortage")).isEqualTo(state.path("shortage"));

            assertNoEntitlementDeducted(student, line, attemptId, 2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void replacedGenerationTokenDiscardsStaleShortageAndLeavesFreshAttemptClean() throws Exception {
        PublishedTsaMath exam = publishTsaMath40PositionExam("ac1-tok");
        UUID student = createStudent("tsa-token");
        GrantOrderResult.Line line = grant(student, exam.examId(), 2);

        exam.fixture().retireQuestions(List.of(exam.pos26QuestionId()));

        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        doAnswer(inv -> {
            workerEntered.countDown();
            assertThat(releaseWorker.await(15, TimeUnit.SECONDS)).isTrue();
            return inv.callRealMethod();
        }).when(examPreviewStore).loadVersion(exam.examId(), 1);

        UUID attemptA;
        try {
            MvcResult resA = performStart(student, "tsa-tok-a-" + UUID.randomUUID(), line.entitlementId());
            assertThat(resA.getResponse().getStatus()).isEqualTo(202);
            attemptA = UUID.fromString(json(resA).path("attemptId").asText());
            assertThat(workerEntered.await(10, TimeUnit.SECONDS)).isTrue();

            UUID newToken = Ids.newId();
            jdbc.update("UPDATE attempt.attempt SET generation_token = ? WHERE id = ?", newToken, attemptA);

            CountDownLatch sentinelDone = new CountDownLatch(1);
            generationExecutor.submit(sentinelDone::countDown, () -> { });
            releaseWorker.countDown();
            assertThat(sentinelDone.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseWorker.countDown();
        }

        Attempt staleAttempt = attemptRepository.findById(attemptA).orElseThrow();
        assertThat(staleAttempt.getState()).isEqualTo(AttemptState.STARTING);
        assertThat(attemptEventRepository.findByAttemptIdOrderByAtAscIdAsc(attemptA)).isEmpty();

        JsonNode startingState = json(performGetState(student, attemptA));
        assertThat(startingState.path("state").asText()).isEqualTo("STARTING");
        assertThat(startingState.has("shortage")).isFalse();

        mutableClock.advance(Duration.ofMinutes(3));
        assertThat(staleWorker.sweepStaleStarting()).isGreaterThanOrEqualTo(1);

        Attempt swept = attemptRepository.findById(attemptA).orElseThrow();
        assertThat(swept.getState()).isEqualTo(AttemptState.ABORTED);
        assertThat(swept.getAbortReason()).isEqualTo(AbortReason.STALE_STARTING);
        JsonNode sweptState = json(performGetState(student, attemptA));
        assertThat(sweptState.path("abortReason").asText()).isEqualTo("STALE_STARTING");
        assertThat(sweptState.has("shortage")).isFalse();
        assertThat(attemptEventRepository.findByAttemptIdOrderByAtAscIdAsc(attemptA))
                .allSatisfy(ev -> assertThat(ev.getData()).doesNotContainKey("shortage"));

        Mockito.reset(examPreviewStore);
        exam.fixture().updateQuestionLevelAndReady(exam.pos26QuestionId(), "TH");

        MvcResult resB = performStart(student, "tsa-tok-b-" + UUID.randomUUID(), line.entitlementId());
        assertThat(resB.getResponse().getStatus()).isEqualTo(202);
        UUID attemptB = UUID.fromString(json(resB).path("attemptId").asText());
        awaitAttemptState(attemptB, AttemptState.IN_PROGRESS);

        JsonNode stateB = json(performGetState(student, attemptB));
        assertThat(stateB.path("state").asText()).isEqualTo("IN_PROGRESS");
        assertThat(stateB.has("shortage")).isFalse();
        assertThat(attemptEventRepository.findByAttemptIdOrderByAtAscIdAsc(attemptB))
                .noneMatch(ev -> ev.getData().containsKey("shortage"));
    }

    @Test
    void timeoutAbortsWithoutShortageOrLocationInLog(CapturedOutput output) throws Exception {
        PublishedTsaMath exam = publishTsaMath40PositionExam("ac2-to");
        UUID student = createStudent("tsa-timeout");
        GrantOrderResult.Line line = grant(student, exam.examId(), 2);

        doAnswer(inv -> {
            Object snapshot = inv.callRealMethod();
            mutableClock.advance(Duration.ofSeconds(60));
            return snapshot;
        }).when(examPreviewStore).loadVersion(exam.examId(), 1);

        String key = "tsa-to-" + UUID.randomUUID();
        MvcResult startRes = performStart(student, key, line.entitlementId());
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        UUID attemptId = UUID.fromString(json(startRes).path("attemptId").asText());

        Attempt aborted = awaitAttemptState(attemptId, AttemptState.ABORTED);
        assertThat(aborted.getAbortReason()).isEqualTo(AbortReason.GENERATION_TIMEOUT);

        JsonNode state = json(performGetState(student, attemptId));
        assertThat(state.path("state").asText()).isEqualTo("ABORTED");
        assertThat(state.path("abortReason").asText()).isEqualTo("GENERATION_TIMEOUT");
        assertThat(state.has("shortage")).isFalse();

        JsonNode replay = json(performStart(student, key, line.entitlementId()));
        assertThat(replay.path("state").asText()).isEqualTo("ABORTED");
        assertThat(replay.path("abortReason").asText()).isEqualTo("GENERATION_TIMEOUT");
        assertThat(replay.has("shortage")).isFalse();

        assertEventAndLogsHideLocation(output, attemptId, null);
        assertNoEntitlementDeducted(student, line, attemptId, 2);
    }

    @Test
    void infrastructureFailureAbortsWithoutShortageOrLocationInLog(CapturedOutput output) throws Exception {
        PublishedTsaMath exam = publishTsaMath40PositionExam("ac2-infra");
        UUID student = createStudent("tsa-infra");
        GrantOrderResult.Line line = grant(student, exam.examId(), 2);

        doThrow(new DataAccessResourceFailureException("simulated db failure"))
                .when(examPreviewStore)
                .loadVersion(exam.examId(), 1);

        String key = "tsa-infra-" + UUID.randomUUID();
        MvcResult startRes = performStart(student, key, line.entitlementId());
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        UUID attemptId = UUID.fromString(json(startRes).path("attemptId").asText());

        Attempt aborted = awaitAttemptState(attemptId, AttemptState.ABORTED);
        assertThat(aborted.getAbortReason()).isEqualTo(AbortReason.GENERATION_FAILED);

        JsonNode state = json(performGetState(student, attemptId));
        assertThat(state.path("state").asText()).isEqualTo("ABORTED");
        assertThat(state.path("abortReason").asText()).isEqualTo("GENERATION_FAILED");
        assertThat(state.has("shortage")).isFalse();

        JsonNode replay = json(performStart(student, key, line.entitlementId()));
        assertThat(replay.path("state").asText()).isEqualTo("ABORTED");
        assertThat(replay.path("abortReason").asText()).isEqualTo("GENERATION_FAILED");
        assertThat(replay.has("shortage")).isFalse();

        assertEventAndLogsHideLocation(output, attemptId, null);
        assertNoEntitlementDeducted(student, line, attemptId, 2);
    }

    @Test
    void unconfirmedCandidateLimitExceededAbortsWithoutShortageOrLocationInLog(CapturedOutput output)
            throws Exception {
        PublishedTsaMath exam = publishTsaMath40PositionExam("ac2-unconf");
        UUID student = createStudent("tsa-unconf");
        GrantOrderResult.Line line = grant(student, exam.examId(), 2);

        // Four extra candidates push position 1 to 5 > max-candidates-per-block=4 so real PaperSolver returns UNCONFIRMED.
        for (int extra = 0; extra < 4; extra++) {
            UUID qId = exam.fixture().single("TOAN")
                    .type(QuestionType.SINGLE_CHOICE)
                    .grade("G12")
                    .level("TH")
                    .options(4)
                    .knowledge(exam.pos1NodeId())
                    .insert()
                    .id();
            createdQuestions.add(qId);
        }

        String key = "tsa-unconf-" + UUID.randomUUID();
        MvcResult startRes = performStart(student, key, line.entitlementId());
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        UUID attemptId = UUID.fromString(json(startRes).path("attemptId").asText());

        Attempt aborted = awaitAttemptState(attemptId, AttemptState.ABORTED);
        assertThat(aborted.getAbortReason()).isEqualTo(AbortReason.GENERATION_FAILED);

        JsonNode state = json(performGetState(student, attemptId));
        assertThat(state.path("state").asText()).isEqualTo("ABORTED");
        assertThat(state.path("abortReason").asText()).isEqualTo("GENERATION_FAILED");
        assertThat(state.has("shortage")).isFalse();

        JsonNode replay = json(performStart(student, key, line.entitlementId()));
        assertThat(replay.path("state").asText()).isEqualTo("ABORTED");
        assertThat(replay.path("abortReason").asText()).isEqualTo("GENERATION_FAILED");
        assertThat(replay.has("shortage")).isFalse();

        assertEventAndLogsHideLocation(output, attemptId, "CANDIDATE_LIMIT_EXCEEDED");
        assertNoEntitlementDeducted(student, line, attemptId, 2);
    }

    @Test
    void concurrentStartsWithDifferentKeysKeepSingleOpenOrAbortWithSameLabelAndPreserveAttempts()
            throws Exception {
        PublishedTsaMath exam = publishTsaMath40PositionExam("ac1-diff");
        UUID student = createStudent("tsa-diff-keys");
        GrantOrderResult.Line line = grant(student, exam.examId(), 2);

        exam.fixture().retireQuestions(List.of(exam.pos26QuestionId()));

        String key1 = "tsa-diff-1-" + UUID.randomUUID();
        String key2 = "tsa-diff-2-" + UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch fire = new CountDownLatch(1);
        try {
            Callable<MvcResult> task1 = () -> {
                ready.countDown();
                assertThat(fire.await(10, TimeUnit.SECONDS)).isTrue();
                return performStart(student, key1, line.entitlementId());
            };
            Callable<MvcResult> task2 = () -> {
                ready.countDown();
                assertThat(fire.await(10, TimeUnit.SECONDS)).isTrue();
                return performStart(student, key2, line.entitlementId());
            };
            Future<MvcResult> f1 = pool.submit(task1);
            Future<MvcResult> f2 = pool.submit(task2);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            fire.countDown();

            MvcResult r1 = f1.get(15, TimeUnit.SECONDS);
            MvcResult r2 = f2.get(15, TimeUnit.SECONDS);
            JsonNode j1 = json(r1);
            JsonNode j2 = json(r2);
            UUID id1 = UUID.fromString(j1.path("attemptId").asText());
            UUID id2 = UUID.fromString(j2.path("attemptId").asText());
            Set<UUID> attemptIds = new LinkedHashSet<>(List.of(id1, id2));
            assertThat(attemptIds).hasSizeBetween(1, 2);

            if ("ABORTED".equals(j1.path("state").asText())) {
                assertPosition26Shortage(j1);
            }
            if ("ABORTED".equals(j2.path("state").asText())) {
                assertPosition26Shortage(j2);
            }

            List<Integer> statuses = List.of(r1.getResponse().getStatus(), r2.getResponse().getStatus());
            List<Boolean> resumedFlags = List.of(j1.path("resumed").asBoolean(), j2.path("resumed").asBoolean());
            if (attemptIds.size() == 1) {
                assertThat(statuses).containsExactlyInAnyOrder(202, 200);
                assertThat(resumedFlags).containsExactlyInAnyOrder(false, true);
            } else {
                assertThat(statuses).containsExactly(202, 202);
                assertThat(resumedFlags).containsExactly(false, false);
            }

            for (UUID attemptId : attemptIds) {
                Attempt aborted = awaitAttemptState(attemptId, AttemptState.ABORTED);
                assertThat(aborted.getAbortReason()).isEqualTo(AbortReason.GENERATION_FAILED);
            }

            for (UUID attemptId : attemptIds) {
                MvcResult stateRes = performGetState(student, attemptId);
                assertThat(stateRes.getResponse().getStatus()).isEqualTo(200);
                JsonNode state = json(stateRes);
                assertThat(state.path("state").asText()).isEqualTo("ABORTED");
                assertThat(state.path("abortReason").asText()).isEqualTo("GENERATION_FAILED");
                assertThat(state.path("retryable").asBoolean()).isTrue();
                assertPosition26Shortage(state);

                List<AttemptEvent> events = attemptEventRepository.findByAttemptIdOrderByAtAscIdAsc(attemptId).stream()
                        .filter(ev -> ev.getType() == AttemptEventType.GENERATION_FAILED)
                        .toList();
                assertThat(events).hasSize(1);
                assertNoEntitlementDeducted(student, line, attemptId, 2);
            }

            Integer attemptCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM attempt.attempt WHERE user_id = ? AND exam_id = ?",
                    Integer.class,
                    student,
                    exam.examId());
            assertThat(attemptCount).isEqualTo(attemptIds.size());
            Integer releasedForGrant = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM commerce.entitlement_usage WHERE grant_id = ? AND state = 'RELEASED'",
                    Integer.class,
                    line.grantId());
            assertThat(releasedForGrant).isEqualTo(attemptIds.size());

            MvcResult replay1Res = performStart(student, key1, line.entitlementId());
            MvcResult replay2Res = performStart(student, key2, line.entitlementId());
            assertThat(replay1Res.getResponse().getStatus()).isEqualTo(200);
            assertThat(replay2Res.getResponse().getStatus()).isEqualTo(200);
            JsonNode replay1 = json(replay1Res);
            JsonNode replay2 = json(replay2Res);
            assertThat(replay1.path("attemptId").asText()).isEqualTo(id1.toString());
            assertThat(replay2.path("attemptId").asText()).isEqualTo(id2.toString());
            assertPosition26Shortage(replay1);
            assertPosition26Shortage(replay2);
            assertThat(replay2.path("shortage")).isEqualTo(replay1.path("shortage"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void retriedAttemptAbortedAsStaleStartingDoesNotCarryPriorShortage() throws Exception {
        PublishedTsaMath exam = publishTsaMath40PositionExam("ac1-retry-stale");
        UUID student = createStudent("tsa-retry-stale");
        GrantOrderResult.Line line = grant(student, exam.examId(), 2);

        exam.fixture().retireQuestions(List.of(exam.pos26QuestionId()));

        String key1 = "tsa-retry-1-" + UUID.randomUUID();
        MvcResult res1 = performStart(student, key1, line.entitlementId());
        assertThat(res1.getResponse().getStatus()).isEqualTo(202);
        UUID attempt1 = UUID.fromString(json(res1).path("attemptId").asText());

        Attempt aborted1 = awaitAttemptState(attempt1, AttemptState.ABORTED);
        assertThat(aborted1.getAbortReason()).isEqualTo(AbortReason.GENERATION_FAILED);
        JsonNode state1 = json(performGetState(student, attempt1));
        assertPosition26Shortage(state1);
        assertNoEntitlementDeducted(student, line, attempt1, 2);

        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        doAnswer(inv -> {
            workerEntered.countDown();
            assertThat(releaseWorker.await(15, TimeUnit.SECONDS)).isTrue();
            return inv.callRealMethod();
        }).when(examPreviewStore).loadVersion(exam.examId(), 1);

        String key2 = "tsa-retry-2-" + UUID.randomUUID();
        UUID attempt2;
        try {
            MvcResult res2 = performStart(student, key2, line.entitlementId());
            assertThat(res2.getResponse().getStatus()).isEqualTo(202);
            attempt2 = UUID.fromString(json(res2).path("attemptId").asText());
            assertThat(attempt2).isNotEqualTo(attempt1);
            assertThat(workerEntered.await(10, TimeUnit.SECONDS)).isTrue();

            mutableClock.advance(Duration.ofMinutes(3));
            assertThat(staleWorker.sweepStaleStarting()).isGreaterThanOrEqualTo(1);

            CountDownLatch sentinelDone = new CountDownLatch(1);
            generationExecutor.submit(sentinelDone::countDown, () -> { });
            releaseWorker.countDown();
            assertThat(sentinelDone.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseWorker.countDown();
        }

        Attempt swept2 = attemptRepository.findById(attempt2).orElseThrow();
        assertThat(swept2.getState()).isEqualTo(AttemptState.ABORTED);
        assertThat(swept2.getAbortReason()).isEqualTo(AbortReason.STALE_STARTING);

        MvcResult state2Res = performGetState(student, attempt2);
        assertThat(state2Res.getResponse().getStatus()).isEqualTo(200);
        JsonNode state2 = json(state2Res);
        assertThat(state2.path("state").asText()).isEqualTo("ABORTED");
        assertThat(state2.path("abortReason").asText()).isEqualTo("STALE_STARTING");
        assertThat(state2.path("retryable").asBoolean()).isTrue();
        assertThat(state2.has("shortage")).isFalse();

        MvcResult replay2Res = performStart(student, key2, line.entitlementId());
        assertThat(replay2Res.getResponse().getStatus()).isEqualTo(200);
        JsonNode replay2 = json(replay2Res);
        assertThat(replay2.path("attemptId").asText()).isEqualTo(attempt2.toString());
        assertThat(replay2.path("state").asText()).isEqualTo("ABORTED");
        assertThat(replay2.path("abortReason").asText()).isEqualTo("STALE_STARTING");
        assertThat(replay2.has("shortage")).isFalse();

        assertThat(attemptEventRepository.findByAttemptIdOrderByAtAscIdAsc(attempt2))
                .allSatisfy(ev -> assertThat(ev.getData()).doesNotContainKey("shortage"));
        assertPosition26Shortage(json(performGetState(student, attempt1)));
        assertNoEntitlementDeducted(student, line, attempt2, 2);
    }

    @Test
    void sciencePartQuestionSetShortageReportsCatalogSubjectNameAndRowWithoutPosition(CapturedOutput output)
            throws Exception {
        PublishedTsaScience exam = publishTsaSciencePartExam("ac4-sci-set");
        UUID student = createStudent("tsa-sci-set");
        GrantOrderResult.Line line = grant(student, exam.examId(), 2);
        assertThat(prepareAttemptsLeft(student, line.entitlementId())).isEqualTo(2);

        exam.fixture().retireQuestions(List.of(exam.hoaSetToRetireId()));

        String key = "tsa-sci-" + UUID.randomUUID();
        MvcResult startRes = performStart(student, key, line.entitlementId());
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        UUID attemptId = UUID.fromString(json(startRes).path("attemptId").asText());

        Attempt aborted = awaitAttemptState(attemptId, AttemptState.ABORTED);
        assertThat(aborted.getAbortReason()).isEqualTo(AbortReason.GENERATION_FAILED);

        MvcResult stateRes = performGetState(student, attemptId);
        assertThat(stateRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode state = json(stateRes);
        assertThat(state.path("state").asText()).isEqualTo("ABORTED");
        assertThat(state.path("abortReason").asText()).isEqualTo("GENERATION_FAILED");
        assertThat(state.path("retryable").asBoolean()).isTrue();
        assertScienceHoaSetShortage(state);

        MvcResult replayRes = performStart(student, key, line.entitlementId());
        assertThat(replayRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode replay = json(replayRes);
        assertThat(replay.path("attemptId").asText()).isEqualTo(attemptId.toString());
        assertThat(replay.path("state").asText()).isEqualTo("ABORTED");
        assertThat(replay.path("abortReason").asText()).isEqualTo("GENERATION_FAILED");
        assertScienceHoaSetShortage(replay);
        assertThat(replay.path("shortage")).isEqualTo(state.path("shortage"));

        assertNoEntitlementDeducted(student, line, attemptId, 2);

        List<String> lines = abortedLogLines(output, attemptId);
        assertThat(lines).isNotEmpty();
        assertThat(lines).anySatisfy(lineText -> assertThat(lineText)
                .contains("shortagePart=" + PART_NAME_SCIENCE)
                .contains("shortageSubject=Hóa học")
                .contains("shortageRow=1"));
    }

    private PublishedTsaMath publishTsaMath40PositionExam(String tag) throws Exception {
        String suffix = tag + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        TsaSourceFixture fixture = new TsaSourceFixture(jdbc, objectMapper, suffix);

        List<QuestionBlock> rows = new ArrayList<>(40);
        List<MapidRule> rules = new ArrayList<>(40);
        UUID pos1NodeId = null;
        UUID pos26QuestionId = null;

        for (int i = 1; i <= 40; i++) {
            UUID node = fixture.knowledgeRoot("POS" + i, "Chủ đề " + i);
            createdKnowledgeNodes.add(node);
            if (i == 1) {
                pos1NodeId = node;
            }

            QuestionType type = i == 26 ? QuestionType.MATCHING : QuestionType.SINGLE_CHOICE;
            ItemShape shape = type == QuestionType.SINGLE_CHOICE
                    ? new ItemShape(null, null, null, null, null, List.of(4))
                    : null;
            BlockMatrix matrix = new BlockMatrix(
                    MatrixMode.SEPARATE,
                    MatrixUnit.COUNT,
                    List.of(),
                    List.of(new MatrixDimensionValue("G12", BigDecimal.ONE)),
                    List.of(new MatrixDimensionValue("TH", BigDecimal.ONE)),
                    List.of(),
                    QuotaEnforcement.REQUIRED,
                    QuotaEnforcement.REQUIRED,
                    null);

            String blockId = "pos-" + i;
            rows.add(new QuestionBlock(
                    blockId,
                    "Vị trí " + i,
                    type,
                    1,
                    null,
                    null,
                    null,
                    matrix,
                    null,
                    null,
                    null,
                    BigDecimal.ONE,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    shape,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    Boolean.TRUE,
                    "Chủ đề " + i));
            rules.add(new MapidRule("src-" + blockId, MapidRuleType.SOURCE, blockId, List.of(node), null, null, null));

            var qBuilder = fixture.single("TOAN")
                    .type(type)
                    .grade("G12")
                    .level("TH")
                    .knowledge(node);
            if (type == QuestionType.MATCHING) {
                qBuilder.matching(3, 3);
            } else {
                qBuilder.options(4);
            }
            UUID qId = qBuilder.insert().id();
            createdQuestions.add(qId);
            if (i == 26) {
                pos26QuestionId = qId;
            }
        }

        UUID examId = TsaStructureFixtures.insertPartExam(jdbc, "MATH", 60, BigDecimal.valueOf(40));
        createdExams.add(examId);
        ExamListingFixture.fill(jdbc, examId);

        ExamPart mathPart = TsaStructureFixtures.partOf(
                "p-toan",
                1,
                PART_NAME_MATH,
                60,
                TsaStructureFixtures.mathSection(
                        "tsa-toan",
                        40,
                        null,
                        null,
                        MapidMode.MATRIX,
                        rules,
                        SectionLayout.POSITION,
                        rows));
        checkAndPublish(examId, List.of(mathPart));
        return new PublishedTsaMath(examId, fixture, pos1NodeId, pos26QuestionId);
    }

    private PublishedTsaScience publishTsaSciencePartExam(String tag) throws Exception {
        String suffix = tag + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        TsaSourceFixture fixture = new TsaSourceFixture(jdbc, objectMapper, suffix);

        UUID lyNode = fixture.knowledgeRoot("SCI_LY", "Vật lí");
        UUID hoaNode = fixture.knowledgeRoot("SCI_HOA", "Hóa học");
        UUID sinhNode = fixture.knowledgeRoot("SCI_SINH", "Sinh học");
        createdKnowledgeNodes.addAll(List.of(lyNode, hoaNode, sinhNode));

        for (int size : List.of(5, 5, 4)) {
            insertScienceSet(fixture, "LY", lyNode, size);
        }
        insertScienceSet(fixture, "HOA", hoaNode, 4);
        insertScienceSet(fixture, "HOA", hoaNode, 4);
        UUID hoaSetToRetireId = insertScienceSet(fixture, "HOA", hoaNode, 5);
        for (int size : List.of(4, 4, 5)) {
            insertScienceSet(fixture, "SINH", sinhNode, size);
        }

        UUID examId = TsaStructureFixtures.insertPartExam(jdbc, "SCIENCE", 60, BigDecimal.valueOf(40));
        createdExams.add(examId);
        ExamListingFixture.fill(jdbc, examId);

        ExamSection lySec = TsaStructureFixtures.scienceSection(
                "tsa-ly", "LY", 14, TsaStructureFixtures.scienceDefaultAnswerQuotas(), MapidMode.MATRIX,
                List.of(new MapidRule("src-ly", MapidRuleType.SOURCE, null, List.of(lyNode), null, null, null)),
                List.of());
        ExamSection hoaSec = TsaStructureFixtures.scienceSection(
                "tsa-hoa", "HOA", 13, TsaStructureFixtures.scienceDefaultAnswerQuotas(), MapidMode.MATRIX,
                List.of(new MapidRule("src-hoa", MapidRuleType.SOURCE, null, List.of(hoaNode), null, null, null)),
                List.of());
        ExamSection sinhSec = TsaStructureFixtures.scienceSection(
                "tsa-sinh", "SINH", 13, TsaStructureFixtures.scienceDefaultAnswerQuotas(), MapidMode.MATRIX,
                List.of(new MapidRule("src-sinh", MapidRuleType.SOURCE, null, List.of(sinhNode), null, null, null)),
                List.of());
        ExamPart sciencePart = TsaStructureFixtures.partOf(
                "p-sci", 1, PART_NAME_SCIENCE, 60, lySec, hoaSec, sinhSec);

        checkAndPublish(examId, List.of(sciencePart));
        return new PublishedTsaScience(examId, fixture, hoaSetToRetireId);
    }

    private UUID insertScienceSet(TsaSourceFixture fixture, String subjectCode, UUID node, int childCount) {
        TsaSourceFixture.SetBuilder set = fixture.set(subjectCode).knowledge(node);
        set.addChild(c -> c.type(QuestionType.SHORT_ANSWER)
                .answerFormat(AnswerFormat.DECIMAL)
                .grade("G12")
                .level("TH")
                .knowledge(node));
        for (int i = 1; i < childCount; i++) {
            set.addChild(c -> c.type(QuestionType.SINGLE_CHOICE)
                    .options(4)
                    .grade("G12")
                    .level("TH")
                    .knowledge(node));
        }
        UUID rootId = set.insert().id();
        createdQuestions.add(rootId);
        return rootId;
    }

    private void checkAndPublish(UUID examId, List<ExamPart> parts) throws Exception {
        long revAfterInsert = revisionOf(examId);
        TsaStructureFixtures.putStructure(
                        mockMvc, objectMapper, asUser(Permissions.EXAM_MODIFY), examId, revAfterInsert, parts)
                .andExpect(status().isOk());

        String checkBody = mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId)
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(objectMapper.readTree(checkBody).path("status").asText())
                .as(checkBody)
                .isEqualTo("VALID");

        String pubKey = "pub-" + UUID.randomUUID();
        createdIdempotencyKeys.add(pubKey);
        ObjectNode pubBody = objectMapper.createObjectNode().put("expectedRevision", revisionOf(examId));
        pubBody.putArray("pathIds").add("default");
        String pubRes = mockMvc.perform(post("/api/v1/admin/exams/{id}/publish", examId)
                        .with(asUser(Permissions.EXAM_PUBLISH))
                        .header("Idempotency-Key", pubKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pubBody.toString()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(objectMapper.readTree(pubRes).path("version").asInt()).isEqualTo(1);
    }

    private UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUsers.add(id);
        return id;
    }

    private GrantOrderResult.Line grant(UUID userId, UUID examId, int attempts) {
        AttemptTestFixtures.bindJdbc(jdbc);
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        return AttemptTestFixtures.grantExam(
                grantService, userId, examId, attempts, List.of(), "SCORE_AND_ANSWERS", serving.version().versionNo());
    }

    private int prepareAttemptsLeft(UUID userId, UUID entitlementId) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/v1/me/entitlements/{entitlementId}/prepare", entitlementId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andExpect(status().isOk())
                .andReturn();
        return json(res).path("attemptsLeft").asInt();
    }

    private MvcResult performStart(UUID userId, String idempotencyKey, UUID entitlementId) throws Exception {
        return mockMvc.perform(post("/api/v1/me/attempts")
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new StartAttemptRequest(entitlementId, null))))
                .andReturn();
    }

    private MvcResult performGetState(UUID userId, UUID attemptId) throws Exception {
        return mockMvc.perform(get("/api/v1/me/attempts/{attemptId}", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
    }

    private Attempt awaitAttemptState(UUID attemptId, AttemptState target) throws InterruptedException {
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            Attempt current = attemptRepository.findById(attemptId).orElse(null);
            if (current != null && current.getState() == target) {
                return current;
            }
            Thread.sleep(25);
        }
        Attempt latest = attemptRepository.findById(attemptId).orElse(null);
        throw new AssertionError("Timed out waiting for attempt " + attemptId + " to reach " + target
                + ", actual=" + (latest == null ? "MISSING" : latest.getState()));
    }

    private void assertPosition26Shortage(JsonNode response) {
        JsonNode shortage = response.path("shortage");
        assertThat(shortage.isObject()).as("shortage object in %s", response).isTrue();
        assertThat(shortage.path("partName").asText()).isEqualTo(PART_NAME_MATH);
        assertThat(shortage.path("position").asInt()).isEqualTo(26);
        assertThat(shortage.has("subjectName")).isFalse();
    }

    private void assertScienceHoaSetShortage(JsonNode response) {
        JsonNode shortage = response.path("shortage");
        assertThat(shortage.isObject()).as("shortage object in %s", response).isTrue();
        assertThat(shortage.path("partName").asText()).isEqualTo(PART_NAME_SCIENCE);
        assertThat(shortage.path("subjectName").asText()).isEqualTo("Hóa học");
        assertThat(shortage.path("rowNo").asInt()).isEqualTo(1);
        assertThat(shortage.has("position")).isFalse();
    }

    private void assertNoEntitlementDeducted(
            UUID userId, GrantOrderResult.Line line, UUID attemptId, int expectedLeft) throws Exception {
        assertThat(prepareAttemptsLeft(userId, line.entitlementId())).isEqualTo(expectedLeft);
        Integer released = jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_usage WHERE attempt_id = ? AND state = 'RELEASED'",
                Integer.class,
                attemptId);
        Integer reservedAttempt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_usage WHERE attempt_id = ? AND state = 'RESERVED'",
                Integer.class,
                attemptId);
        Integer reservedGrant = jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_usage WHERE grant_id = ? AND state = 'RESERVED'",
                Integer.class,
                line.grantId());
        assertThat(released).isEqualTo(1);
        assertThat(reservedAttempt).isZero();
        assertThat(reservedGrant).isZero();
    }

    private void assertEventAndLogsHideLocation(
            CapturedOutput output, UUID attemptId, String expectedDetailFragment) {
        List<AttemptEvent> failedEvents = attemptEventRepository.findByAttemptIdOrderByAtAscIdAsc(attemptId).stream()
                .filter(ev -> ev.getType() == AttemptEventType.GENERATION_FAILED)
                .toList();
        assertThat(failedEvents).isNotEmpty();
        assertThat(failedEvents).allSatisfy(ev -> assertThat(ev.getData()).doesNotContainKey("shortage"));
        if (expectedDetailFragment != null) {
            assertThat(failedEvents).anySatisfy(ev ->
                    assertThat(String.valueOf(ev.getData().get("detail")))
                            .contains("UNCONFIRMED")
                            .contains(expectedDetailFragment));
        }

        List<String> lines = abortedLogLines(output, attemptId);
        assertThat(lines).isNotEmpty();
        assertThat(lines).allSatisfy(line -> assertThat(line)
                .doesNotContain("shortagePosition")
                .doesNotContain("shortageRow")
                .doesNotContain("shortagePart")
                .doesNotContain("sectionId=")
                .doesNotContain("blockId=")
                .doesNotContain("tsa-toan")
                .doesNotContain("pos-")
                .doesNotContain("group "));
    }

    private static List<String> abortedLogLines(CapturedOutput output, UUID attemptId) {
        return Arrays.stream(output.getAll().split("\\R"))
                .filter(line -> line.contains("attempt.generation_aborted") && line.contains(attemptId.toString()))
                .toList();
    }

    private long revisionOf(UUID examId) {
        return jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private record PublishedTsaMath(
            UUID examId, TsaSourceFixture fixture, UUID pos1NodeId, UUID pos26QuestionId) {}

    private record PublishedTsaScience(
            UUID examId, TsaSourceFixture fixture, UUID hoaSetToRetireId) {}
}
