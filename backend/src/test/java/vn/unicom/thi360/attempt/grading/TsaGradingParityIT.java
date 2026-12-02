package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import vn.unicom.thi360.attempt.api.AnswerChange;
import vn.unicom.thi360.attempt.api.ClaimSessionRequest;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.FinishPartRequest;
import vn.unicom.thi360.attempt.api.SaveAnswersRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptEvent;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.ExamListingFixture;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.ForbiddenKeysAssert;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Import(AttemptTestFixtures.MutableClockConfig.class)
class TsaGradingParityIT extends AbstractIntegrationTest {

    private static final String TSA_KIND = "TSA";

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
    @Autowired private AttemptGradingService attemptGradingService;
    @Autowired private OutboxRelay outboxRelay;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdExamIds = new ArrayList<>();
    private final List<UUID> createdQuestionIds = new ArrayList<>();
    private final List<UUID> createdSubjectIds = new ArrayList<>();
    private final List<UUID> createdTagIds = new ArrayList<>();
    private UUID createdTsaKindId;

    @BeforeEach
    void initDsAndClock() {
        AttemptTestFixtures.ensureDsBuilt(context);
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        drainAllOutbox();
    }

    @AfterEach
    void cleanup() {
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        for (UUID userId : createdUserIds) {
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUserIds.clear();
        for (UUID examId : createdExamIds) {
            cleanupSyntheticExam(examId);
        }
        createdExamIds.clear();
        AttemptTestFixtures.cleanupSyntheticQuestions(jdbc, createdQuestionIds);
        createdQuestionIds.clear();
        for (UUID tagId : createdTagIds) {
            jdbc.update("DELETE FROM questionbank.question_tag WHERE tag_item_id = ?", tagId);
            jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", tagId);
        }
        createdTagIds.clear();
        for (UUID subjectId : createdSubjectIds) {
            jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", subjectId);
        }
        createdSubjectIds.clear();
        if (createdTsaKindId != null) {
            jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", createdTsaKindId);
            createdTsaKindId = null;
        }
    }

    @Test
    void previewAndRealAttemptMatchAcrossAllAc87Cases() throws Exception {
        JsonNode dataset;
        try (InputStream in = getClass().getResourceAsStream("/attempt/tsa-grading/grading-parity-cases.json")) {
            assertThat(in).as("/attempt/tsa-grading/grading-parity-cases.json must exist").isNotNull();
            dataset = objectMapper.readTree(in);
        }

        UUID subjectId = createSubject();
        String subjCode = subjectCode(subjectId);
        Map<String, UUID> childIdByKey = insertQuestionSetFromDataset(subjectId, dataset.path("questionSet"));

        String partsJson = """
                [{"id":"p1","order":1,"name":"Phần 1","questionCount":3,"questionCountOnPaper":3,"questionCountRequired":3,"maxPoints":3.00,
                  "participation":{"mode":"ALL","choose":null},
                  "sections":[{"id":"sec1","subjectCode":"%s","questionCount":3,
                    "blocks":[{"id":"b1","name":"Set","questionType":"QUESTION_SET","questionCount":3,"setCount":1,"setSize":3,"requiredPointsPerQuestion":1}]}],
                  "options":[]}]
                """.formatted(subjCode);

        UUID examId = insertAndPublishCustomExam(
                TSA_KIND, "SHARED", 60, partsJson, 3, new BigDecimal("3.00"),
                List.of(new BlockRef("b1", "p1", "sec1", subjectId)));
        UUID previewId = generatePreview(examId);

        UUID student = createStudent("tsa-parity");
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line grant = AttemptTestFixtures.grantExam(
                grantService, student, examId, 4, List.of(), "SCORE_AND_ANSWERS", serving.version().versionNo());

        for (JsonNode caseNode : dataset.path("cases")) {
            String caseName = caseNode.path("name").asText();
            BigDecimal expectedTotal = caseNode.path("expectedTotal").decimalValue();

            Map<String, Object> previewAnswers = new LinkedHashMap<>();
            caseNode.path("answers").fields().forEachRemaining(entry -> {
                UUID childId = childIdByKey.get(entry.getKey());
                assertThat(childId).as("case %s unknown child key %s", caseName, entry.getKey()).isNotNull();
                previewAnswers.put(childId.toString(), objectMapper.convertValue(entry.getValue(), Object.class));
            });

            JsonNode previewGraded = gradePreviewOk(examId, previewId, previewAnswers);
            ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(previewGraded);
            assertThat(previewGraded.path("kindCode").asText()).isEqualTo(TSA_KIND);
            assertThat(previewGraded.path("rawScore").decimalValue()).as(caseName).isEqualByComparingTo(expectedTotal);
            assertThat(previewGraded.path("maxScore").decimalValue()).as(caseName).isEqualByComparingTo("3.00");

            Attempt attempt = startAndAwaitOpen(student, grant.entitlementId());
            UUID sessionId = claimSession(student, attempt.getId());
            List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
            List<AttemptItem> realItems = loadOrderedItems(attempt.getId(), parts);

            Map<UUID, AttemptItem> realByQuestionId = new HashMap<>();
            for (AttemptItem item : realItems) {
                realByQuestionId.put(item.getQuestionId(), item);
            }

            Map<UUID, AnswerValue> realAnswers = new LinkedHashMap<>();
            for (var it = caseNode.path("answers").fields(); it.hasNext(); ) {
                var entry = it.next();
                UUID childId = childIdByKey.get(entry.getKey());
                AttemptItem item = realByQuestionId.get(childId);
                assertThat(item).isNotNull();
                realAnswers.put(item.getId(), objectMapper.treeToValue(entry.getValue(), AnswerValue.class));
            }
            completeSequentialAttempt(student, attempt.getId(), sessionId, parts, realAnswers);

            Attempt scored = attemptRepository.findById(attempt.getId()).orElseThrow();
            assertThat(scored.getState()).isEqualTo(AttemptState.SCORED);
            assertThat(scored.getRawScore()).as(caseName).isEqualByComparingTo(expectedTotal);
            assertThat(scored.getMaxScore()).as(caseName).isEqualByComparingTo("3.00");

            Map<UUID, AttemptItem> reloadedByQ = new HashMap<>();
            for (AttemptItem item : attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId())) {
                reloadedByQ.put(item.getQuestionId(), item);
            }

            for (var it = caseNode.path("expected").fields(); it.hasNext(); ) {
                var expEntry = it.next();
                String key = expEntry.getKey();
                UUID childId = childIdByKey.get(key);
                BigDecimal expPts = expEntry.getValue().path("points").decimalValue();
                String expOutcome = expEntry.getValue().path("outcome").asText();

                JsonNode previewItem = findGradedItem(previewGraded.path("items"), childId);
                AttemptItem realItem = reloadedByQ.get(childId);
                assertThat(realItem).isNotNull();

                assertThat(previewItem.path("earnedPoints").decimalValue())
                        .as("%s:%s preview points", caseName, key)
                        .isEqualByComparingTo(expPts);
                assertThat(previewItem.path("outcome").asText())
                        .as("%s:%s preview outcome", caseName, key)
                        .isEqualTo(expOutcome);

                assertThat(realItem.getEarnedPoints())
                        .as("%s:%s real points", caseName, key)
                        .isEqualByComparingTo(expPts);
                assertThat(realItem.getOutcome().name())
                        .as("%s:%s real outcome", caseName, key)
                        .isEqualTo(expOutcome);

                assertThat(previewItem.path("gradingDetail").has("scoringMethod")).isFalse();
                for (JsonNode pair : previewItem.path("gradingDetail").path("pairResults")) {
                    assertThat(pair.has("pointsEarned")).isFalse();
                }
            }
        }
    }

    @Test
    void shortAnswerNewVersionDoesNotChangeOldAttempt() throws Exception {
        UUID subjectId = createSubject();
        UUID qShort = insertShortAnswer(subjectId, BigDecimal.ONE, List.of("0,25"), null);

        String partsJson = """
                [{"id":"p1","order":1,"name":"Phần 1","questionCount":1,"questionCountOnPaper":1,"questionCountRequired":1,"maxPoints":1.00,
                  "participation":{"mode":"ALL","choose":null},
                  "sections":[{"id":"sec1","subjectCode":"%s","questionCount":1,
                    "blocks":[{"id":"b1","name":"SA","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1}]}],
                  "options":[]}]
                """.formatted(subjectCode(subjectId));
        UUID examId = insertAndPublishCustomExam(
                TSA_KIND, "SHARED", 60, partsJson, 1, BigDecimal.ONE,
                List.of(new BlockRef("b1", "p1", "sec1", subjectId)));

        UUID student = createStudent("tsa-sa-ver");
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line grant = AttemptTestFixtures.grantExam(
                grantService, student, examId, 2, List.of(), "SCORE_AND_ANSWERS", serving.version().versionNo());

        Attempt oldAttempt = startAndAwaitOpen(student, grant.entitlementId());
        UUID oldSession = claimSession(student, oldAttempt.getId());
        List<AttemptPart> oldParts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(oldAttempt.getId());
        AttemptItem oldItem = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(oldAttempt.getId()).getFirst();
        completeSequentialAttempt(
                student, oldAttempt.getId(), oldSession, oldParts,
                Map.of(oldItem.getId(), new AnswerValue.ShortAnswer("0.25")));

        Attempt scoredOld = attemptRepository.findById(oldAttempt.getId()).orElseThrow();
        assertThat(scoredOld.getRawScore()).isEqualByComparingTo("0.00");
        assertThat(attemptItemRepository.findById(oldItem.getId()).orElseThrow().getOutcome())
                .isEqualTo(ItemOutcome.WRONG);

        // Publish v2 accepting both "0,25" and "0.25"
        String v2Snapshot = objectMapper.writeValueAsString(Map.of(
                "content", "<p>Short answer v2</p>",
                "points", 1,
                "body", Map.of(
                        "type", "SHORT_ANSWER",
                        "inputHint", "Decimal",
                        "answers", List.of("0,25", "0.25"))));
        jdbc.update(
                "INSERT INTO questionbank.question_version(question_id, version_no, snapshot) VALUES (?, 2, cast(? as jsonb))",
                qShort, v2Snapshot);
        jdbc.update("UPDATE questionbank.question SET current_version_no = 2 WHERE id = ?", qShort);

        Attempt newAttempt = startAndAwaitOpen(student, grant.entitlementId());
        UUID newSession = claimSession(student, newAttempt.getId());
        List<AttemptPart> newParts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(newAttempt.getId());
        AttemptItem newItem = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(newAttempt.getId()).getFirst();
        assertThat(newItem.getQuestionVersionNo()).isEqualTo(2);
        completeSequentialAttempt(
                student, newAttempt.getId(), newSession, newParts,
                Map.of(newItem.getId(), new AnswerValue.ShortAnswer("0.25")));

        Attempt scoredNew = attemptRepository.findById(newAttempt.getId()).orElseThrow();
        assertThat(scoredNew.getRawScore()).isEqualByComparingTo("1.00");
        assertThat(attemptItemRepository.findById(newItem.getId()).orElseThrow().getOutcome())
                .isEqualTo(ItemOutcome.CORRECT);

        // Regrading or reading old attempt keeps v1 score and acceptedTexts
        attemptGradingService.regradeAttempt(oldAttempt.getId());
        JsonNode oldResult = getResultOk(student, oldAttempt.getId());
        assertThat(oldResult.path("rawScore").decimalValue()).isEqualByComparingTo("0.00");
        JsonNode oldReview = getReviewOk(student, oldAttempt.getId());
        JsonNode oldReviewItem = oldReview.path("items").get(0);
        assertThat(oldReviewItem.path("outcome").asText()).isEqualTo("WRONG");
        assertThat(oldReviewItem.path("expectedAnswer").path("acceptedTexts"))
                .hasSize(1)
                .first()
                .extracting(JsonNode::asText)
                .isEqualTo("0,25");
    }

    @Test
    void fullThreePartAttemptScores67Of100AndScienceSubjectsSumToPart() throws Exception {
        String tagCode = createQuestionTag();
        UUID toanId = catalogSubjectId("TOAN");
        UUID vanId = catalogSubjectId("VAN");
        UUID lyId = catalogSubjectId("LY");
        UUID hoaId = catalogSubjectId("HOA");
        UUID sinhId = catalogSubjectId("SINH");

        // Part 1 TOAN (40): 28 SC + 4 TF(PER_STATEMENT) + 4 MATCHING + 4 SA
        Map<UUID, AnswerValue> expectedAnswersByQ = new LinkedHashMap<>();
        insertQuestionBatch(toanId, tagCode, QuestionType.SINGLE_CHOICE, 28, 24, null, expectedAnswersByQ);
        insertQuestionBatch(toanId, tagCode, QuestionType.TRUE_FALSE, 4, 2, "PER_STATEMENT", expectedAnswersByQ);
        insertQuestionBatch(toanId, tagCode, QuestionType.MATCHING, 4, 2, null, expectedAnswersByQ);
        insertQuestionBatch(toanId, tagCode, QuestionType.SHORT_ANSWER, 4, 2, null, expectedAnswersByQ);

        // Part 2 DOC_HIEU / VAN (20): 14 SC + 3 TF(COUNT_TABLE) + 3 MATCHING
        insertQuestionBatch(vanId, tagCode, QuestionType.SINGLE_CHOICE, 14, 10, null, expectedAnswersByQ);
        insertQuestionBatch(vanId, tagCode, QuestionType.TRUE_FALSE, 3, 1, "COUNT_TABLE", expectedAnswersByQ);
        insertQuestionBatch(vanId, tagCode, QuestionType.MATCHING, 3, 1, null, expectedAnswersByQ);

        // Part 3 KHOA_HOC (40): LY(14 -> 9 right), HOA(13 -> 8 right), SINH(13 -> 8 right).
        // The TSA kind profile asks each science subject for 2-3 sets of 3-5 children and at least one
        // numeric short answer (spec R-5), so each holds 2 sets x 3 SC children (3 + 1 right) and 1 DECIMAL SA.
        insertSingleChoiceSet(lyId, tagCode, 3, 3, expectedAnswersByQ);
        insertSingleChoiceSet(lyId, tagCode, 3, 1, expectedAnswersByQ);
        insertQuestionBatch(lyId, tagCode, QuestionType.SHORT_ANSWER, 1, 1, "DECIMAL", expectedAnswersByQ);
        insertQuestionBatch(lyId, tagCode, QuestionType.SINGLE_CHOICE, 3, 2, null, expectedAnswersByQ);
        insertQuestionBatch(lyId, tagCode, QuestionType.TRUE_FALSE, 2, 1, "PER_STATEMENT", expectedAnswersByQ);
        insertQuestionBatch(lyId, tagCode, QuestionType.MATCHING, 2, 1, null, expectedAnswersByQ);

        insertSingleChoiceSet(hoaId, tagCode, 3, 3, expectedAnswersByQ);
        insertSingleChoiceSet(hoaId, tagCode, 3, 1, expectedAnswersByQ);
        insertQuestionBatch(hoaId, tagCode, QuestionType.SHORT_ANSWER, 1, 1, "DECIMAL", expectedAnswersByQ);
        insertQuestionBatch(hoaId, tagCode, QuestionType.SINGLE_CHOICE, 2, 1, null, expectedAnswersByQ);
        insertQuestionBatch(hoaId, tagCode, QuestionType.TRUE_FALSE, 2, 1, "COUNT_TABLE", expectedAnswersByQ);
        insertQuestionBatch(hoaId, tagCode, QuestionType.MATCHING, 2, 1, null, expectedAnswersByQ);

        insertSingleChoiceSet(sinhId, tagCode, 3, 3, expectedAnswersByQ);
        insertSingleChoiceSet(sinhId, tagCode, 3, 1, expectedAnswersByQ);
        insertQuestionBatch(sinhId, tagCode, QuestionType.SHORT_ANSWER, 1, 1, "DECIMAL", expectedAnswersByQ);
        insertQuestionBatch(sinhId, tagCode, QuestionType.SINGLE_CHOICE, 2, 1, null, expectedAnswersByQ);
        insertQuestionBatch(sinhId, tagCode, QuestionType.TRUE_FALSE, 2, 1, "PER_STATEMENT", expectedAnswersByQ);
        insertQuestionBatch(sinhId, tagCode, QuestionType.MATCHING, 2, 1, null, expectedAnswersByQ);

        String partsJson = """
                [
                  {"id":"TOAN","order":1,"name":"Tư duy Toán học","durationMinutes":60,"questionCount":40,"questionCountOnPaper":40,"questionCountRequired":40,"maxPoints":40.00,
                   "participation":{"mode":"ALL","choose":null},
                   "sections":[{"id":"sec-toan","subjectCode":"TOAN","questionCount":40,"blocks":[
                     {"id":"b-t-sc","name":"SC","questionType":"SINGLE_CHOICE","questionCount":28,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                     {"id":"b-t-tf","name":"TF","questionType":"TRUE_FALSE","questionCount":4,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                     {"id":"b-t-ma","name":"MA","questionType":"MATCHING","questionCount":4,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                     {"id":"b-t-sa","name":"SA","questionType":"SHORT_ANSWER","questionCount":4,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]}
                   ]}],"options":[]},
                  {"id":"DOC_HIEU","order":2,"name":"Tư duy Đọc hiểu","durationMinutes":30,"questionCount":20,"questionCountOnPaper":20,"questionCountRequired":20,"maxPoints":20.00,
                   "participation":{"mode":"ALL","choose":null},
                   "sections":[{"id":"sec-van","subjectCode":"VAN","questionCount":20,"blocks":[
                     {"id":"b-v-sc","name":"SC","questionType":"SINGLE_CHOICE","questionCount":14,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                     {"id":"b-v-tf","name":"TF","questionType":"TRUE_FALSE","questionCount":3,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                     {"id":"b-v-ma","name":"MA","questionType":"MATCHING","questionCount":3,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]}
                   ]}],"options":[]},
                  {"id":"KHOA_HOC","order":3,"name":"Tư duy Khoa học","durationMinutes":60,"questionCount":40,"questionCountOnPaper":40,"questionCountRequired":40,"maxPoints":40.00,
                   "participation":{"mode":"ALL","choose":null},
                   "sections":[
                     {"id":"sec-ly","subjectCode":"LY","questionCount":14,"answerQuotas":%2$s,"blocks":[
                       {"id":"b-l-set","name":"SET","questionType":"QUESTION_SET","questionCount":6,"setCount":2,"setSize":3,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-l-sa","name":"SA","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-l-sc","name":"SC","questionType":"SINGLE_CHOICE","questionCount":3,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-l-tf","name":"TF","questionType":"TRUE_FALSE","questionCount":2,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-l-ma","name":"MA","questionType":"MATCHING","questionCount":2,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]}
                     ]},
                     {"id":"sec-hoa","subjectCode":"HOA","questionCount":13,"answerQuotas":%2$s,"blocks":[
                       {"id":"b-h-set","name":"SET","questionType":"QUESTION_SET","questionCount":6,"setCount":2,"setSize":3,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-h-sa","name":"SA","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-h-sc","name":"SC","questionType":"SINGLE_CHOICE","questionCount":2,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-h-tf","name":"TF","questionType":"TRUE_FALSE","questionCount":2,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-h-ma","name":"MA","questionType":"MATCHING","questionCount":2,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]}
                     ]},
                     {"id":"sec-sinh","subjectCode":"SINH","questionCount":13,"answerQuotas":%2$s,"blocks":[
                       {"id":"b-s-set","name":"SET","questionType":"QUESTION_SET","questionCount":6,"setCount":2,"setSize":3,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-s-sa","name":"SA","questionType":"SHORT_ANSWER","questionCount":1,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-s-sc","name":"SC","questionType":"SINGLE_CHOICE","questionCount":2,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-s-tf","name":"TF","questionType":"TRUE_FALSE","questionCount":2,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]},
                       {"id":"b-s-ma","name":"MA","questionType":"MATCHING","questionCount":2,"requiredPointsPerQuestion":1,"tagCodes":["%1$s"]}
                     ]}
                   ],"options":[]}
                ]
                """.formatted(tagCode, """
                {"unit":"COUNT","items":[{"answerType":"SHORT_ANSWER","value":1,"operator":"AT_LEAST","answerFormats":["INTEGER","DECIMAL","FRACTION"]}]}""");

        List<BlockRef> refs = List.of(
                new BlockRef("b-t-sc", "TOAN", "sec-toan", toanId),
                new BlockRef("b-t-tf", "TOAN", "sec-toan", toanId),
                new BlockRef("b-t-ma", "TOAN", "sec-toan", toanId),
                new BlockRef("b-t-sa", "TOAN", "sec-toan", toanId),
                new BlockRef("b-v-sc", "DOC_HIEU", "sec-van", vanId),
                new BlockRef("b-v-tf", "DOC_HIEU", "sec-van", vanId),
                new BlockRef("b-v-ma", "DOC_HIEU", "sec-van", vanId),
                new BlockRef("b-l-set", "KHOA_HOC", "sec-ly", lyId),
                new BlockRef("b-l-sa", "KHOA_HOC", "sec-ly", lyId),
                new BlockRef("b-l-sc", "KHOA_HOC", "sec-ly", lyId),
                new BlockRef("b-l-tf", "KHOA_HOC", "sec-ly", lyId),
                new BlockRef("b-l-ma", "KHOA_HOC", "sec-ly", lyId),
                new BlockRef("b-h-set", "KHOA_HOC", "sec-hoa", hoaId),
                new BlockRef("b-h-sa", "KHOA_HOC", "sec-hoa", hoaId),
                new BlockRef("b-h-sc", "KHOA_HOC", "sec-hoa", hoaId),
                new BlockRef("b-h-tf", "KHOA_HOC", "sec-hoa", hoaId),
                new BlockRef("b-h-ma", "KHOA_HOC", "sec-hoa", hoaId),
                new BlockRef("b-s-set", "KHOA_HOC", "sec-sinh", sinhId),
                new BlockRef("b-s-sa", "KHOA_HOC", "sec-sinh", sinhId),
                new BlockRef("b-s-sc", "KHOA_HOC", "sec-sinh", sinhId),
                new BlockRef("b-s-tf", "KHOA_HOC", "sec-sinh", sinhId),
                new BlockRef("b-s-ma", "KHOA_HOC", "sec-sinh", sinhId));

        UUID examId = insertAndPublishCustomExam(
                TSA_KIND, "PER_PART", null, partsJson, 100, new BigDecimal("100.00"), refs);

        UUID student = createStudent("tsa-full-67");
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line grant = AttemptTestFixtures.grantExam(
                grantService, student, examId, 1, List.of(), "SCORE_AND_ANSWERS", serving.version().versionNo());

        Attempt attempt = startAndAwaitOpen(student, grant.entitlementId());
        UUID sessionId = claimSession(student, attempt.getId());
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        assertThat(parts).hasSize(3);

        List<AttemptItem> allItems = loadOrderedItems(attempt.getId(), parts);
        // Each set also stores a container row (QUESTION_SET) that is never answered nor scored.
        assertThat(allItems).filteredOn(i -> i.getQuestionType() == QuestionType.QUESTION_SET).hasSize(6);
        assertThat(allItems).filteredOn(i -> i.getQuestionType() != QuestionType.QUESTION_SET).hasSize(100);

        Map<UUID, AnswerValue> answersByItemId = new LinkedHashMap<>();
        for (AttemptItem item : allItems) {
            AnswerValue ans = expectedAnswersByQ.get(item.getQuestionId());
            if (ans != null) {
                answersByItemId.put(item.getId(), ans);
            }
        }
        completeSequentialAttempt(student, attempt.getId(), sessionId, parts, answersByItemId);

        JsonNode result = getResultOk(student, attempt.getId());
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(result);
        assertThat(result.path("examKindCode").asText()).isEqualTo(TSA_KIND);
        assertThat(result.path("rawScore").decimalValue()).isEqualByComparingTo("67.00");
        assertThat(result.path("displayScore").decimalValue()).isEqualByComparingTo("67.00");
        assertThat(result.path("rawMaxScore").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(result.path("scaleMax").decimalValue()).isEqualByComparingTo("100.00");

        JsonNode stats = result.path("statistics");
        assertThat(stats.path("correctCount").asInt()).isEqualTo(67);
        assertThat(stats.path("partialCount").asInt()).isZero();
        assertThat(stats.path("wrongCount").asInt()).isEqualTo(33);
        assertThat(stats.path("blankCount").asInt()).isZero();
        assertThat(stats.path("totalCount").asInt()).isEqualTo(100);

        JsonNode partViews = result.path("parts");
        assertThat(partViews).hasSize(3);
        assertThat(partViews.get(0).path("partCode").asText()).isEqualTo("TOAN");
        assertThat(partViews.get(0).path("score").decimalValue()).isEqualByComparingTo("30.00");
        assertThat(partViews.get(0).path("maxScore").decimalValue()).isEqualByComparingTo("40.00");
        assertThat(partViews.get(1).path("partCode").asText()).isEqualTo("DOC_HIEU");
        assertThat(partViews.get(1).path("score").decimalValue()).isEqualByComparingTo("12.00");
        assertThat(partViews.get(1).path("maxScore").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(partViews.get(2).path("partCode").asText()).isEqualTo("KHOA_HOC");
        assertThat(partViews.get(2).path("score").decimalValue()).isEqualByComparingTo("25.00");
        assertThat(partViews.get(2).path("maxScore").decimalValue()).isEqualByComparingTo("40.00");

        Map<String, JsonNode> subjectsByCode = new HashMap<>();
        for (JsonNode subj : result.path("subjects")) {
            subjectsByCode.put(subj.path("code").asText(), subj);
        }
        assertThat(subjectsByCode).containsKeys("LY", "HOA", "SINH");
        JsonNode ly = subjectsByCode.get("LY");
        JsonNode hoa = subjectsByCode.get("HOA");
        JsonNode sinh = subjectsByCode.get("SINH");
        assertThat(ly.path("score").decimalValue()).isEqualByComparingTo("9.00");
        assertThat(ly.path("maxScore").decimalValue()).isEqualByComparingTo("14.00");
        assertThat(hoa.path("score").decimalValue()).isEqualByComparingTo("8.00");
        assertThat(hoa.path("maxScore").decimalValue()).isEqualByComparingTo("13.00");
        assertThat(sinh.path("score").decimalValue()).isEqualByComparingTo("8.00");
        assertThat(sinh.path("maxScore").decimalValue()).isEqualByComparingTo("13.00");

        BigDecimal scienceSum = ly.path("score").decimalValue()
                .add(hoa.path("score").decimalValue())
                .add(sinh.path("score").decimalValue());
        BigDecimal scienceMaxSum = ly.path("maxScore").decimalValue()
                .add(hoa.path("maxScore").decimalValue())
                .add(sinh.path("maxScore").decimalValue());
        assertThat(scienceSum).isEqualByComparingTo(partViews.get(2).path("score").decimalValue());
        assertThat(scienceMaxSum).isEqualByComparingTo(partViews.get(2).path("maxScore").decimalValue());
    }

    @Test
    void regradeTwiceAndTwoConcurrentSubmitsProduceOneResultAndOneGradedEvent() throws Exception {
        UUID subjectId = createSubject();
        UUID qTf = insertTrueFalse(subjectId, "PER_STATEMENT");
        UUID qMatch = insertMatchingFourPairs(subjectId);
        UUID qSc = insertSingleChoice(subjectId);

        String partsJson = """
                [{"id":"p1","order":1,"name":"Phần 1","questionCount":3,"questionCountOnPaper":3,"questionCountRequired":3,"maxPoints":3.00,
                  "participation":{"mode":"ALL","choose":null},
                  "sections":[{"id":"sec1","subjectCode":"%s","questionCount":3,
                    "blocks":[
                      {"id":"b1","name":"TF","questionType":"TRUE_FALSE","questionCount":1,"requiredPointsPerQuestion":1},
                      {"id":"b2","name":"MA","questionType":"MATCHING","questionCount":1,"requiredPointsPerQuestion":1},
                      {"id":"b3","name":"SC","questionType":"SINGLE_CHOICE","questionCount":1,"requiredPointsPerQuestion":1}
                    ]}],"options":[]}]
                """.formatted(subjectCode(subjectId));
        UUID examId = insertAndPublishCustomExam(
                TSA_KIND, "SHARED", 60, partsJson, 3, new BigDecimal("3.00"),
                List.of(
                        new BlockRef("b1", "p1", "sec1", subjectId),
                        new BlockRef("b2", "p1", "sec1", subjectId),
                        new BlockRef("b3", "p1", "sec1", subjectId)));

        UUID student = createStudent("tsa-ac7");
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line grant = AttemptTestFixtures.grantExam(
                grantService, student, examId, 1, List.of(), "SCORE_AND_ANSWERS", serving.version().versionNo());
        Attempt attempt = startAndAwaitOpen(student, grant.entitlementId());
        UUID sessionId = claimSession(student, attempt.getId());

        List<AttemptItem> items = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId());
        Map<UUID, AttemptItem> byQuestion = new HashMap<>();
        for (AttemptItem item : items) {
            byQuestion.put(item.getQuestionId(), item);
        }

        List<AnswerChange> changes = List.of(
                new AnswerChange(byQuestion.get(qTf).getId(), 1L,
                        new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true))),
                new AnswerChange(byQuestion.get(qMatch).getId(), 1L,
                        new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3", "l4", "r4"))),
                new AnswerChange(byQuestion.get(qSc).getId(), 1L,
                        new AnswerValue.SingleChoice("a")));
        MvcResult saveRes = mockMvc.perform(put("/api/v1/me/attempts/{attemptId}/answers", attempt.getId())
                        .with(AttemptTestFixtures.asExamUser(student, "learner"))
                        .header("X-Attempt-Session", sessionId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SaveAnswersRequest(changes, List.of(), null))))
                .andReturn();
        assertThat(saveRes.getResponse().getStatus()).isEqualTo(200);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        try {
            Callable<MvcResult> submit1 = () -> {
                barrier.await(10, TimeUnit.SECONDS);
                return performSubmit(student, attempt.getId(), "tsa-conc-1", sessionId, null);
            };
            Callable<MvcResult> submit2 = () -> {
                barrier.await(10, TimeUnit.SECONDS);
                return performSubmit(student, attempt.getId(), "tsa-conc-2", sessionId, null);
            };
            Future<MvcResult> f1 = pool.submit(submit1);
            Future<MvcResult> f2 = pool.submit(submit2);

            MvcResult r1 = f1.get(15, TimeUnit.SECONDS);
            MvcResult r2 = f2.get(15, TimeUnit.SECONDS);
            assertThat(r1.getResponse().getStatus()).isEqualTo(200);
            assertThat(r2.getResponse().getStatus()).isEqualTo(200);
            assertThat(json(r1).path("state").asText()).isEqualTo("GRADING");
            assertThat(json(r2).path("state").asText()).isEqualTo("GRADING");
        } finally {
            pool.shutdownNow();
        }

        Integer finishedOutboxCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = 'attempt.finished' AND payload->>'attemptId' = ?",
                Integer.class,
                attempt.getId().toString());
        assertThat(finishedOutboxCount).isEqualTo(1);

        drainAllOutbox();

        Attempt graded = attemptRepository.findById(attempt.getId()).orElseThrow();
        assertThat(graded.getState()).isEqualTo(AttemptState.SCORED);
        assertThat(graded.getRawScore()).isEqualByComparingTo("2.00");
        assertThat(graded.getDisplayScore()).isEqualByComparingTo("2.00");

        List<AttemptEvent> eventsAfterGrade = attemptEventRepository.findByAttemptIdOrderByAtAscIdAsc(attempt.getId());
        long gradedEvents = eventsAfterGrade.stream()
                .filter(e -> e.getType() == AttemptEventType.GRADED)
                .count();
        assertThat(gradedEvents).isEqualTo(1);

        attemptGradingService.regradeAttempt(attempt.getId());
        attemptGradingService.regradeAttempt(attempt.getId());

        Attempt afterRegrades = attemptRepository.findById(attempt.getId()).orElseThrow();
        assertThat(afterRegrades.getState()).isEqualTo(AttemptState.SCORED);
        assertThat(afterRegrades.getRawScore()).isEqualByComparingTo("2.00");
        assertThat(afterRegrades.getDisplayScore()).isEqualByComparingTo("2.00");

        List<AttemptEvent> eventsAfterRegrade = attemptEventRepository.findByAttemptIdOrderByAtAscIdAsc(attempt.getId());
        assertThat(eventsAfterRegrade.stream().filter(e -> e.getType() == AttemptEventType.GRADED).count())
                .isEqualTo(1);
        assertThat(eventsAfterRegrade.stream().filter(e -> e.getType() == AttemptEventType.REGRADED).count())
                .isEqualTo(2);

        JsonNode result = getResultOk(student, attempt.getId());
        assertThat(result.path("rawScore").decimalValue()).isEqualByComparingTo("2.00");
        assertThat(result.path("displayScore").decimalValue()).isEqualByComparingTo("2.00");

        Map<UUID, AttemptItem> reloadedByQuestion = new HashMap<>();
        for (AttemptItem item : attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId())) {
            reloadedByQuestion.put(item.getQuestionId(), item);
        }
        AttemptItem reloadedTf = reloadedByQuestion.get(qTf);
        AttemptItem reloadedMatch = reloadedByQuestion.get(qMatch);
        AttemptItem reloadedSc = reloadedByQuestion.get(qSc);
        assertThat(reloadedTf.getOutcome()).isEqualTo(ItemOutcome.WRONG);
        assertThat(reloadedTf.getEarnedPoints()).isEqualByComparingTo("0");
        assertThat(reloadedMatch.getOutcome()).isEqualTo(ItemOutcome.CORRECT);
        assertThat(reloadedMatch.getEarnedPoints()).isEqualByComparingTo("1");
        assertThat(reloadedSc.getOutcome()).isEqualTo(ItemOutcome.CORRECT);
        assertThat(reloadedSc.getEarnedPoints()).isEqualByComparingTo("1");
    }

    @Test
    void scoringPresentationPresentInAllFiveTsaResponsesAndAbsentForOtherKind() throws Exception {
        JsonNode expectedPresentation = objectMapper.readTree(
                "{\"wholeItem\":[\"TRUE_FALSE\",\"MATCHING\"],\"matchingLabel\":\"DRAG_DROP\"}");

        UUID tsaSubj = createSubject();
        insertSingleChoice(tsaSubj);
        String tsaParts = singleChoicePartsJson(subjectCode(tsaSubj));
        UUID tsaExam = insertAndPublishCustomExam(
                TSA_KIND, "SHARED", 60, tsaParts, 1, BigDecimal.ONE,
                List.of(new BlockRef("b1", "p1", "sec1", tsaSubj)));
        UUID tsaPreview = generatePreview(tsaExam);

        JsonNode tsaPaper = getPaperOk(tsaExam, tsaPreview);
        assertThat(tsaPaper.has("scoringPresentation")).isTrue();
        assertThat(tsaPaper.get("scoringPresentation")).isEqualTo(expectedPresentation);

        UUID tsaStudent = createStudent("tsa-pres");
        ServingExam tsaServing = publishedExamPort.findServing(tsaExam).orElseThrow();
        GrantOrderResult.Line tsaGrant = AttemptTestFixtures.grantExam(
                grantService, tsaStudent, tsaExam, 1, List.of(), "SCORE_AND_ANSWERS", tsaServing.version().versionNo());

        JsonNode tsaPrepare = getPrepareOk(tsaStudent, tsaGrant.entitlementId());
        assertThat(tsaPrepare.has("scoringPresentation")).isTrue();
        assertThat(tsaPrepare.get("scoringPresentation")).isEqualTo(expectedPresentation);

        Attempt tsaAttempt = startAndAwaitOpen(tsaStudent, tsaGrant.entitlementId());
        JsonNode tsaState = getStateOk(tsaStudent, tsaAttempt.getId());
        assertThat(tsaState.has("scoringPresentation")).isTrue();
        assertThat(tsaState.get("scoringPresentation")).isEqualTo(expectedPresentation);

        UUID tsaSession = claimSession(tsaStudent, tsaAttempt.getId());
        List<AttemptPart> tsaPartRows = attemptPartRepository.findByAttemptIdOrderByOrdAsc(tsaAttempt.getId());
        completeSequentialAttempt(tsaStudent, tsaAttempt.getId(), tsaSession, tsaPartRows, Map.of());

        JsonNode tsaResult = getResultOk(tsaStudent, tsaAttempt.getId());
        assertThat(tsaResult.has("scoringPresentation")).isTrue();
        assertThat(tsaResult.get("scoringPresentation")).isEqualTo(expectedPresentation);

        JsonNode tsaReview = getReviewOk(tsaStudent, tsaAttempt.getId());
        assertThat(tsaReview.has("scoringPresentation")).isTrue();
        assertThat(tsaReview.get("scoringPresentation")).isEqualTo(expectedPresentation);

        UUID thptSubj = createSubject();
        insertSingleChoice(thptSubj);
        String thptParts = singleChoicePartsJson(subjectCode(thptSubj));
        UUID thptExam = insertAndPublishCustomExam(
                "THPTQG", "SHARED", 60, thptParts, 1, BigDecimal.ONE,
                List.of(new BlockRef("b1", "p1", "sec1", thptSubj)));
        UUID thptPreview = generatePreview(thptExam);

        JsonNode thptPaper = getPaperOk(thptExam, thptPreview);
        assertThat(thptPaper.has("scoringPresentation")).isFalse();

        UUID thptStudent = createStudent("thpt-pres");
        ServingExam thptServing = publishedExamPort.findServing(thptExam).orElseThrow();
        GrantOrderResult.Line thptGrant = AttemptTestFixtures.grantExam(
                grantService, thptStudent, thptExam, 1, List.of(), "SCORE_AND_ANSWERS", thptServing.version().versionNo());

        JsonNode thptPrepare = getPrepareOk(thptStudent, thptGrant.entitlementId());
        assertThat(thptPrepare.has("scoringPresentation")).isFalse();

        Attempt thptAttempt = startAndAwaitOpen(thptStudent, thptGrant.entitlementId());
        JsonNode thptState = getStateOk(thptStudent, thptAttempt.getId());
        assertThat(thptState.has("scoringPresentation")).isFalse();

        UUID thptSession = claimSession(thptStudent, thptAttempt.getId());
        List<AttemptPart> thptPartRows = attemptPartRepository.findByAttemptIdOrderByOrdAsc(thptAttempt.getId());
        completeSequentialAttempt(thptStudent, thptAttempt.getId(), thptSession, thptPartRows, Map.of());

        JsonNode thptResult = getResultOk(thptStudent, thptAttempt.getId());
        assertThat(thptResult.has("scoringPresentation")).isFalse();

        JsonNode thptReview = getReviewOk(thptStudent, thptAttempt.getId());
        assertThat(thptReview.has("scoringPresentation")).isFalse();
    }

    private record BlockRef(String blockId, String partId, String sectionId, UUID subjectId) {}

    private UUID ensureKindId(String kindCode) {
        List<UUID> existing = jdbc.queryForList(
                """
                SELECT ci.id FROM catalog.catalog_item ci
                JOIN catalog.catalog_group cg ON cg.id = ci.group_id
                WHERE cg.code_normalized = 'exam' AND ci.code_normalized = ?
                LIMIT 1
                """,
                UUID.class,
                kindCode.toLowerCase(Locale.ROOT));
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }
        UUID examGroup = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_group WHERE code_normalized = 'exam' LIMIT 1",
                UUID.class);
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO catalog.catalog_item (id, group_id, code, code_normalized, value,
                    name_vi, name_en, display_order, status, is_system, depth, path)
                VALUES (?, ?, ?, ?, (SELECT COALESCE(MAX(value),0)+1 FROM catalog.catalog_item WHERE group_id = ?),
                    'Đánh giá tư duy (TSA)', 'Thinking Skills Assessment (TSA)', 9, 1, false, 1, ?)
                """,
                id,
                examGroup,
                kindCode,
                kindCode.toLowerCase(Locale.ROOT),
                examGroup,
                "/" + id + "/");
        if (TSA_KIND.equals(kindCode)) {
            createdTsaKindId = id;
        }
        return id;
    }

    private UUID insertAndPublishCustomExam(
            String kindCode,
            String timing,
            Integer durationMinutes,
            String partsJson,
            int questionCount,
            BigDecimal maxScore,
            List<BlockRef> refs) throws Exception {
        UUID examId = UUID.randomUUID();
        createdExamIds.add(examId);
        UUID kindItemId = ensureKindId(kindCode);
        jdbc.update(
                "INSERT INTO exam.exam (id, code, code_normalized, name, kind_item_id, scope, timing, duration_minutes, question_count, max_score, has_unpublished_changes) "
                        + "VALUES (?, ?, ?, ?, ?, 'FULL', ?, ?, ?, ?, true)",
                examId,
                examId.toString(),
                examId.toString(),
                "TSA Parity Exam " + kindCode,
                kindItemId,
                timing,
                durationMinutes,
                questionCount,
                maxScore);
        jdbc.update(
                "INSERT INTO exam.exam_structure (exam_id, parts, structure_hash) VALUES (?, cast(? as jsonb), 'tsa-parity')",
                examId,
                "{\"parts\":" + partsJson + "}");
        for (BlockRef ref : refs) {
            jdbc.update(
                    "INSERT INTO exam.exam_block_ref(id, exam_id, block_id, part_id, section_id, subject_item_id) VALUES (?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID(),
                    examId,
                    ref.blockId(),
                    ref.partId(),
                    ref.sectionId(),
                    ref.subjectId());
        }
        ExamListingFixture.fill(jdbc, examId);

        JsonNode checked = json(mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId)
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn());
        ArrayNode validPaths = objectMapper.createArrayNode();
        checked.path("paths").forEach(p -> {
            if ("VALID".equals(p.path("result").asText())) {
                validPaths.add(p.path("pathId").asText());
            }
        });
        assertThat(validPaths).as(checked.toString()).isNotEmpty();

        long rev = jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
        ObjectNode pubBody = objectMapper.createObjectNode().put("expectedRevision", rev);
        pubBody.set("pathIds", validPaths);
        mockMvc.perform(post("/api/v1/admin/exams/{id}/publish", examId)
                        .with(asUser(Permissions.EXAM_PUBLISH))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(pubBody.toString()))
                .andExpect(status().isOk());
        return examId;
    }

    private Map<String, UUID> insertQuestionSetFromDataset(UUID subjectId, JsonNode setNode) throws Exception {
        UUID parentId = UUID.randomUUID();
        createdQuestionIds.add(parentId);
        jdbc.update(
                "INSERT INTO questionbank.question(id, code, type, status, subject_item_id, current_version_no, points) "
                        + "VALUES (?,?,'QUESTION_SET','READY',?,1,?)",
                parentId,
                "TSA-SET-" + parentId,
                subjectId,
                setNode.path("points").decimalValue());

        Map<String, UUID> childIdByKey = new LinkedHashMap<>();
        List<Map<String, Object>> embeddedChildren = new ArrayList<>();
        int pos = 0;
        for (JsonNode child : setNode.path("children")) {
            UUID childId = UUID.randomUUID();
            String key = child.path("key").asText();
            String type = child.path("type").asText();
            BigDecimal pts = child.path("points").decimalValue();
            String childContent = child.path("content").asText();
            Object childBody = objectMapper.convertValue(child.path("body"), Object.class);
            childIdByKey.put(key, childId);

            Map<String, Object> embeddedChild = new LinkedHashMap<>();
            embeddedChild.put("id", childId.toString());
            embeddedChild.put("type", type);
            embeddedChild.put("content", childContent);
            embeddedChild.put("points", pts);
            embeddedChild.put("body", childBody);
            if (child.hasNonNull("solution")) {
                embeddedChild.put("solution", child.path("solution").asText());
            }
            embeddedChildren.add(embeddedChild);

            jdbc.update(
                    "INSERT INTO questionbank.question(id, code, type, status, parent_id, position, points) "
                            + "VALUES (?,?,?,'READY',?,?,?)",
                    childId,
                    "TSA-CH-" + childId,
                    type,
                    parentId,
                    pos++,
                    pts);
            String childSnap = objectMapper.writeValueAsString(Map.of(
                    "content", childContent,
                    "points", pts,
                    "body", childBody));
            jdbc.update(
                    "INSERT INTO questionbank.question_version(question_id, version_no, snapshot) VALUES (?, 1, cast(? as jsonb))",
                    childId,
                    childSnap);
        }

        String parentSnap = objectMapper.writeValueAsString(Map.of(
                "content", setNode.path("content").asText(),
                "points", setNode.path("points").decimalValue(),
                "body", Map.of(
                        "type", "QUESTION_SET",
                        "passage", setNode.path("passage").asText(),
                        "blankNumberStart", 1,
                        "children", embeddedChildren)));
        jdbc.update(
                "INSERT INTO questionbank.question_version(question_id, version_no, snapshot) VALUES (?, 1, cast(? as jsonb))",
                parentId,
                parentSnap);
        return childIdByKey;
    }

    /** {@code variant}: the scoring method of a TRUE_FALSE batch or the answer format of a SHORT_ANSWER batch. */
    private void insertQuestionBatch(
            UUID subjectId,
            String tagCode,
            QuestionType type,
            int totalCount,
            int rightCount,
            String variant,
            Map<UUID, AnswerValue> expectedAnswersByQ) throws Exception {
        UUID tagId = tagItemId(tagCode);
        for (int i = 0; i < totalCount; i++) {
            boolean answerRight = i < rightCount;
            UUID qId = switch (type) {
                case SINGLE_CHOICE -> {
                    UUID id = insertSingleChoice(subjectId);
                    expectedAnswersByQ.put(id, new AnswerValue.SingleChoice(answerRight ? "a" : "b"));
                    yield id;
                }
                case TRUE_FALSE -> {
                    UUID id = insertTrueFalse(subjectId, variant);
                    // Answer 3 of 4 right on wrong cases so partial credit would change the score on base code
                    expectedAnswersByQ.put(id, new AnswerValue.TrueFalse(
                            answerRight
                                    ? Map.of("s1", true, "s2", false, "s3", true, "s4", false)
                                    : Map.of("s1", true, "s2", false, "s3", true, "s4", true)));
                    yield id;
                }
                case MATCHING -> {
                    UUID id = insertMatchingFourPairs(subjectId);
                    // Answer 3 of 4 pairs right (l4 omitted -> valid under AnswerValueValidator) on wrong cases
                    expectedAnswersByQ.put(id, new AnswerValue.Matching(
                            answerRight
                                    ? Map.of("l1", "r1", "l2", "r2", "l3", "r3", "l4", "r4")
                                    : Map.of("l1", "r1", "l2", "r2", "l3", "r3")));
                    yield id;
                }
                case SHORT_ANSWER -> {
                    UUID id = insertShortAnswer(subjectId, BigDecimal.ONE, List.of("0,25"), variant);
                    expectedAnswersByQ.put(id, new AnswerValue.ShortAnswer(answerRight ? "0,25" : "0.25"));
                    yield id;
                }
                default -> throw new IllegalArgumentException("Unsupported type: " + type);
            };
            jdbc.update(
                    "INSERT INTO questionbank.question_tag(question_id, tag_item_id) VALUES (?, ?)",
                    qId,
                    tagId);
        }
    }

    /** A READY set of {@code size} four-option SC children, tagged at the root like the bank's single questions. */
    private void insertSingleChoiceSet(
            UUID subjectId,
            String tagCode,
            int size,
            int rightCount,
            Map<UUID, AnswerValue> expectedAnswersByQ) throws Exception {
        ObjectNode setNode = objectMapper.createObjectNode()
                .put("passage", "<p>TSA science passage</p>")
                .put("content", "<p>TSA science set</p>")
                .put("points", size);
        ArrayNode children = setNode.putArray("children");
        for (int i = 0; i < size; i++) {
            ObjectNode child = children.addObject()
                    .put("key", "c" + i)
                    .put("type", "SINGLE_CHOICE")
                    .put("points", 1)
                    .put("content", "<p>TSA SC child</p>");
            ArrayNode options = child.putObject("body").put("type", "SINGLE_CHOICE").putArray("options");
            for (String option : List.of("a", "b", "c", "d")) {
                options.addObject().put("id", option).put("content", option.toUpperCase(Locale.ROOT))
                        .put("correct", "a".equals(option));
            }
        }
        Map<String, UUID> childIdByKey = insertQuestionSetFromDataset(subjectId, setNode);
        for (int i = 0; i < size; i++) {
            expectedAnswersByQ.put(childIdByKey.get("c" + i), new AnswerValue.SingleChoice(i < rightCount ? "a" : "b"));
        }
        jdbc.update(
                "INSERT INTO questionbank.question_tag(question_id, tag_item_id) "
                        + "SELECT parent_id, ? FROM questionbank.question WHERE id = ?",
                tagItemId(tagCode),
                childIdByKey.get("c0"));
    }

    private UUID tagItemId(String tagCode) {
        return jdbc.queryForObject(
                """
                SELECT ci.id FROM catalog.catalog_item ci
                JOIN catalog.catalog_group cg ON cg.id = ci.group_id
                WHERE cg.code_normalized = 'question_tag' AND ci.code_normalized = ?
                """,
                UUID.class,
                tagCode.toLowerCase(Locale.ROOT));
    }

    private UUID createSubject() {
        UUID id = UUID.randomUUID();
        createdSubjectIds.add(id);
        UUID subjectGroup = jdbc.queryForObject(
                "SELECT group_id FROM catalog.catalog_item WHERE code = 'TOAN' LIMIT 1", UUID.class);
        String code = "TSAS_" + id.toString().replace("-", "");
        jdbc.update(
                """
                INSERT INTO catalog.catalog_item (id, group_id, code, code_normalized, value,
                    name_vi, name_en, display_order, status, is_system, depth, path)
                VALUES (?, ?, ?, ?, (SELECT COALESCE(MAX(value),0)+1 FROM catalog.catalog_item WHERE group_id=?),
                    'TSA Subject', 'TSA Subject', 0, 1, false, 1, ?)
                """,
                id, subjectGroup, code, code.toLowerCase(Locale.ROOT), subjectGroup, "/" + id + "/");
        return id;
    }

    private String createQuestionTag() {
        UUID id = UUID.randomUUID();
        createdTagIds.add(id);
        UUID tagGroup = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_group WHERE code_normalized = 'question_tag' LIMIT 1",
                UUID.class);
        String code = "TSATAG_" + id.toString().replace("-", "");
        jdbc.update(
                """
                INSERT INTO catalog.catalog_item (id, group_id, code, code_normalized, value,
                    name_vi, name_en, display_order, status, is_system, depth, path)
                VALUES (?, ?, ?, ?, (SELECT COALESCE(MAX(value),0)+1 FROM catalog.catalog_item WHERE group_id=?),
                    'TSA Tag', 'TSA Tag', 0, 1, false, 1, ?)
                """,
                id, tagGroup, code, code.toLowerCase(Locale.ROOT), tagGroup, "/" + id + "/");
        return code;
    }

    private UUID catalogSubjectId(String code) {
        return jdbc.queryForObject(
                """
                SELECT ci.id FROM catalog.catalog_item ci
                JOIN catalog.catalog_group cg ON cg.id = ci.group_id
                WHERE cg.code_normalized = 'subject' AND ci.code = ?
                LIMIT 1
                """,
                UUID.class,
                code);
    }

    private String subjectCode(UUID subjectId) {
        return jdbc.queryForObject("SELECT code FROM catalog.catalog_item WHERE id = ?", String.class, subjectId);
    }

    private UUID insertSingleChoice(UUID subjectId) {
        UUID id = UUID.randomUUID();
        createdQuestionIds.add(id);
        jdbc.update(
                "INSERT INTO questionbank.question(id, code, type, status, subject_item_id, current_version_no, points) "
                        + "VALUES (?,?,'SINGLE_CHOICE','READY',?,1,1)",
                id, "TSA-SC-" + id, subjectId);
        String snapshot = """
                {
                  "content": "<p>TSA SC</p>",
                  "points": 1,
                  "body": {
                    "type": "SINGLE_CHOICE",
                    "options": [
                      {"id": "a", "content": "A", "correct": true},
                      {"id": "b", "content": "B", "correct": false},
                      {"id": "c", "content": "C", "correct": false},
                      {"id": "d", "content": "D", "correct": false}
                    ]
                  }
                }
                """;
        jdbc.update(
                "INSERT INTO questionbank.question_version(question_id, version_no, snapshot) VALUES (?, 1, cast(? as jsonb))",
                id, snapshot);
        return id;
    }

    private UUID insertTrueFalse(UUID subjectId, String method) throws Exception {
        boolean countTable = "COUNT_TABLE".equals(method);
        if (!countTable && !"PER_STATEMENT".equals(method)) {
            throw new IllegalArgumentException("Unsupported TRUE_FALSE scoringMethod: " + method);
        }
        UUID id = UUID.randomUUID();
        createdQuestionIds.add(id);
        jdbc.update(
                "INSERT INTO questionbank.question(id, code, type, status, subject_item_id, current_version_no, points) "
                        + "VALUES (?,?,'TRUE_FALSE','READY',?,1,1)",
                id, "TSA-TF-" + id, subjectId);

        boolean[] answers = {true, false, true, false};
        List<Map<String, Object>> statements = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            Map<String, Object> stmt = new LinkedHashMap<>();
            stmt.put("id", "s" + (i + 1));
            stmt.put("content", "S" + (i + 1));
            stmt.put("answer", answers[i]);
            if (!countTable) {
                stmt.put("points", new BigDecimal("0.25"));
            }
            statements.add(stmt);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "TRUE_FALSE");
        body.put("scoringMethod", method);
        if (countTable) {
            body.put("scoreTable", List.of(
                    new BigDecimal("0.1"),
                    new BigDecimal("0.25"),
                    new BigDecimal("0.5"),
                    BigDecimal.ONE));
        }
        body.put("statements", statements);

        String snapshot = objectMapper.writeValueAsString(Map.of(
                "content", "<p>TSA TF</p>",
                "points", 1,
                "body", body));
        jdbc.update(
                "INSERT INTO questionbank.question_version(question_id, version_no, snapshot) VALUES (?, 1, cast(? as jsonb))",
                id, snapshot);
        return id;
    }

    private UUID insertMatchingFourPairs(UUID subjectId) {
        UUID id = UUID.randomUUID();
        createdQuestionIds.add(id);
        jdbc.update(
                "INSERT INTO questionbank.question(id, code, type, status, subject_item_id, current_version_no, points) "
                        + "VALUES (?,?,'MATCHING','READY',?,1,1)",
                id, "TSA-MA-" + id, subjectId);
        String snapshot = """
                {
                  "content": "<p>TSA MATCHING</p>",
                  "points": 1,
                  "body": {
                    "type": "MATCHING",
                    "reuseRight": false,
                    "left": [
                      {"id": "l1", "content": "L1"},
                      {"id": "l2", "content": "L2"},
                      {"id": "l3", "content": "L3"},
                      {"id": "l4", "content": "L4"}
                    ],
                    "right": [
                      {"id": "r1", "content": "R1"},
                      {"id": "r2", "content": "R2"},
                      {"id": "r3", "content": "R3"},
                      {"id": "r4", "content": "R4"}
                    ],
                    "pairs": [
                      {"leftId": "l1", "rightId": "r1", "points": 0.25},
                      {"leftId": "l2", "rightId": "r2", "points": 0.25},
                      {"leftId": "l3", "rightId": "r3", "points": 0.25},
                      {"leftId": "l4", "rightId": "r4", "points": 0.25}
                    ]
                  }
                }
                """;
        jdbc.update(
                "INSERT INTO questionbank.question_version(question_id, version_no, snapshot) VALUES (?, 1, cast(? as jsonb))",
                id, snapshot);
        return id;
    }

    private UUID insertShortAnswer(
            UUID subjectId, BigDecimal points, List<String> acceptedAnswers, String answerFormat) throws Exception {
        UUID id = UUID.randomUUID();
        createdQuestionIds.add(id);
        jdbc.update(
                "INSERT INTO questionbank.question(id, code, type, status, subject_item_id, current_version_no, points) "
                        + "VALUES (?,?,'SHORT_ANSWER','READY',?,1,?)",
                id, "TSA-SA-" + id, subjectId, points);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "SHORT_ANSWER");
        body.put("inputHint", "Decimal");
        body.put("answers", acceptedAnswers);
        if (answerFormat != null) {
            body.put("answerFormat", answerFormat);
        }
        String snapshot = objectMapper.writeValueAsString(Map.of(
                "content", "<p>TSA SA</p>",
                "points", points,
                "body", body));
        jdbc.update(
                "INSERT INTO questionbank.question_version(question_id, version_no, snapshot) VALUES (?, 1, cast(? as jsonb))",
                id, snapshot);
        return id;
    }

    private static String singleChoicePartsJson(String subjectCode) {
        return """
                [{"id":"p1","order":1,"name":"Phần 1","questionCount":1,"questionCountOnPaper":1,"questionCountRequired":1,"maxPoints":1.00,
                  "participation":{"mode":"ALL","choose":null},
                  "sections":[{"id":"sec1","subjectCode":"%s","questionCount":1,
                    "blocks":[{"id":"b1","name":"SC","questionType":"SINGLE_CHOICE","questionCount":1,"requiredPointsPerQuestion":1}]}],
                  "options":[]}]
                """.formatted(subjectCode);
    }

    private UUID generatePreview(UUID examId) throws Exception {
        JsonNode result = json(mockMvc.perform(post("/api/v1/admin/exams/{id}/preview", examId)
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":{\"kind\":\"EXAM\"},\"seed\":20261201}"))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(result.path("status").asText()).as(result.path("issues").toString()).isEqualTo("GENERATED");
        return UUID.fromString(result.path("previewId").asText());
    }

    private JsonNode getPaperOk(UUID examId, UUID previewId) throws Exception {
        return json(mockMvc.perform(get("/api/v1/admin/exams/{id}/preview/{previewId}/paper", examId, previewId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn());
    }

    private JsonNode gradePreviewOk(UUID examId, UUID previewId, Map<String, Object> answers) throws Exception {
        return json(mockMvc.perform(post("/api/v1/admin/exams/{id}/preview/{previewId}/grade", examId, previewId)
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("answers", answers))))
                .andExpect(status().isOk())
                .andReturn());
    }

    private UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    private Attempt startAndAwaitOpen(UUID userId, UUID entitlementId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/me/attempts")
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new StartAttemptRequest(entitlementId, null))))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID attemptId = UUID.fromString(json(res).path("attemptId").asText());
        long deadlineNanos = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            Attempt current = attemptRepository.findById(attemptId).orElse(null);
            if (current != null && current.getState() == AttemptState.IN_PROGRESS) {
                return current;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for attempt " + attemptId + " to become IN_PROGRESS");
    }

    private UUID claimSession(UUID userId, UUID attemptId) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/session", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ClaimSessionRequest(null, false))))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(json(res).path("sessionId").asText());
    }

    private MvcResult performSubmit(
            UUID userId, UUID attemptId, String idempotencyKey, UUID sessionId, SubmitAttemptRequest request)
            throws Exception {
        var req = post("/api/v1/me/attempts/{attemptId}/submit", attemptId)
                .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                .header("Idempotency-Key", idempotencyKey)
                .header("X-Attempt-Session", sessionId.toString());
        if (request != null) {
            req = req.contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request));
        }
        return mockMvc.perform(req).andReturn();
    }

    private void completeSequentialAttempt(
            UUID userId,
            UUID attemptId,
            UUID sessionId,
            List<AttemptPart> orderedParts,
            Map<UUID, AnswerValue> answersByItemId) throws Exception {
        List<AttemptItem> items = loadOrderedItems(attemptId, orderedParts);
        Map<UUID, List<FinalAnswerChange>> finalsByPartId = new LinkedHashMap<>();
        for (AttemptItem item : items) {
            AnswerValue ans = answersByItemId.get(item.getId());
            if (ans != null) {
                finalsByPartId
                        .computeIfAbsent(item.getPartId(), ignored -> new ArrayList<>())
                        .add(new FinalAnswerChange(item.getId(), 1L, ans));
            }
        }

        for (int idx = 0; idx < orderedParts.size() - 1; idx++) {
            AttemptPart part = orderedParts.get(idx);
            List<FinalAnswerChange> finals = finalsByPartId.getOrDefault(part.getId(), List.of());
            mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/parts/{partId}/finish", attemptId, part.getId())
                            .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                            .header("X-Attempt-Session", sessionId.toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new FinishPartRequest(finals))))
                    .andExpect(status().isOk());
        }

        AttemptPart lastPart = orderedParts.getLast();
        List<FinalAnswerChange> lastFinals = finalsByPartId.getOrDefault(lastPart.getId(), List.of());
        mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/submit", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("X-Attempt-Session", sessionId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SubmitAttemptRequest(lastFinals))))
                .andExpect(status().isOk());

        drainAllOutbox();
    }

    private JsonNode getPrepareOk(UUID userId, UUID entitlementId) throws Exception {
        return json(mockMvc.perform(get("/api/v1/me/entitlements/{entitlementId}/prepare", entitlementId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andExpect(status().isOk())
                .andReturn());
    }

    private JsonNode getStateOk(UUID userId, UUID attemptId) throws Exception {
        return json(mockMvc.perform(get("/api/v1/me/attempts/{attemptId}", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andExpect(status().isOk())
                .andReturn());
    }

    private JsonNode getResultOk(UUID userId, UUID attemptId) throws Exception {
        return json(mockMvc.perform(get("/api/v1/me/attempts/{attemptId}/result", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andExpect(status().isOk())
                .andReturn());
    }

    private JsonNode getReviewOk(UUID userId, UUID attemptId) throws Exception {
        return json(mockMvc.perform(get("/api/v1/me/attempts/{attemptId}/review", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andExpect(status().isOk())
                .andReturn());
    }

    private List<AttemptItem> loadOrderedItems(UUID attemptId, List<AttemptPart> orderedParts) {
        List<AttemptItem> items = new ArrayList<>(attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attemptId));
        Map<UUID, Integer> partOrd = new HashMap<>(orderedParts.size());
        for (AttemptPart part : orderedParts) {
            partOrd.put(part.getId(), part.getOrd());
        }
        items.sort(Comparator
                .comparingInt((AttemptItem i) -> partOrd.getOrDefault(i.getPartId(), Integer.MAX_VALUE))
                .thenComparingInt(AttemptItem::getOrd));
        return items;
    }

    private static JsonNode findGradedItem(JsonNode items, UUID questionId) {
        for (JsonNode item : items) {
            if (questionId.toString().equals(item.path("questionId").asText())) {
                return item;
            }
        }
        throw new AssertionError("Missing graded item " + questionId);
    }

    private void cleanupSyntheticExam(UUID examId) {
        jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM questionbank.question_usage_ledger WHERE exam_id = ?", examId);
        jdbc.update(
                "DELETE FROM shared.outbox_event WHERE payload->>'examId' = ? OR payload->>'targetId' = ?",
                examId.toString(),
                examId.toString());
        jdbc.update("DELETE FROM exam.exam_check_run WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_version WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_block_ref WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_listing WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_cover_asset WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_structure WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
    }

    private int drainAllOutbox() {
        int total = 0;
        int batch;
        do {
            batch = outboxRelay.relayBatch(500);
            total += batch;
        } while (batch > 0);
        return total;
    }

    private JsonNode json(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }
}
