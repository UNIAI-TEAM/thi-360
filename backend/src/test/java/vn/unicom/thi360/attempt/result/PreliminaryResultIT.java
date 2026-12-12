package vn.unicom.thi360.attempt.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.api.EssayCriterionInput;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.api.BulkQuestionStatusRequest;
import vn.unicom.thi360.questionbank.api.SaveQuestionRequest;
import vn.unicom.thi360.questionbank.domain.QuestionBody;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.ForbiddenKeysAssert;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Import(AttemptTestFixtures.MutableClockConfig.class)
class PreliminaryResultIT extends AbstractIntegrationTest {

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
    @Autowired private AttemptItemRepository attemptItemRepository;
    @Autowired private OutboxRelay outboxRelay;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdQuestionIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        AttemptTestFixtures.ensureDsBuilt(context);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        drainOutbox();
    }

    @AfterEach
    void tearDown() {
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        for (UUID userId : createdUserIds) {
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUserIds.clear();
        AttemptTestFixtures.cleanupSyntheticQuestions(jdbc, createdQuestionIds);
        createdQuestionIds.clear();
    }

    @Test
    void ac1_preliminaryItemsAndTotal() throws Exception {
        PendingTwoEssayFixture fx = createTwoEssayAttempt("prelim-ac1", defaultTwoCriteria(), defaultTwoCriteria());

        insertReadyDraft(
                fx.essay1().getId(),
                "HIGH",
                "7",
                "Bài làm nắm vững trọng tâm",
                """
                [
                  {"id":"c1","points":3,"reason":"Bố cục rõ ràng"},
                  {"id":"c2","points":4,"reason":"Phân tích sâu sắc"}
                ]
                """);
        insertReadyDraft(
                fx.essay2().getId(),
                "MEDIUM",
                "6",
                "Ý chính đầy đủ nhưng cần dẫn chứng",
                """
                [
                  {"id":"c1","points":2,"reason":"Mở bài gọn"},
                  {"id":"c2","points":4,"reason":"Lập luận khá ổn"}
                ]
                """);

        JsonNode result = getResultJson(fx.student(), fx.attemptId());
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(result);

        assertThat(result.path("state").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(result.has("displayScore")).isFalse();
        assertThat(result.has("rawScore")).isFalse();
        assertThat(result.path("rawMaxScore").decimalValue()).isEqualByComparingTo("50");
        assertThat(result.path("essayAiPending").asBoolean()).isFalse();

        JsonNode preliminary = result.path("preliminary");
        assertThat(preliminary.isMissingNode() || preliminary.isNull())
                .withFailMessage("expected preliminary.total.rawScore 43 but preliminary was null")
                .isFalse();

        JsonNode items = preliminary.path("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("itemId").asText()).isEqualTo(fx.essay1().getId().toString());
        assertThat(items.get(0).path("points").decimalValue()).isEqualByComparingTo("7");
        assertThat(items.get(0).path("max").decimalValue()).isEqualByComparingTo("10");
        assertThat(items.get(0).path("summary").asText()).isEqualTo("Bài làm nắm vững trọng tâm");
        assertThat(items.get(0).path("criteria")).hasSize(2);
        assertThat(items.get(0).path("criteria").get(0).path("reason").asText()).isEqualTo("Bố cục rõ ràng");
        assertThat(items.get(0).path("criteria").get(0).path("name").asText()).isEqualTo("Bố cục");

        assertThat(items.get(1).path("itemId").asText()).isEqualTo(fx.essay2().getId().toString());
        assertThat(items.get(1).path("points").decimalValue()).isEqualByComparingTo("6");
        assertThat(items.get(1).path("max").decimalValue()).isEqualByComparingTo("10");
        assertThat(items.get(1).path("summary").asText()).isEqualTo("Ý chính đầy đủ nhưng cần dẫn chứng");

        JsonNode total = preliminary.path("total");
        assertThat(total.isMissingNode() || total.isNull()).isFalse();
        assertThat(total.path("rawScore").decimalValue()).isEqualByComparingTo("43");
        assertThat(total.path("displayScore").decimalValue()).isEqualByComparingTo("43");
        assertThat(total.path("scaleMax").decimalValue()).isEqualByComparingTo("50");
    }

    @Test
    void lowConfidence() throws Exception {
        PendingTwoEssayFixture fx = createTwoEssayAttempt("prelim-low", defaultTwoCriteria(), defaultTwoCriteria());

        insertReadyDraft(
                fx.essay1().getId(),
                "HIGH",
                "7",
                "Nhận xét câu 1",
                """
                [
                  {"id":"c1","points":3,"reason":"Lý do câu 1 tiêu chí 1"},
                  {"id":"c2","points":4,"reason":"Lý do câu 1 tiêu chí 2"}
                ]
                """);
        insertReadyDraft(
                fx.essay2().getId(),
                "LOW",
                "6",
                "Không chắc chắn ở câu 2",
                """
                [
                  {"id":"c1","points":2,"reason":"Lý do ẩn câu 2"},
                  {"id":"c2","points":4,"reason":"Lý do ẩn câu 2 b"}
                ]
                """);

        String raw = getResultRaw(fx.student(), fx.attemptId());
        JsonNode result = objectMapper.readTree(raw);
        assertThat(raw).doesNotContain("Lý do ẩn câu 2").doesNotContain("Không chắc chắn ở câu 2");

        JsonNode preliminary = result.path("preliminary");
        assertThat(preliminary.isMissingNode() || preliminary.isNull()).isFalse();
        assertThat(preliminary.path("items")).hasSize(1);
        assertThat(preliminary.path("items").get(0).path("itemId").asText())
                .isEqualTo(fx.essay1().getId().toString());
        assertThat(preliminary.path("items").get(0).path("points").decimalValue()).isEqualByComparingTo("7");
        assertThat(preliminary.has("total")).isFalse();
    }

    @Test
    void partialFinal() throws Exception {
        PendingTwoEssayFixture fx = createTwoEssayAttempt("prelim-partial", List.of(), List.of());

        insertReadyDraft(fx.essay1().getId(), "HIGH", "7", "AI câu 1", "[]");
        insertReadyDraft(fx.essay2().getId(), "MEDIUM", "6", "AI câu 2", "[]");

        UUID grader = createManager("prelim-grader");
        claimAndFinalize(grader, fx.essay1().getId(), new BigDecimal("8"), List.of(), "Giáo viên chấm 8");

        JsonNode partialResult = getResultJson(fx.student(), fx.attemptId());
        assertThat(partialResult.path("state").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(partialResult.has("rawScore")).isFalse();
        assertThat(partialResult.has("displayScore")).isFalse();

        JsonNode partialPrelim = partialResult.path("preliminary");
        assertThat(partialPrelim.path("items")).hasSize(1);
        assertThat(partialPrelim.path("items").get(0).path("itemId").asText())
                .isEqualTo(fx.essay2().getId().toString());
        assertThat(partialPrelim.path("total").path("rawScore").decimalValue()).isEqualByComparingTo("44");
        assertThat(partialPrelim.path("total").path("scaleMax").decimalValue()).isEqualByComparingTo("50");

        claimAndFinalize(grader, fx.essay2().getId(), new BigDecimal("6"), List.of(), "Giáo viên chấm 6");

        JsonNode scoredResult = getResultJson(fx.student(), fx.attemptId());
        assertThat(scoredResult.path("state").asText()).isEqualTo("SCORED");
        assertThat(scoredResult.has("preliminary")).isFalse();
        assertThat(scoredResult.path("rawScore").decimalValue()).isEqualByComparingTo("44");
        assertThat(scoredResult.path("displayScore").decimalValue()).isEqualByComparingTo("44");
    }

    @Test
    void regrading() throws Exception {
        PendingTwoEssayFixture fx = createTwoEssayAttempt("prelim-regrade", List.of(), List.of());

        insertReadyDraft(fx.essay1().getId(), "HIGH", "7", "AI câu 1", "[]");
        insertReadyDraft(fx.essay2().getId(), "HIGH", "6", "AI câu 2", "[]");

        UUID grader = createManager("prelim-regrade-grader");
        claimAndFinalize(grader, fx.essay1().getId(), new BigDecimal("8"), List.of(), "Chốt câu 1");
        claimAndFinalize(grader, fx.essay2().getId(), new BigDecimal("7"), List.of(), "Chốt câu 2");

        jdbc.update(
                "UPDATE attempt.attempt SET state = 'PENDING_REVIEW', regrading = true WHERE id = ?",
                fx.attemptId());
        jdbc.update(
                "UPDATE attempt.attempt_item SET outcome = 'PENDING_REVIEW', earned_points = NULL WHERE id = ?",
                fx.essay1().getId());

        JsonNode result = getResultJson(fx.student(), fx.attemptId());
        assertThat(result.path("state").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(result.path("regrading").asBoolean()).isTrue();
        assertThat(result.has("preliminary")).isFalse();
        assertThat(result.path("essayAiPending").asBoolean()).isFalse();
        assertThat(result.path("displayScore").decimalValue()).isEqualByComparingTo("45");

        JsonNode review = getReviewJson(fx.student(), fx.attemptId());
        for (JsonNode item : review.path("items")) {
            assertThat(item.has("preliminary")).isFalse();
        }
    }

    @Test
    void review() throws Exception {
        UUID student = createStudent("prelim-review");
        UUID adminId = UUID.randomUUID();

        UUID setQId = createReadyQuestionSetWithTwoMcqChildren(adminId);
        UUID standaloneEssayQ = createReadyEssayQuestion(adminId, defaultTwoCriteria(), "Hướng dẫn chấm bí mật", "Bài mẫu bí mật");
        UUID childEssayQ = createReadyEssayQuestion(adminId, defaultTwoCriteria(), "Hướng dẫn câu con bí mật", "Bài mẫu câu con bí mật");
        UUID lowEssayQ = createReadyEssayQuestion(adminId, defaultTwoCriteria(), "Hướng dẫn câu low", "Bài mẫu câu low");

        List<UUID> setChildIds = jdbc.queryForList(
                "SELECT id FROM questionbank.question WHERE parent_id = ? ORDER BY position",
                UUID.class,
                setQId);
        UUID mcChildQ = setChildIds.getFirst();

        Attempt attempt = startMiniMathAttempt(student);
        List<AttemptItem> allItems = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId());
        assertThat(allItems).hasSizeGreaterThanOrEqualTo(5);
        for (AttemptItem item : allItems) {
            jdbc.update("UPDATE attempt.attempt_item SET parent_item_id = NULL, in_scope = true WHERE id = ?", item.getId());
        }
        for (int i = 5; i < allItems.size(); i++) {
            jdbc.update("UPDATE attempt.attempt_item SET in_scope = false WHERE id = ?", allItems.get(i).getId());
        }

        AttemptItem parentSet = allItems.get(0);
        AttemptItem childMc = allItems.get(1);
        AttemptItem childEssay = allItems.get(2);
        AttemptItem standaloneEssay = allItems.get(3);
        AttemptItem lowEssay = allItems.get(4);

        jdbc.update(
                "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'QUESTION_SET', display_no = NULL, unit_count = 0, points_max = 12.0, scoring_rule = NULL WHERE id = ?",
                setQId,
                parentSet.getId());
        jdbc.update(
                "UPDATE attempt.attempt_item SET parent_item_id = ?, question_id = ?, question_version_no = 1, question_type = 'SINGLE_CHOICE', points_max = 2.0, scoring_rule = NULL, option_order = '[\"c1\",\"c2\"]'::jsonb WHERE id = ?",
                parentSet.getId(),
                mcChildQ,
                childMc.getId());
        jdbc.update(
                "UPDATE attempt.attempt_item SET parent_item_id = ?, question_id = ?, question_version_no = 1, question_type = 'ESSAY', points_max = 10.0, scoring_rule = NULL WHERE id = ?",
                parentSet.getId(),
                childEssayQ,
                childEssay.getId());
        jdbc.update(
                "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'ESSAY', points_max = 10.0, scoring_rule = NULL WHERE id = ?",
                standaloneEssayQ,
                standaloneEssay.getId());
        jdbc.update(
                "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'ESSAY', points_max = 10.0, scoring_rule = NULL WHERE id = ?",
                lowEssayQ,
                lowEssay.getId());

        UUID sessionId = claimSession(student, attempt.getId());
        submitAttempt(student, attempt.getId(), sessionId, List.of(
                new FinalAnswerChange(childMc.getId(), 1L, new AnswerValue.SingleChoice("c1")),
                new FinalAnswerChange(childEssay.getId(), 1L, new AnswerValue.Essay("<p>Bài làm câu con</p>", 4)),
                new FinalAnswerChange(standaloneEssay.getId(), 1L, new AnswerValue.Essay("<p>Bài làm tự luận độc lập</p>", 5)),
                new FinalAnswerChange(lowEssay.getId(), 1L, new AnswerValue.Essay("<p>Bài làm câu low</p>", 4))));
        drainOutbox();

        insertReadyDraft(
                childEssay.getId(),
                "HIGH",
                "8",
                "AI nhận xét câu con",
                """
                [
                  {"id":"c1","points":4,"reason":"Lý do câu con c1"},
                  {"id":"c2","points":4,"reason":"Lý do câu con c2"}
                ]
                """);
        insertReadyDraft(
                standaloneEssay.getId(),
                "MEDIUM",
                "7",
                "AI nhận xét câu độc lập",
                """
                [
                  {"id":"c1","points":3,"reason":"Lý do độc lập c1"},
                  {"id":"c2","points":4,"reason":"Lý do độc lập c2"}
                ]
                """);
        insertReadyDraft(lowEssay.getId(), "LOW", "5", "AI không chắc", "[]");

        String rawReview = getReviewRaw(student, attempt.getId());
        JsonNode review = objectMapper.readTree(rawReview);
        ForbiddenKeysAssert.assertNoForbiddenKeys(
                review,
                Set.of("gradingGuide", "rubric", "sampleAnswer", "commonMistakes", "exactFraction"),
                "preliminary-review");
        assertThat(rawReview)
                .doesNotContain("Hướng dẫn chấm bí mật")
                .doesNotContain("Bài mẫu bí mật")
                .doesNotContain("Hướng dẫn câu con bí mật")
                .doesNotContain("Bài mẫu câu con bí mật")
                .doesNotContain("AI không chắc");

        JsonNode parentNode = findItem(review, parentSet.getId());
        assertThat(parentNode).isNotNull();
        assertThat(parentNode.path("body").path("passage").asText()).contains("Ngữ liệu chung câu chùm");
        assertThat(parentNode.has("solution")).isFalse();

        JsonNode childEssayNode = findItem(review, childEssay.getId());
        assertThat(childEssayNode).isNotNull();
        assertThat(childEssayNode.has("solution")).isFalse();
        assertThat(childEssayNode.has("essayFeedback")).isFalse();
        assertThat(childEssayNode.path("preliminary").path("points").decimalValue()).isEqualByComparingTo("8");
        assertThat(childEssayNode.path("preliminary").path("summary").asText()).isEqualTo("AI nhận xét câu con");
        assertThat(childEssayNode.path("preliminary").path("criteria")).hasSize(2);

        JsonNode standaloneNode = findItem(review, standaloneEssay.getId());
        assertThat(standaloneNode).isNotNull();
        assertThat(standaloneNode.has("solution")).isFalse();
        assertThat(standaloneNode.has("essayFeedback")).isFalse();
        assertThat(standaloneNode.path("preliminary").path("points").decimalValue()).isEqualByComparingTo("7");
        assertThat(standaloneNode.path("preliminary").path("summary").asText()).isEqualTo("AI nhận xét câu độc lập");

        assertThat(findItem(review, lowEssay.getId())).isNull();

        Attempt essayOnlySetAttempt = startMiniMathAttempt(student);
        List<AttemptItem> essayOnlyItems =
                attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(essayOnlySetAttempt.getId());
        assertThat(essayOnlyItems).hasSizeGreaterThanOrEqualTo(2);
        for (int i = 0; i < essayOnlyItems.size(); i++) {
            jdbc.update(
                    "UPDATE attempt.attempt_item SET parent_item_id = NULL, in_scope = ? WHERE id = ?",
                    i < 2,
                    essayOnlyItems.get(i).getId());
        }
        AttemptItem essayOnlyParent = essayOnlyItems.get(0);
        AttemptItem essayOnlyChild = essayOnlyItems.get(1);
        jdbc.update(
                "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'QUESTION_SET', display_no = NULL, unit_count = 0, points_max = 10.0, scoring_rule = NULL WHERE id = ?",
                setQId,
                essayOnlyParent.getId());
        jdbc.update(
                "UPDATE attempt.attempt_item SET parent_item_id = ?, question_id = ?, question_version_no = 1, question_type = 'ESSAY', points_max = 10.0, scoring_rule = NULL WHERE id = ?",
                essayOnlyParent.getId(),
                childEssayQ,
                essayOnlyChild.getId());

        UUID essayOnlySessionId = claimSession(student, essayOnlySetAttempt.getId());
        submitAttempt(student, essayOnlySetAttempt.getId(), essayOnlySessionId, List.of(
                new FinalAnswerChange(
                        essayOnlyChild.getId(), 1L, new AnswerValue.Essay("<p>Bài làm chùm chỉ tự luận</p>", 6))));
        drainOutbox();

        insertReadyDraft(
                essayOnlyChild.getId(),
                "HIGH",
                "8",
                "AI nhận xét câu con duy nhất",
                """
                [
                  {"id":"c1","points":4,"reason":"Lý do c1"},
                  {"id":"c2","points":4,"reason":"Lý do c2"}
                ]
                """);

        String rawEssayOnlyReview = getReviewRaw(student, essayOnlySetAttempt.getId());
        JsonNode essayOnlyReview = objectMapper.readTree(rawEssayOnlyReview);
        ForbiddenKeysAssert.assertNoForbiddenKeys(
                essayOnlyReview,
                Set.of("gradingGuide", "rubric", "sampleAnswer", "commonMistakes", "exactFraction"),
                "preliminary-review-essay-only-set");
        assertThat(rawEssayOnlyReview)
                .doesNotContain("Hướng dẫn câu con bí mật")
                .doesNotContain("Bài mẫu câu con bí mật");

        JsonNode essayOnlyParentNode = findItem(essayOnlyReview, essayOnlyParent.getId());
        assertThat(essayOnlyParentNode).isNotNull();
        assertThat(essayOnlyParentNode.path("body").path("passage").asText()).contains("Ngữ liệu chung câu chùm");
        assertThat(essayOnlyParentNode.has("solution")).isFalse();
        assertThat(essayOnlyParentNode.has("earnedPoints")).isFalse();
        assertThat(essayOnlyParentNode.has("outcome")).isFalse();

        JsonNode essayOnlyChildNode = findItem(essayOnlyReview, essayOnlyChild.getId());
        assertThat(essayOnlyChildNode).isNotNull();
        assertThat(essayOnlyChildNode.has("solution")).isFalse();
        assertThat(essayOnlyChildNode.has("essayFeedback")).isFalse();
        assertThat(essayOnlyChildNode.path("preliminary").path("points").decimalValue()).isEqualByComparingTo("8");
    }

    @Test
    void aiPending() throws Exception {
        PendingTwoEssayFixture fx = createTwoEssayAttempt("prelim-aipending", List.of(), List.of());

        insertStateDraft(fx.essay1().getId(), "GENERATING");
        insertReadyDraft(fx.essay2().getId(), "HIGH", "6", "AI câu 2", "[]");

        JsonNode whileGenerating = getResultJson(fx.student(), fx.attemptId());
        assertThat(whileGenerating.path("essayAiPending").asBoolean()).isTrue();
        assertThat(whileGenerating.path("preliminary").path("items")).hasSize(1);
        assertThat(whileGenerating.path("preliminary").has("total")).isFalse();

        jdbc.update(
                """
                UPDATE attempt.essay_ai_draft
                SET state = 'READY',
                    draft = '{"criteria":[],"points":7,"summary":"AI câu 1 xong","confidence":"HIGH"}'::jsonb,
                    output_id = gen_random_uuid(),
                    published_at = now(),
                    updated_at = now()
                WHERE item_id = ?
                """,
                fx.essay1().getId());

        JsonNode afterDone = getResultJson(fx.student(), fx.attemptId());
        assertThat(afterDone.path("essayAiPending").asBoolean()).isFalse();
        assertThat(afterDone.path("preliminary").path("items")).hasSize(2);
        assertThat(afterDone.path("preliminary").path("total").path("rawScore").decimalValue())
                .isEqualByComparingTo("43");
    }

    @Test
    void criterionMax() throws Exception {
        List<QuestionBody.EssayCriterion> weights112 = List.of(
                new QuestionBody.EssayCriterion("c1", "Mở bài", new BigDecimal("1")),
                new QuestionBody.EssayCriterion("c2", "Thân bài", new BigDecimal("1")),
                new QuestionBody.EssayCriterion("c3", "Kết luận", new BigDecimal("2")));
        PendingTwoEssayFixture fx = createTwoEssayAttempt("prelim-cmax", weights112, List.of());

        insertReadyDraft(
                fx.essay1().getId(),
                "HIGH",
                "9.5",
                "Tốt",
                """
                [
                  {"id":"c1","points":2.5,"reason":"Đủ ý mở bài"},
                  {"id":"c2","points":2.0,"reason":"Phân tích tốt"},
                  {"id":"c3","points":5.0,"reason":"Kết luận sắc bén"}
                ]
                """);

        String rawResult = getResultRaw(fx.student(), fx.attemptId());
        JsonNode result = objectMapper.readTree(rawResult);
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(result);
        JsonNode prelimCriteria = result.path("preliminary").path("items").get(0).path("criteria");
        assertThat(prelimCriteria).hasSize(3);
        assertThat(prelimCriteria.get(0).path("max").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(prelimCriteria.get(1).path("max").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(prelimCriteria.get(2).path("max").decimalValue()).isEqualByComparingTo("5");
        assertThat(prelimCriteria.get(0).has("weight")).isFalse();

        JsonNode pendingReview = getReviewJson(fx.student(), fx.attemptId());
        JsonNode pendingEssayNode = findItem(pendingReview, fx.essay1().getId());
        assertThat(pendingEssayNode).isNotNull();
        JsonNode reviewPrelimCriteria = pendingEssayNode.path("preliminary").path("criteria");
        assertThat(reviewPrelimCriteria.get(0).path("max").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(reviewPrelimCriteria.get(1).path("max").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(reviewPrelimCriteria.get(2).path("max").decimalValue()).isEqualByComparingTo("5");

        jdbc.update(
                """
                UPDATE attempt.attempt_item
                SET earned_points = 9.0000,
                    outcome = 'PARTIAL',
                    grading_detail = '{"wordCount":5,"exactFraction":"9","comment":"Chốt điểm","criteria":[{"id":"c1","points":2.5,"comment":"Tốt"},{"id":"c2","points":2.0,"comment":"Khá"},{"id":"c3","points":4.5,"comment":"Rõ"}]}'::jsonb
                WHERE id = ?
                """,
                fx.essay1().getId());
        jdbc.update(
                """
                UPDATE attempt.attempt_item
                SET earned_points = 6.0000,
                    outcome = 'PARTIAL',
                    grading_detail = '{"wordCount":5,"exactFraction":"6","comment":"Ổn"}'::jsonb
                WHERE id = ?
                """,
                fx.essay2().getId());
        jdbc.update(
                "UPDATE attempt.attempt SET state = 'SCORED', raw_score = 45.0000, display_score = 45.0000, graded_at = now() WHERE id = ?",
                fx.attemptId());

        String rawScoredReview = getReviewRaw(fx.student(), fx.attemptId());
        JsonNode scoredReview = objectMapper.readTree(rawScoredReview);
        ForbiddenKeysAssert.assertNoForbiddenKeys(
                scoredReview,
                Set.of("gradingGuide", "rubric", "sampleAnswer", "commonMistakes", "exactFraction"),
                "criterion-max-scored-review");
        JsonNode scoredEssayNode = findItem(scoredReview, fx.essay1().getId());
        assertThat(scoredEssayNode).isNotNull();
        assertThat(scoredEssayNode.has("preliminary")).isFalse();
        JsonNode feedbackCriteria = scoredEssayNode.path("essayFeedback").path("criteria");
        assertThat(feedbackCriteria).hasSize(3);
        assertThat(feedbackCriteria.get(0).path("max").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(feedbackCriteria.get(1).path("max").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(feedbackCriteria.get(2).path("max").decimalValue()).isEqualByComparingTo("5");
        assertThat(feedbackCriteria.get(0).has("weight")).isFalse();
    }

    @Test
    void unitTenThousandth() throws Exception {
        UUID student = createStudent("prelim-10k");
        UUID adminId = UUID.randomUUID();
        List<QuestionBody.EssayCriterion> weights12 = List.of(
                new QuestionBody.EssayCriterion("c1", "Ý 1", new BigDecimal("1")),
                new QuestionBody.EssayCriterion("c2", "Ý 2", new BigDecimal("2")));
        UUID essayQ = createReadyEssayQuestion(adminId, weights12, "HD chấm 0.125", "Mẫu 0.125");

        Attempt attempt = startMiniMathAttempt(student);
        List<AttemptItem> leafItems = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId())
                .stream()
                .filter(i -> i.getQuestionType() != QuestionType.QUESTION_SET)
                .toList();
        AttemptItem essayItem = leafItems.getLast();
        jdbc.update(
                "UPDATE attempt.attempt_item SET parent_item_id = NULL, question_id = ?, question_version_no = 1, question_type = 'ESSAY', points_max = 0.1250, scoring_rule = NULL WHERE id = ?",
                essayQ,
                essayItem.getId());

        UUID sessionId = claimSession(student, attempt.getId());
        submitAttempt(student, attempt.getId(), sessionId, List.of(
                new FinalAnswerChange(essayItem.getId(), 1L, new AnswerValue.Essay("<p>Trả lời chuẩn</p>", 3))));
        drainOutbox();

        insertReadyDraft(
                essayItem.getId(),
                "HIGH",
                "0.125",
                "Đạt tối đa",
                """
                [
                  {"id":"c1","points":0.0417,"reason":"Đủ ý 1"},
                  {"id":"c2","points":0.0833,"reason":"Đủ ý 2"}
                ]
                """);

        JsonNode prelimResult = getResultJson(student, attempt.getId());
        JsonNode preliminary = prelimResult.path("preliminary");
        assertThat(preliminary.isMissingNode() || preliminary.isNull())
                .withFailMessage("expected preliminary total 0.125 but preliminary was null")
                .isFalse();

        BigDecimal prelimTotalRaw = preliminary.path("total").path("rawScore").decimalValue();
        BigDecimal prelimTotalDisplay = preliminary.path("total").path("displayScore").decimalValue();
        assertThat(prelimTotalRaw).isEqualByComparingTo("0.125");
        assertThat(prelimTotalDisplay).isEqualByComparingTo("0.125");

        JsonNode prelimCriteria = preliminary.path("items").get(0).path("criteria");
        assertThat(prelimCriteria.get(0).path("points").decimalValue()).isEqualByComparingTo("0.0417");
        assertThat(prelimCriteria.get(0).path("max").decimalValue()).isEqualByComparingTo("0.0417");
        assertThat(prelimCriteria.get(1).path("points").decimalValue()).isEqualByComparingTo("0.0833");
        assertThat(prelimCriteria.get(1).path("max").decimalValue()).isEqualByComparingTo("0.0833");

        UUID grader = createManager("prelim-10k-grader");
        claimAndFinalize(
                grader,
                essayItem.getId(),
                new BigDecimal("0.125"),
                List.of(
                        new EssayCriterionInput("c1", new BigDecimal("0.0417"), "Đạt 1"),
                        new EssayCriterionInput("c2", new BigDecimal("0.0833"), "Đạt 2")),
                "Chốt 0.125");

        JsonNode officialResult = getResultJson(student, attempt.getId());
        assertThat(officialResult.path("state").asText()).isEqualTo("SCORED");
        assertThat(officialResult.has("preliminary")).isFalse();
        assertThat(officialResult.path("rawScore").decimalValue()).isEqualByComparingTo(prelimTotalRaw);
        assertThat(officialResult.path("displayScore").decimalValue()).isEqualByComparingTo(prelimTotalDisplay);

        JsonNode officialReview = getReviewJson(student, attempt.getId());
        JsonNode essayNode = findItem(officialReview, essayItem.getId());
        assertThat(essayNode).isNotNull();
        JsonNode fbCriteria = essayNode.path("essayFeedback").path("criteria");
        assertThat(fbCriteria.get(0).path("points").decimalValue()).isEqualByComparingTo("0.0417");
        assertThat(fbCriteria.get(0).path("max").decimalValue()).isEqualByComparingTo("0.0417");
        assertThat(fbCriteria.get(1).path("points").decimalValue()).isEqualByComparingTo("0.0833");
        assertThat(fbCriteria.get(1).path("max").decimalValue()).isEqualByComparingTo("0.0833");
    }

    private record PendingTwoEssayFixture(UUID student, UUID attemptId, AttemptItem essay1, AttemptItem essay2) {}

    private PendingTwoEssayFixture createTwoEssayAttempt(
            String label,
            List<QuestionBody.EssayCriterion> rubric1,
            List<QuestionBody.EssayCriterion> rubric2) throws Exception {
        UUID student = createStudent(label);
        UUID adminId = UUID.randomUUID();
        UUID mcqQ = createReadySingleChoiceQuestion(adminId);
        UUID essayQ1 = createReadyEssayQuestion(adminId, rubric1, "Hướng dẫn câu 1", "Bài mẫu câu 1");
        UUID essayQ2 = createReadyEssayQuestion(adminId, rubric2, "Hướng dẫn câu 2", "Bài mẫu câu 2");

        Attempt attempt = startMiniMathAttempt(student);
        List<AttemptItem> allItems = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId());
        List<AttemptItem> leafItems = allItems.stream()
                .filter(i -> i.getQuestionType() != QuestionType.QUESTION_SET)
                .toList();
        assertThat(leafItems).hasSizeGreaterThanOrEqualTo(5);

        for (AttemptItem item : allItems) {
            if (item.getQuestionType() == QuestionType.QUESTION_SET) {
                jdbc.update("UPDATE attempt.attempt_item SET in_scope = false WHERE id = ?", item.getId());
            } else {
                jdbc.update("UPDATE attempt.attempt_item SET parent_item_id = NULL WHERE id = ?", item.getId());
            }
        }
        for (int i = 5; i < leafItems.size(); i++) {
            jdbc.update("UPDATE attempt.attempt_item SET in_scope = false WHERE id = ?", leafItems.get(i).getId());
        }

        List<FinalAnswerChange> answers = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            AttemptItem mcq = leafItems.get(i);
            jdbc.update(
                    "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'SINGLE_CHOICE', points_max = 10.0000, scoring_rule = NULL, option_order = '[\"o1\",\"o2\"]'::jsonb WHERE id = ?",
                    mcqQ,
                    mcq.getId());
            answers.add(new FinalAnswerChange(mcq.getId(), 1L, new AnswerValue.SingleChoice("o1")));
        }

        AttemptItem essay1 = leafItems.get(3);
        AttemptItem essay2 = leafItems.get(4);
        jdbc.update(
                "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'ESSAY', points_max = 10.0000, scoring_rule = NULL WHERE id = ?",
                essayQ1,
                essay1.getId());
        jdbc.update(
                "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = 1, question_type = 'ESSAY', points_max = 10.0000, scoring_rule = NULL WHERE id = ?",
                essayQ2,
                essay2.getId());
        jdbc.update("UPDATE attempt.attempt_part SET max_points = 50.0000 WHERE attempt_id = ?", attempt.getId());

        answers.add(new FinalAnswerChange(essay1.getId(), 1L, new AnswerValue.Essay("<p>Bài viết tự luận số một</p>", 5)));
        answers.add(new FinalAnswerChange(essay2.getId(), 1L, new AnswerValue.Essay("<p>Bài viết tự luận số hai</p>", 5)));

        UUID sessionId = claimSession(student, attempt.getId());
        submitAttempt(student, attempt.getId(), sessionId, answers);
        drainOutbox();

        Attempt refreshed = attemptRepository.findById(attempt.getId()).orElseThrow();
        assertThat(refreshed.getState()).isEqualTo(AttemptState.PENDING_REVIEW);
        return new PendingTwoEssayFixture(student, attempt.getId(), essay1, essay2);
    }

    private List<QuestionBody.EssayCriterion> defaultTwoCriteria() {
        return List.of(
                new QuestionBody.EssayCriterion("c1", "Bố cục", new BigDecimal("5")),
                new QuestionBody.EssayCriterion("c2", "Nội dung", new BigDecimal("5")));
    }

    private void insertReadyDraft(UUID itemId, String confidence, String points, String summary, String criteriaJson) {
        String draftJson = """
                {
                  "criteria": %s,
                  "points": %s,
                  "summary": "%s",
                  "confidence": "%s"
                }
                """.formatted(criteriaJson, points, summary, confidence);
        jdbc.update(
                """
                INSERT INTO attempt.essay_ai_draft
                    (item_id, auto_decision, auto_decided_at, state, failure, result_key, draft, output_id, published_at, version, updated_at)
                VALUES (?, 'REQUESTED', now(), 'READY', NULL, ?, ?::jsonb, gen_random_uuid(), now(), 0, now())
                ON CONFLICT (item_id) DO UPDATE SET
                    auto_decision = EXCLUDED.auto_decision,
                    auto_decided_at = EXCLUDED.auto_decided_at,
                    state = EXCLUDED.state,
                    failure = EXCLUDED.failure,
                    result_key = EXCLUDED.result_key,
                    draft = EXCLUDED.draft,
                    output_id = EXCLUDED.output_id,
                    published_at = EXCLUDED.published_at,
                    updated_at = EXCLUDED.updated_at
                """,
                itemId,
                "rk-" + itemId,
                draftJson);
    }

    private void insertStateDraft(UUID itemId, String state) {
        jdbc.update(
                """
                INSERT INTO attempt.essay_ai_draft
                    (item_id, auto_decision, auto_decided_at, state, failure, result_key, draft, output_id, published_at, version, updated_at)
                VALUES (?, 'REQUESTED', now(), ?, NULL, ?, NULL, NULL, NULL, 0, now())
                ON CONFLICT (item_id) DO UPDATE SET
                    auto_decision = EXCLUDED.auto_decision,
                    auto_decided_at = EXCLUDED.auto_decided_at,
                    state = EXCLUDED.state,
                    failure = EXCLUDED.failure,
                    result_key = EXCLUDED.result_key,
                    draft = EXCLUDED.draft,
                    output_id = EXCLUDED.output_id,
                    published_at = EXCLUDED.published_at,
                    updated_at = EXCLUDED.updated_at
                """,
                itemId,
                state,
                "rk-" + itemId);
    }

    private Attempt startMiniMathAttempt(UUID student) throws Exception {
        UUID examId = AttemptTestFixtures.dsExamId(jdbc, "DS-HSA-PART-MATH-MINI");
        var serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line line = AttemptTestFixtures.grantExam(
                grantService, student, examId, 2, List.of(), serving.version().versionNo());
        MvcResult startRes = mockMvc.perform(
                        post("/api/v1/me/attempts")
                                .with(AttemptTestFixtures.asExamUser(student, "learner"))
                                .header("Idempotency-Key", "start-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new StartAttemptRequest(line.entitlementId(), null))))
                .andReturn();
        assertThat(startRes.getResponse().getStatus()).isIn(200, 201, 202);
        UUID attemptId = UUID.fromString(objectMapper.readTree(startRes.getResponse().getContentAsString())
                .path("attemptId").asText());
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            Attempt a = attemptRepository.findById(attemptId).orElseThrow();
            if (a.getState() == AttemptState.IN_PROGRESS) {
                return a;
            }
            Thread.sleep(50L);
        }
        throw new AssertionError("Attempt did not reach IN_PROGRESS: " + attemptId);
    }

    private UUID claimSession(UUID student, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(
                        post("/api/v1/me/attempts/{attemptId}/session", attemptId)
                                .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString())
                .path("sessionId").asText());
    }

    private void submitAttempt(UUID student, UUID attemptId, UUID sessionId, List<FinalAnswerChange> changes)
            throws Exception {
        MvcResult res = mockMvc.perform(
                        post("/api/v1/me/attempts/{attemptId}/submit", attemptId)
                                .with(AttemptTestFixtures.asExamUser(student, "learner"))
                                .header("Idempotency-Key", "sub-" + UUID.randomUUID())
                                .header("X-Attempt-Session", sessionId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new SubmitAttemptRequest(changes))))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
    }

    private void claimAndFinalize(
            UUID graderId,
            UUID itemId,
            BigDecimal points,
            List<EssayCriterionInput> criteria,
            String comment) throws Exception {
        MvcResult claimRes = mockMvc.perform(
                        post("/api/v1/admin/grading/items/{itemId}/claim", itemId)
                                .with(asUser(graderId, "grader", Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY)))
                .andReturn();
        assertThat(claimRes.getResponse().getStatus()).isEqualTo(200);

        FinalizeEssayRequest body = new FinalizeEssayRequest(
                null,
                criteria.isEmpty() ? null : criteria,
                points,
                comment);
        MvcResult finRes = mockMvc.perform(
                        post("/api/v1/admin/grading/items/{itemId}/finalize", itemId)
                                .with(asUser(graderId, "grader", Permissions.GRADING_VIEW, Permissions.GRADING_MODIFY))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(body)))
                .andReturn();
        assertThat(finRes.getResponse().getStatus()).isEqualTo(200);
    }

    private String getResultRaw(UUID student, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(
                        get("/api/v1/me/attempts/{id}/result", attemptId)
                                .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        return res.getResponse().getContentAsString();
    }

    private JsonNode getResultJson(UUID student, UUID attemptId) throws Exception {
        return objectMapper.readTree(getResultRaw(student, attemptId));
    }

    private String getReviewRaw(UUID student, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(
                        get("/api/v1/me/attempts/{id}/review", attemptId)
                                .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        return res.getResponse().getContentAsString();
    }

    private JsonNode getReviewJson(UUID student, UUID attemptId) throws Exception {
        return objectMapper.readTree(getReviewRaw(student, attemptId));
    }

    private static JsonNode findItem(JsonNode review, UUID itemId) {
        String target = itemId.toString();
        for (JsonNode item : review.path("items")) {
            if (target.equals(item.path("itemId").asText())) {
                return item;
            }
        }
        return null;
    }

    private UUID createReadySingleChoiceQuestion(UUID adminId) throws Exception {
        SaveQuestionRequest req = new SaveQuestionRequest(
                QuestionType.SINGLE_CHOICE,
                "TOAN",
                "G12",
                "NB",
                null,
                null,
                List.of(),
                List.of(),
                "<p>Câu hỏi trắc nghiệm T17</p>",
                "<p>Lời giải trắc nghiệm</p>",
                List.of(),
                List.of(),
                new QuestionBody.SingleChoiceBody(
                        QuestionType.SINGLE_CHOICE,
                        List.of(
                                new QuestionBody.ChoiceOption("o1", "<p>Đúng</p>", true),
                                new QuestionBody.ChoiceOption("o2", "<p>Sai</p>", false)),
                        true),
                "T17-SC-" + UUID.randomUUID().toString().substring(0, 8));
        return createAndReady(adminId, req);
    }

    private UUID createReadyEssayQuestion(
            UUID adminId,
            List<QuestionBody.EssayCriterion> rubric,
            String gradingGuide,
            String sampleAnswer) throws Exception {
        SaveQuestionRequest req = new SaveQuestionRequest(
                QuestionType.ESSAY,
                "TOAN",
                "G12",
                "TH",
                null,
                null,
                List.of(),
                List.of(),
                "<p>Đề bài tự luận</p>",
                "<p>Lời giải chi tiết tự luận</p>",
                List.of(),
                List.of(),
                new QuestionBody.EssayBody(
                        QuestionType.ESSAY,
                        "<p>" + gradingGuide + "</p>",
                        rubric,
                        "<p>" + sampleAnswer + "</p>",
                        500),
                "T17-ESSAY-" + UUID.randomUUID().toString().substring(0, 8));
        return createAndReady(adminId, req);
    }

    private UUID createReadyQuestionSetWithTwoMcqChildren(UUID adminId) throws Exception {
        String passage = "<p>Ngữ liệu chung câu chùm T17</p>";
        SaveQuestionRequest req = new SaveQuestionRequest(
                QuestionType.QUESTION_SET,
                "TOAN",
                "G12",
                "TH",
                null,
                null,
                List.of(),
                List.of(),
                passage,
                "<p>Lời giải chung câu chùm</p>",
                List.of(),
                List.of(),
                new QuestionBody.QuestionSetBody(
                        QuestionType.QUESTION_SET,
                        passage,
                        List.of(
                                new QuestionBody.ChildQuestion(
                                        QuestionType.SINGLE_CHOICE,
                                        "<p>Câu con trắc nghiệm 1</p>",
                                        new QuestionBody.SingleChoiceBody(
                                                QuestionType.SINGLE_CHOICE,
                                                List.of(
                                                        new QuestionBody.ChoiceOption("c1", "<p>Đúng</p>", true),
                                                        new QuestionBody.ChoiceOption("c2", "<p>Sai</p>", false)),
                                                true),
                                        "<p>Lời giải con 1</p>",
                                        null, null, null, null, null),
                                new QuestionBody.ChildQuestion(
                                        QuestionType.SINGLE_CHOICE,
                                        "<p>Câu con trắc nghiệm 2</p>",
                                        new QuestionBody.SingleChoiceBody(
                                                QuestionType.SINGLE_CHOICE,
                                                List.of(
                                                        new QuestionBody.ChoiceOption("c3", "<p>Đúng</p>", true),
                                                        new QuestionBody.ChoiceOption("c4", "<p>Sai</p>", false)),
                                                true),
                                        "<p>Lời giải con 2</p>",
                                        null, null, null, null, null))),
                "T17-SET-" + UUID.randomUUID().toString().substring(0, 8));
        return createAndReady(adminId, req);
    }

    private UUID createAndReady(UUID adminId, SaveQuestionRequest req) throws Exception {
        MvcResult created = mockMvc.perform(
                        post("/api/v1/admin/questions")
                                .with(asUser(adminId, "q-admin-t17", Permissions.QUESTION_MODIFY))
                                .header("Idempotency-Key", "t17-cr-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req)))
                .andReturn();
        assertThat(created.getResponse().getStatus()).isBetween(200, 201);
        UUID qId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsString())
                .path("summary").path("id").asText());
        createdQuestionIds.add(qId);

        MvcResult readyRes = mockMvc.perform(
                        post("/api/v1/admin/questions/bulk/ready")
                                .with(asUser(adminId, "q-admin-t17", Permissions.QUESTION_MODIFY))
                                .header("Idempotency-Key", "t17-rd-" + UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new BulkQuestionStatusRequest(List.of(qId)))))
                .andReturn();
        assertThat(readyRes.getResponse().getStatus()).isEqualTo(200);
        return qId;
    }

    private UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    private UUID createManager(String label) {
        UUID id = AttemptTestFixtures.createManageAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    private void drainOutbox() {
        while (outboxRelay.relayBatch(500) > 0) {
            // drain
        }
    }
}
