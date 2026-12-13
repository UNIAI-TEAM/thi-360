package vn.unicom.thi360.mobilecontract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.api.AttemptChoiceController.ConfirmPartChoiceRequest;
import vn.unicom.thi360.attempt.api.EssayCriterionInput;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAppealRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.application.AttemptPaperAssembler;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptEvent;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Import(AttemptTestFixtures.MutableClockConfig.class)
public class MobileResultFixturesIT extends AbstractIntegrationTest {

    public static final class Fixtures {
        public static final Set<String> SET = Set.of(
                "api/attempts-result-200-scored.json",
                "api/attempts-result-200-pending-review.json",
                "api/attempts-result-200-preliminary.json",
                "api/attempts-result-200-appeal.json",
                "api/attempts-result-200-grading.json",
                "api/attempts-result-200-grading-error.json",
                "api/attempts-result-200-regrading.json",
                "api/attempts-result-200-vact.json",
                "api/attempts-result-200-system-fault.json",
                "api/attempts-result-200-compensated.json",
                "api/attempts-result-200-zero-score.json",
                "api/attempts-result-404-attempt-not-found.json",
                "api/attempts-result-409-attempt-not-finished.json",
                "api/attempts-review-200-full-solution.json",
                "api/attempts-review-200-pending-review.json",
                "api/attempts-review-200-essay-rubric-unit.json",
                "api/attempts-review-404-attempt-not-found.json",
                "api/attempts-review-409-review-not-available.json",
                "api/attempts-appeals-200.json",
                "api/attempts-appeals-409-regrade-already-open.json",
                "api/attempts-appeals-422-appeal-window-closed.json");

        private Fixtures() {}
    }

    public static final Set<String> FIXTURES = Fixtures.SET;

    private static final Set<String> RESULT_DYNAMIC_FIELDS = Set.of(
            "attemptId",
            "officialRevisionId",
            "examId",
            "partId",
            "itemId",
            "startedAt",
            "finishedAt",
            "gradedAt",
            "windowEndsAt",
            "submittedAt");

    private static final Set<String> REVIEW_DYNAMIC_FIELDS = Set.of(
            "attemptId",
            "examId",
            "partId",
            "itemId",
            "parentItemId",
            "optionOrder",
            "content",
            "stem",
            "passage",
            "solution",
            "$.items[*].body.options[*].id",
            "$.items[*].body.options[*].content",
            "$.items[*].body.statements[*].id",
            "$.items[*].body.statements[*].content",
            "$.items[*].body.left[*].id",
            "$.items[*].body.left[*].content",
            "$.items[*].body.right[*].id",
            "$.items[*].body.right[*].content",
            "$.items[*].studentAnswer.optionId",
            "$.items[*].gradingDetail.selectedOptionId",
            "$.items[*].expectedAnswer.expectedOptionIds",
            "$.items[*].expectedAnswer.acceptedTexts",
            "$.items[*].expectedAnswer.clozeKeys",
            "$.items[*].expectedAnswer.trueFalseKeys",
            "$.items[*].expectedAnswer.matchingKeys",
            "$.items[*].attachments[*].id",
            "$.items[*].attachments[*].downloadUrl",
            "$.items[*].essayFeedback.finalizedAt",
            "$.items[*].gradingDetail.essayGradeId");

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
    @Autowired private AttemptEventRepository attemptEventRepository;
    @Autowired private OutboxRelay outboxRelay;
    @MockitoSpyBean private QuestionSourcePort questionSourcePort;
    @MockitoSpyBean private PaperSolverPort paperSolverPort;
    @MockitoSpyBean private AttemptPaperAssembler attemptPaperAssembler;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private MobileFixtureCertifier certifier;
    private MobileContractSchema mobileSchema;

    @BeforeEach
    void setUp() throws Exception {
        AttemptTestFixtures.ensureDsBuilt(context);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        certifier = new MobileFixtureCertifier(objectMapper);
        mobileSchema = MobileContractSchema.load(
                MobileFixtureCertifier.contractsMobileDir().resolve("openapi-mobile.json"), objectMapper);
        reset(paperSolverPort, attemptPaperAssembler, questionSourcePort);
        pinCandidateOrder();
        pinSolverSeed();
        pinAssemblerSeed();
        while (outboxRelay.relayBatch(500) > 0) {
        }
    }

    @AfterEach
    void tearDown() {
        reset(paperSolverPort, attemptPaperAssembler, questionSourcePort);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUserIds.clear();
    }

    private void pinSolverSeed() {
        doAnswer(inv -> {
            long seed = inv.getArgument(4);
            if (seed != 42L) {
                return paperSolverPort.generate(
                        inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
                        inv.getArgument(3), 42L, inv.getArgument(5));
            }
            return inv.callRealMethod();
        }).when(paperSolverPort).generate(any(), anyInt(), any(), any(), anyLong(), any());
    }

    private void pinAssemblerSeed() {
        doAnswer(inv -> {
            long partSeed = inv.getArgument(3);
            if (partSeed != 42L) {
                return attemptPaperAssembler.assemble(
                        inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
                        42L, inv.getArgument(4), inv.getArgument(5));
            }
            return inv.callRealMethod();
        }).when(attemptPaperAssembler).assemble(any(), any(), any(), anyLong(), anyInt(), any());
    }

    private void pinCandidateOrder() {
        // Câu TSA của bộ dữ liệu dev (T18: source_code DS-Q-TSA-*, code SEED-TSA-*) dùng chung môn; bỏ để fixture giữ câu đã ghi.
        Set<UUID> tsaQuestionIds = Set.copyOf(jdbc.queryForList(
                "SELECT id FROM questionbank.question WHERE parent_id IS NULL"
                        + " AND (source_code LIKE 'DS-Q-TSA-%' OR code LIKE 'SEED-TSA-%')", UUID.class));
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            List<QuestionSourcePort.Candidate> real = (List<QuestionSourcePort.Candidate>) inv.callRealMethod();
            return real.stream()
                    .filter(c -> !tsaQuestionIds.contains(c.questionId()))
                    .sorted(Comparator.comparing(
                            c -> c.code() == null ? "" : c.code(),
                            Comparator.naturalOrder()))
                    .toList();
        }).when(questionSourcePort).findCandidates(any(), anyInt());
    }

    @Test
    void allResultAndReviewContractFixturesMatchLiveResponses() throws Exception {
        UUID student = createStudent("mc-res-main");

        certifier.certify("api/attempts-result-404-attempt-not-found.json", 404,
                performGetResult(student, UUID.randomUUID()), Set.of("traceId"));
        certifier.certify("api/attempts-review-404-attempt-not-found.json", 404,
                performGetReview(student, UUID.randomUUID()), Set.of("traceId"));

        var scoredLine = grant(student, "DS-HSA-PART-MATH-MINI", 3);
        Attempt scoredAttempt = startAndAwaitOpen(student, "mc-res-sc", scoredLine.entitlementId(), null);
        UUID scoredSid = claimSession(student, scoredAttempt.getId());

        certifier.certify("api/attempts-result-409-attempt-not-finished.json", 409,
                performGetResult(student, scoredAttempt.getId()), Set.of("traceId"));
        certifier.certify("api/attempts-review-409-review-not-available.json", 409,
                performGetReview(student, scoredAttempt.getId()), Set.of("traceId"));

        AttemptItem firstSc = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(scoredAttempt.getId()).stream()
                .filter(i -> i.isInScope() && i.getQuestionType() == QuestionType.SINGLE_CHOICE)
                .findFirst()
                .orElseThrow();
        String correctOpt = firstCorrectOptionId(firstSc);
        assertThat(performSubmit(student, scoredAttempt.getId(), "mc-sub-sc", scoredSid,
                        new SubmitAttemptRequest(List.of(new FinalAnswerChange(firstSc.getId(), 1L, new AnswerValue.SingleChoice(correctOpt)))))
                        .getResponse().getStatus())
                .isEqualTo(200);

        certifier.certify("api/attempts-result-200-grading.json", 200,
                performGetResult(student, scoredAttempt.getId()), RESULT_DYNAMIC_FIELDS);

        outboxRelay.relayBatch(500);

        certifier.certify("api/attempts-result-200-scored.json", 200,
                performGetResult(student, scoredAttempt.getId()), RESULT_DYNAMIC_FIELDS);

        UUID uZero = createStudent("mc-res-zero");
        var scoreOnlyLine = grant(uZero, "DS-HSA-PART-MATH-MINI", 3);
        Attempt zeroAttempt = startAndAwaitOpen(uZero, "mc-res-z", scoreOnlyLine.entitlementId(), null);
        UUID zeroSid = claimSession(uZero, zeroAttempt.getId());
        assertThat(performSubmit(uZero, zeroAttempt.getId(), "mc-sub-z", zeroSid, new SubmitAttemptRequest(List.of()))
                        .getResponse().getStatus())
                .isEqualTo(200);
        outboxRelay.relayBatch(500);

        certifier.certify("api/attempts-result-200-zero-score.json", 200,
                performGetResult(uZero, zeroAttempt.getId()), RESULT_DYNAMIC_FIELDS);

        jdbc.update("UPDATE attempt.attempt SET fault_flag = 'SYSTEM_FAULT', fault_reason = 'Transient worker fault' WHERE id = ?",
                zeroAttempt.getId());
        certifier.certify("api/attempts-result-200-system-fault.json", 200,
                performGetResult(uZero, zeroAttempt.getId()), RESULT_DYNAMIC_FIELDS);

        attemptEventRepository.saveAndFlush(new AttemptEvent(
                Ids.newId(), zeroAttempt.getId(), AttemptEventType.COMPENSATED,
                null, null, mutableClock.instant(), Map.of("reason", "System fault compensation")));
        certifier.certify("api/attempts-result-200-compensated.json", 200,
                performGetResult(uZero, zeroAttempt.getId()), RESULT_DYNAMIC_FIELDS);

        Attempt errAttempt = startAndAwaitOpen(uZero, "mc-res-err", scoreOnlyLine.entitlementId(), null);
        UUID errSid = claimSession(uZero, errAttempt.getId());
        assertThat(performSubmit(uZero, errAttempt.getId(), "mc-sub-err", errSid, new SubmitAttemptRequest(List.of()))
                        .getResponse().getStatus())
                .isEqualTo(200);
        jdbc.update("""
                UPDATE attempt.attempt
                SET state = 'GRADING_ERROR', grading_error = 'Internal error detail', raw_score = NULL, display_score = NULL
                WHERE id = ?
                """, errAttempt.getId());
        certifier.certify("api/attempts-result-200-grading-error.json", 200,
                performGetResult(uZero, errAttempt.getId()), RESULT_DYNAMIC_FIELDS);

        UUID uFull = createStudent("mc-res-full");
        var fullSolLine = grant(uFull, "DS-HSA-PART-MATH-MINI", 2);
        Attempt fullAttempt = startAndAwaitOpen(uFull, "mc-res-fs", fullSolLine.entitlementId(), null);
        UUID fullSid = claimSession(uFull, fullAttempt.getId());
        assertThat(performSubmit(uFull, fullAttempt.getId(), "mc-sub-fs", fullSid, new SubmitAttemptRequest(List.of()))
                        .getResponse().getStatus())
                .isEqualTo(200);
        outboxRelay.relayBatch(500);
        certifier.certify("api/attempts-review-200-full-solution.json", 200,
                performGetReview(uFull, fullAttempt.getId()), REVIEW_DYNAMIC_FIELDS);

        UUID uPending = createStudent("mc-res-pend");
        var bcaLine = grant(uPending, "DS-BCA-FULL-MINI", 2);
        Attempt bcaAttempt = startAndAwaitOpen(uPending, "mc-res-bca", bcaLine.entitlementId(), null);
        UUID bcaSid = claimSession(uPending, bcaAttempt.getId());
        List<AttemptPart> bcaParts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(bcaAttempt.getId());
        AttemptItem essayItem = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(bcaAttempt.getId()).stream()
                .filter(i -> i.getQuestionType() == QuestionType.ESSAY)
                .findFirst()
                .orElseThrow();
        AttemptItem part2Sc = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(bcaAttempt.getId()).stream()
                .filter(i -> i.getPartId().equals(bcaParts.get(1).getId()) && i.getQuestionType() == QuestionType.SINGLE_CHOICE)
                .findFirst()
                .orElseThrow();
        String bcaCorrect = firstCorrectOptionId(part2Sc);

        assertThat(performFinishPart(uPending, bcaAttempt.getId(), bcaParts.get(0).getId(), bcaSid,
                        new FinishPartRequest(List.of(new FinalAnswerChange(essayItem.getId(), 1L, new AnswerValue.Essay("<p>Bài viết tự luận</p>", 4)))))
                        .getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinishPart(uPending, bcaAttempt.getId(), bcaParts.get(1).getId(), bcaSid,
                        new FinishPartRequest(List.of(new FinalAnswerChange(part2Sc.getId(), 1L, new AnswerValue.SingleChoice(bcaCorrect)))))
                        .getResponse().getStatus())
                .isEqualTo(200);
        confirmChoiceAndAwaitOpen(uPending, bcaAttempt.getId(), bcaParts.get(2).getId(), bcaSid, "CA2");
        assertThat(performSubmit(uPending, bcaAttempt.getId(), "mc-sub-bca", bcaSid, new SubmitAttemptRequest(List.of()))
                        .getResponse().getStatus())
                .isEqualTo(200);
        outboxRelay.relayBatch(500);

        certifier.certify("api/attempts-result-200-pending-review.json", 200,
                performGetResult(uPending, bcaAttempt.getId()), RESULT_DYNAMIC_FIELDS);
        certifier.certify("api/attempts-review-200-pending-review.json", 200,
                performGetReview(uPending, bcaAttempt.getId()), REVIEW_DYNAMIC_FIELDS);

        jdbc.update("""
                UPDATE attempt.attempt
                SET state = 'PENDING_REVIEW', regrading = true, raw_score = 45.50, display_score = 45.50, graded_at = ?
                WHERE id = ?
                """, Timestamp.from(mutableClock.instant()), bcaAttempt.getId());
        certifier.certify("api/attempts-result-200-regrading.json", 200,
                performGetResult(uPending, bcaAttempt.getId()), RESULT_DYNAMIC_FIELDS);

        UUID uVact = createStudent("mc-res-vact");
        var vactLine = grant(uVact, "DS-VACT-FULL", 2);
        Attempt vactAttempt = startAndAwaitOpen(uVact, "mc-res-vact", vactLine.entitlementId(), null);
        UUID vactSid = claimSession(uVact, vactAttempt.getId());
        List<AttemptPart> vactParts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(vactAttempt.getId());
        assertThat(performFinishPart(uVact, vactAttempt.getId(), vactParts.get(0).getId(), vactSid, new FinishPartRequest(List.of()))
                        .getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinishPart(uVact, vactAttempt.getId(), vactParts.get(1).getId(), vactSid, new FinishPartRequest(List.of()))
                        .getResponse().getStatus())
                .isEqualTo(200);
        Map<String, List<AttemptItem>> bySection = new LinkedHashMap<>();
        for (AttemptItem item : attemptItemRepository.findByPartIdOrderByOrdAsc(vactParts.get(2).getId())) {
            if (item.isInScope() && item.getQuestionType() == QuestionType.SINGLE_CHOICE) {
                bySection.computeIfAbsent(item.getSectionId(), ignored -> new ArrayList<>()).add(item);
            }
        }
        List<FinalAnswerChange> vactFinals = new ArrayList<>();
        for (List<AttemptItem> secItems : bySection.values()) {
            int count = secItems.size() == 12 ? 2 : 3;
            for (int i = 0; i < count; i++) {
                AttemptItem item = secItems.get(i);
                vactFinals.add(new FinalAnswerChange(item.getId(), 1L, new AnswerValue.SingleChoice(firstCorrectOptionId(item))));
            }
        }
        assertThat(performSubmit(uVact, vactAttempt.getId(), "mc-sub-vact", vactSid, new SubmitAttemptRequest(vactFinals))
                        .getResponse().getStatus())
                .isEqualTo(200);
        outboxRelay.relayBatch(500);

        certifier.certify("api/attempts-result-200-vact.json", 200,
                performGetResult(uVact, vactAttempt.getId()), RESULT_DYNAMIC_FIELDS);

        // AC-13: preliminary result, appeal status, appeal submission (200/409/422), and review with scaled rubric max + 0.0001 unit
        certifyPreliminaryAppealAndUnitFixtures();

        certifier.assertCertifiedExactly(FIXTURES);
    }

    private void certifyPreliminaryAppealAndUnitFixtures() throws Exception {
        UUID uEssay = createStudent("mc-res-essay");
        UUID grader = AttemptTestFixtures.createManageAccount(
                jdbc, "mc-res-grader-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(grader);

        var essayLine = grant(uEssay, "DS-BCA-FULL-MINI", 3);
        Attempt essayAttempt = startAndAwaitOpen(uEssay, "mc-res-essay-1", essayLine.entitlementId(), null);
        UUID essaySid = claimSession(uEssay, essayAttempt.getId());
        List<AttemptPart> essayParts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(essayAttempt.getId());
        AttemptItem essayItem = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(essayAttempt.getId()).stream()
                .filter(i -> i.getQuestionType() == QuestionType.ESSAY)
                .findFirst()
                .orElseThrow();
        AttemptItem scItem = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(essayAttempt.getId()).stream()
                .filter(i -> i.getPartId().equals(essayParts.get(1).getId())
                        && i.getQuestionType() == QuestionType.SINGLE_CHOICE)
                .findFirst()
                .orElseThrow();
        String scCorrect = firstCorrectOptionId(scItem);

        assertThat(performFinishPart(uEssay, essayAttempt.getId(), essayParts.get(0).getId(), essaySid,
                        new FinishPartRequest(List.of(new FinalAnswerChange(
                                essayItem.getId(), 1L, new AnswerValue.Essay("<p>Bài viết tự luận có tiêu chí</p>", 6)))))
                        .getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinishPart(uEssay, essayAttempt.getId(), essayParts.get(1).getId(), essaySid,
                        new FinishPartRequest(List.of(new FinalAnswerChange(
                                scItem.getId(), 1L, new AnswerValue.SingleChoice(scCorrect)))))
                        .getResponse().getStatus())
                .isEqualTo(200);
        confirmChoiceAndAwaitOpen(uEssay, essayAttempt.getId(), essayParts.get(2).getId(), essaySid, "CA2");
        assertThat(performSubmit(uEssay, essayAttempt.getId(), "mc-sub-essay-1", essaySid, new SubmitAttemptRequest(List.of()))
                        .getResponse().getStatus())
                .isEqualTo(200);
        outboxRelay.relayBatch(500);

        ObjectNode origSnap = questionSourcePort
                .loadVersions(List.of(new VersionKey(essayItem.getQuestionId(), essayItem.getQuestionVersionNo())))
                .getFirst()
                .snapshot()
                .deepCopy();
        ObjectNode rubricSnap = origSnap.deepCopy();
        ArrayNode rubricArr = objectMapper.createArrayNode();
        rubricArr.add(objectMapper.createObjectNode().put("id", "c1").put("description", "Nội dung").put("points", new BigDecimal("1")));
        rubricArr.add(objectMapper.createObjectNode().put("id", "c2").put("description", "Trình bày").put("points", new BigDecimal("2")));
        ((ObjectNode) rubricSnap.path("body")).set("rubric", rubricArr);

        try {
            jdbc.update("UPDATE attempt.attempt_item SET points_max = 0.1250 WHERE id = ?", essayItem.getId());
            jdbc.update(
                    "UPDATE questionbank.question_version SET snapshot = ?::jsonb WHERE question_id = ? AND version_no = ?",
                    objectMapper.writeValueAsString(rubricSnap),
                    essayItem.getQuestionId(),
                    essayItem.getQuestionVersionNo());

            // 1. Preliminary result with AI draft READY (0.0417 + 0.0833 = 0.1250, HIGH)
            String aiDraftJson = """
                    {
                      "criteria": [
                        {"id": "c1", "points": 0.0417, "reason": "Lập luận đầy đủ"},
                        {"id": "c2", "points": 0.0833, "reason": "Bố cục rõ ràng"}
                      ],
                      "points": 0.1250,
                      "summary": "Bài làm đạt mức tối đa theo tiêu chí.",
                      "confidence": "HIGH"
                    }
                    """;
            jdbc.update(
                    """
                    INSERT INTO attempt.essay_ai_draft
                        (item_id, auto_decision, auto_decided_at, state, draft, output_id, published_at, version, updated_at)
                    VALUES (?, 'REQUESTED', ?, 'READY', ?::jsonb, ?, ?, 0, ?)
                    ON CONFLICT (item_id) DO UPDATE
                    SET state = EXCLUDED.state,
                        draft = EXCLUDED.draft,
                        output_id = EXCLUDED.output_id,
                        published_at = EXCLUDED.published_at,
                        updated_at = EXCLUDED.updated_at
                    """,
                    essayItem.getId(),
                    Timestamp.from(mutableClock.instant()),
                    aiDraftJson,
                    Ids.newId(),
                    Timestamp.from(mutableClock.instant()),
                    Timestamp.from(mutableClock.instant()));

            certifier.certify("api/attempts-result-200-preliminary.json", 200,
                    performGetResult(uEssay, essayAttempt.getId()), RESULT_DYNAMIC_FIELDS);

            // 2. Finalize essay with 0.0417 + 0.0833 = 0.1250 -> review shows scaled max & 0.0001 unit, result shows appeal status
            assertThat(mockMvc.perform(post("/api/v1/admin/grading/items/{id}/claim", essayItem.getId())
                            .with(asUser(grader, "grader", Permissions.GRADING_MODIFY)))
                    .andReturn().getResponse().getStatus()).isEqualTo(200);
            assertThat(mockMvc.perform(post("/api/v1/admin/grading/items/{id}/finalize", essayItem.getId())
                            .with(asUser(grader, "grader", Permissions.GRADING_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new FinalizeEssayRequest(
                                    null,
                                    List.of(
                                            new EssayCriterionInput("c1", new BigDecimal("0.0417"), "Ý chính rõ"),
                                            new EssayCriterionInput("c2", new BigDecimal("0.0833"), "Diễn đạt mạch lạc")),
                                    new BigDecimal("0.1250"),
                                    "Đạt trọn điểm câu tự luận"))))
                    .andReturn().getResponse().getStatus()).isEqualTo(200);

            certifyWithSchema("api/attempts-review-200-essay-rubric-unit.json", "getReview", 200,
                    performGetReview(uEssay, essayAttempt.getId()), REVIEW_DYNAMIC_FIELDS);

            certifier.certify("api/attempts-result-200-appeal.json", 200,
                    performGetResult(uEssay, essayAttempt.getId()), RESULT_DYNAMIC_FIELDS);

            // 3. Submit appeal 200 and duplicate open appeal 409 REGRADE_ALREADY_OPEN
            MvcResult appealOk = mockMvc.perform(post("/api/v1/me/attempts/{id}/appeals", essayAttempt.getId())
                            .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                            .header("Idempotency-Key", "mc-appeal-1")
                            .with(AttemptTestFixtures.asExamUser(uEssay, "learner"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new SubmitAppealRequest(
                                    List.of(essayItem.getId()),
                                    "Em xin phúc khảo câu tự luận này để kiểm tra lại điểm từng tiêu chí"))))
                    .andReturn();
            certifyWithSchema("api/attempts-appeals-200.json", "submitAttemptAppeal", 200, appealOk, Set.of("submittedAt"));

            MvcResult appealAlreadyOpen = mockMvc.perform(post("/api/v1/me/attempts/{id}/appeals", essayAttempt.getId())
                            .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                            .header("Idempotency-Key", "mc-appeal-2")
                            .with(AttemptTestFixtures.asExamUser(uEssay, "learner"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new SubmitAppealRequest(
                                    List.of(essayItem.getId()),
                                    "Em gửi thêm một yêu cầu phúc khảo nữa khi yêu cầu đầu chưa đóng"))))
                    .andReturn();
            certifyWithSchema(
                    "api/attempts-appeals-409-regrade-already-open.json",
                    "submitAttemptAppeal",
                    409,
                    appealAlreadyOpen,
                    Set.of("traceId"));

            // 4. Separate attempt past 7-day window -> 422 APPEAL_WINDOW_CLOSED
            Attempt expiredAttempt = startAndAwaitOpen(uEssay, "mc-res-essay-2", essayLine.entitlementId(), null);
            UUID expSid = claimSession(uEssay, expiredAttempt.getId());
            List<AttemptPart> expParts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(expiredAttempt.getId());
            AttemptItem expEssay = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(expiredAttempt.getId()).stream()
                    .filter(i -> i.getQuestionType() == QuestionType.ESSAY)
                    .findFirst()
                    .orElseThrow();
            assertThat(performFinishPart(uEssay, expiredAttempt.getId(), expParts.get(0).getId(), expSid,
                            new FinishPartRequest(List.of(new FinalAnswerChange(
                                    expEssay.getId(), 1L, new AnswerValue.Essay("<p>Bài quá hạn phúc khảo</p>", 5)))))
                            .getResponse().getStatus())
                    .isEqualTo(200);
            assertThat(performFinishPart(uEssay, expiredAttempt.getId(), expParts.get(1).getId(), expSid,
                            new FinishPartRequest(List.of())).getResponse().getStatus())
                    .isEqualTo(200);
            confirmChoiceAndAwaitOpen(uEssay, expiredAttempt.getId(), expParts.get(2).getId(), expSid, "CA2");
            assertThat(performSubmit(uEssay, expiredAttempt.getId(), "mc-sub-essay-2", expSid, new SubmitAttemptRequest(List.of()))
                            .getResponse().getStatus())
                    .isEqualTo(200);
            outboxRelay.relayBatch(500);

            jdbc.update("UPDATE attempt.attempt_item SET points_max = 0.1250 WHERE id = ?", expEssay.getId());
            assertThat(mockMvc.perform(post("/api/v1/admin/grading/items/{id}/claim", expEssay.getId())
                            .with(asUser(grader, "grader", Permissions.GRADING_MODIFY)))
                    .andReturn().getResponse().getStatus()).isEqualTo(200);
            assertThat(mockMvc.perform(post("/api/v1/admin/grading/items/{id}/finalize", expEssay.getId())
                            .with(asUser(grader, "grader", Permissions.GRADING_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new FinalizeEssayRequest(
                                    null,
                                    List.of(
                                            new EssayCriterionInput("c1", new BigDecimal("0.0417"), null),
                                            new EssayCriterionInput("c2", new BigDecimal("0.0833"), null)),
                                    new BigDecimal("0.1250"),
                                    "Chấm xong"))))
                    .andReturn().getResponse().getStatus()).isEqualTo(200);

            mutableClock.advance(Duration.ofDays(8));
            MvcResult appealClosed = mockMvc.perform(post("/api/v1/me/attempts/{id}/appeals", expiredAttempt.getId())
                            .header(HttpHeaders.ACCEPT_LANGUAGE, "vi")
                            .header("Idempotency-Key", "mc-appeal-closed")
                            .with(AttemptTestFixtures.asExamUser(uEssay, "learner"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new SubmitAppealRequest(
                                    List.of(expEssay.getId()),
                                    "Em gửi yêu cầu phúc khảo sau khi đã quá hạn 7 ngày kể từ lúc có điểm"))))
                    .andReturn();
            certifyWithSchema(
                    "api/attempts-appeals-422-appeal-window-closed.json",
                    "submitAttemptAppeal",
                    422,
                    appealClosed,
                    Set.of("traceId"));
        } finally {
            jdbc.update(
                    "UPDATE questionbank.question_version SET snapshot = ?::jsonb WHERE question_id = ? AND version_no = ?",
                    objectMapper.writeValueAsString(origSnap),
                    essayItem.getQuestionId(),
                    essayItem.getQuestionVersionNo());
        }
    }

    private void certifyWithSchema(
            String relativePath, String operationId, int expectedStatus, MvcResult result, Set<String> dynamicFields)
            throws Exception {
        int actualStatus = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(actualStatus).as("%s HTTP status (body=%s)", relativePath, body).isEqualTo(expectedStatus);
        JsonNode payload = objectMapper.readTree(body);
        List<MobileContractSchema.Violation> violations =
                mobileSchema.validateResponse(operationId, expectedStatus, payload);
        assertThat(violations)
                .as("%s must conform to openapi-mobile.json (%s %d)", relativePath, operationId, expectedStatus)
                .isEmpty();
        certifier.certify(relativePath, expectedStatus, result, dynamicFields);
    }

    private UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    private GrantOrderResult.Line grant(UUID userId, String examCode, int attempts) {
        UUID examId = AttemptTestFixtures.dsExamId(jdbc, examCode);
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        return AttemptTestFixtures.grantExam(
                grantService, userId, examId, attempts, List.of(), serving.version().versionNo());
    }

    private Attempt startAndAwaitOpen(UUID userId, String keyPrefix, UUID entitlementId, String preparationToken)
            throws Exception {
        MvcResult startRes = mockMvc.perform(post("/api/v1/me/attempts")
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", keyPrefix + "-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new StartAttemptRequest(entitlementId, preparationToken))))
                .andReturn();
        assertThat(startRes.getResponse().getStatus()).isEqualTo(202);
        return awaitState(UUID.fromString(json(startRes).path("attemptId").asText()), AttemptState.IN_PROGRESS);
    }

    private UUID claimSession(UUID userId, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/me/attempts/{id}/session", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        return UUID.fromString(json(res).path("sessionId").asText());
    }

    private MvcResult performFinishPart(UUID userId, UUID attemptId, UUID partId, UUID sessionId, FinishPartRequest req)
            throws Exception {
        return mockMvc.perform(post("/api/v1/me/attempts/{id}/parts/{partId}/finish", attemptId, partId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("X-Attempt-Session", sessionId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andReturn();
    }

    private void confirmChoiceAndAwaitOpen(
            UUID userId, UUID attemptId, UUID partId, UUID sessionId, String optionCode)
            throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/me/attempts/{id}/parts/{partId}/choice", attemptId, partId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", "mc-ch-" + UUID.randomUUID())
                        .header("X-Attempt-Session", sessionId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ConfirmPartChoiceRequest(optionCode, null))))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(202);
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            if (attemptPartRepository.findById(partId).orElseThrow().getState() == PartState.OPEN) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for part " + partId + " to reach OPEN");
    }

    private MvcResult performSubmit(UUID userId, UUID attemptId, String key, UUID sessionId, SubmitAttemptRequest req)
            throws Exception {
        return mockMvc.perform(post("/api/v1/me/attempts/{id}/submit", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", key)
                        .header("X-Attempt-Session", sessionId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andReturn();
    }

    private MvcResult performGetResult(UUID userId, UUID attemptId) throws Exception {
        return mockMvc.perform(get("/api/v1/me/attempts/{id}/result", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
    }

    private MvcResult performGetReview(UUID userId, UUID attemptId) throws Exception {
        return mockMvc.perform(get("/api/v1/me/attempts/{id}/review", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andReturn();
    }

    private String firstCorrectOptionId(AttemptItem item) {
        var snap = questionSourcePort
                .loadVersions(List.of(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo())))
                .getFirst()
                .snapshot();
        for (JsonNode opt : snap.path("body").path("options")) {
            if (opt.path("correct").asBoolean(false)) {
                return opt.path("id").asText();
            }
        }
        throw new IllegalStateException("No correct option found for " + item.getQuestionId());
    }

    private Attempt awaitState(UUID attemptId, AttemptState... targets) throws InterruptedException {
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
        Attempt latest = attemptRepository.findById(attemptId).orElse(null);
        throw new AssertionError("Timed out waiting for attempt " + attemptId + " -> " + targetSet
                + ", actual=" + (latest == null ? "MISSING" : latest.getState()));
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
