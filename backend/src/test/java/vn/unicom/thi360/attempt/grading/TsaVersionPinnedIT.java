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
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import vn.unicom.thi360.attempt.api.AnswerChange;
import vn.unicom.thi360.attempt.api.ClaimSessionRequest;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.SaveAnswersRequest;
import vn.unicom.thi360.attempt.api.StartAttemptRequest;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.ExamListingFixture;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.ForbiddenKeysAssert;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Import(AttemptTestFixtures.MutableClockConfig.class)
class TsaVersionPinnedIT extends AbstractIntegrationTest {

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
    @Autowired private OutboxRelay outboxRelay;

    private final List<UUID> createdUserIds = new ArrayList<>();
    private final List<UUID> createdExamIds = new ArrayList<>();
    private final List<UUID> createdQuestionIds = new ArrayList<>();
    private final List<UUID> createdSubjectIds = new ArrayList<>();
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
    void inProgressAttemptPinnedToVersionAAcrossSecondSessionAndNewAttemptUsesVersionB() throws Exception {
        UUID subjectId = createSubject();
        SetIds set = insertVersionedQuestionSet(subjectId);
        UUID examId = publishTsaSetExam(subjectId);

        UUID student = createStudent("tsa-ver-pin");
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line grant = AttemptTestFixtures.grantExam(
                grantService, student, examId, 3, List.of(), serving.version().versionNo());

        Attempt attempt1 = startAndAwaitOpen(student, grant.entitlementId());
        UUID session1 = claimSession(student, attempt1.getId(), false);
        Map<UUID, AttemptItem> items1 = itemsByQuestionId(attempt1.getId());
        assertThat(items1.get(set.parentId()).getQuestionVersionNo()).isEqualTo(1);
        assertThat(items1.get(set.matchChildId()).getQuestionVersionNo()).isEqualTo(1);

        JsonNode stateBeforePublish = getStateOk(student, attempt1.getId());
        assertThat(findStateItemByType(stateBeforePublish, "QUESTION_SET")
                .path("questionBody")
                .path("passage")
                .asText())
                .contains("Ngữ liệu dùng chung phiên bản A");
        JsonNode matchStateBefore = findStateItemByType(stateBeforePublish, "MATCHING");
        assertThat(matchStateBefore.path("content").asText()).contains("Ghép đôi phiên bản A");

        MvcResult saveRes = mockMvc.perform(put("/api/v1/me/attempts/{attemptId}/answers", attempt1.getId())
                        .with(AttemptTestFixtures.asExamUser(student, "learner"))
                        .header("X-Attempt-Session", session1.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SaveAnswersRequest(
                                List.of(new AnswerChange(
                                        items1.get(set.tfChildId()).getId(),
                                        1L,
                                        new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false)))),
                                List.of(),
                                null))))
                .andReturn();
        assertThat(saveRes.getResponse().getStatus()).isEqualTo(200);

        publishVersionB(set);

        UUID session2 = claimSession(student, attempt1.getId(), true);
        assertThat(session2).isNotEqualTo(session1);

        JsonNode stateAfterPublish = getStateOk(student, attempt1.getId());
        assertThat(findStateItemByType(stateAfterPublish, "QUESTION_SET")
                .path("questionBody")
                .path("passage")
                .asText())
                .contains("Ngữ liệu dùng chung phiên bản A");
        JsonNode matchStateAfter = findStateItemByType(stateAfterPublish, "MATCHING");
        assertThat(matchStateAfter.path("content").asText()).contains("Ghép đôi phiên bản A");
        assertThat(matchStateAfter.path("questionBody").path("left").get(0).path("content").asText())
                .contains("Trái A1");

        submitAttempt(student, attempt1.getId(), session2, List.of(
                new FinalAnswerChange(
                        items1.get(set.matchChildId()).getId(),
                        1L,
                        new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3"))),
                new FinalAnswerChange(
                        items1.get(set.scChildId()).getId(),
                        1L,
                        new AnswerValue.SingleChoice("a"))));

        JsonNode result1 = getResultOk(student, attempt1.getId());
        assertThat(result1.path("rawScore").decimalValue()).isEqualByComparingTo("3.00");
        JsonNode review1 = getReviewOk(student, attempt1.getId());
        assertThat(findReviewItem(review1, items1.get(set.parentId()).getId())
                .path("body")
                .path("passage")
                .asText())
                .contains("Ngữ liệu dùng chung phiên bản A");
        JsonNode review1Match = findReviewItem(review1, items1.get(set.matchChildId()).getId());
        assertThat(review1Match.path("content").asText()).contains("Ghép đôi phiên bản A");
        assertThat(review1Match.path("solution").asText()).contains("Lời giải phiên bản A");
        assertThat(review1Match.path("outcome").asText()).isEqualTo("CORRECT");
        assertThat(review1Match.path("earnedPoints").decimalValue()).isEqualByComparingTo("1.00");
        assertMatchingKeys(review1Match, Map.of("l1", "r1", "l2", "r2", "l3", "r3"));

        // Version A matching key must now fail on Attempt 2 while still scoring 3/3 on Attempt 1 above
        Attempt attempt2 = startAndAwaitOpen(student, grant.entitlementId());
        UUID session2Attempt = claimSession(student, attempt2.getId(), false);
        Map<UUID, AttemptItem> items2 = itemsByQuestionId(attempt2.getId());
        assertThat(items2.get(set.parentId()).getQuestionVersionNo()).isEqualTo(2);
        assertThat(items2.get(set.matchChildId()).getQuestionVersionNo()).isEqualTo(2);

        JsonNode state2 = getStateOk(student, attempt2.getId());
        assertThat(findStateItemByType(state2, "QUESTION_SET")
                .path("questionBody")
                .path("passage")
                .asText())
                .contains("Ngữ liệu dùng chung phiên bản B");
        JsonNode state2Match = findStateItemByType(state2, "MATCHING");
        assertThat(state2Match.path("content").asText()).contains("Ghép đôi phiên bản B");
        assertThat(state2Match.path("questionBody").path("left").get(0).path("content").asText())
                .contains("Trái B1");

        submitAttempt(student, attempt2.getId(), session2Attempt, List.of(
                new FinalAnswerChange(
                        items2.get(set.tfChildId()).getId(),
                        1L,
                        new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false))),
                new FinalAnswerChange(
                        items2.get(set.matchChildId()).getId(),
                        1L,
                        new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3"))),
                new FinalAnswerChange(
                        items2.get(set.scChildId()).getId(),
                        1L,
                        new AnswerValue.SingleChoice("a"))));

        JsonNode result2 = getResultOk(student, attempt2.getId());
        assertThat(result2.path("rawScore").decimalValue()).isEqualByComparingTo("2.00");
        JsonNode review2 = getReviewOk(student, attempt2.getId());
        JsonNode review2Match = findReviewItem(review2, items2.get(set.matchChildId()).getId());
        assertThat(review2Match.path("content").asText()).contains("Ghép đôi phiên bản B");
        assertThat(review2Match.path("outcome").asText()).isEqualTo("WRONG");
        assertThat(review2Match.path("earnedPoints").decimalValue()).isEqualByComparingTo("0.00");
        assertMatchingKeys(review2Match, Map.of("l1", "r2", "l2", "r3", "l3", "r1"));

        Attempt attempt3 = startAndAwaitOpen(student, grant.entitlementId());
        UUID session3Attempt = claimSession(student, attempt3.getId(), false);
        Map<UUID, AttemptItem> items3 = itemsByQuestionId(attempt3.getId());
        submitAttempt(student, attempt3.getId(), session3Attempt, List.of(
                new FinalAnswerChange(
                        items3.get(set.tfChildId()).getId(),
                        1L,
                        new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", false))),
                new FinalAnswerChange(
                        items3.get(set.matchChildId()).getId(),
                        1L,
                        new AnswerValue.Matching(Map.of("l1", "r2", "l2", "r3", "l3", "r1"))),
                new FinalAnswerChange(
                        items3.get(set.scChildId()).getId(),
                        1L,
                        new AnswerValue.SingleChoice("a"))));

        JsonNode result3 = getResultOk(student, attempt3.getId());
        assertThat(result3.path("rawScore").decimalValue()).isEqualByComparingTo("3.00");
        JsonNode review3 = getReviewOk(student, attempt3.getId());
        JsonNode review3Match = findReviewItem(review3, items3.get(set.matchChildId()).getId());
        assertThat(review3Match.path("outcome").asText()).isEqualTo("CORRECT");
        assertThat(review3Match.path("earnedPoints").decimalValue()).isEqualByComparingTo("1.00");
    }

    @Test
    void gradedAttemptUnchangedAfterPublishAndScoreEntitlementGets403OnReview() throws Exception {
        UUID subjectId = createSubject();
        SetIds set = insertVersionedQuestionSet(subjectId);
        UUID examId = publishTsaSetExam(subjectId);

        UUID student = createStudent("tsa-ac38");
        ServingExam serving = publishedExamPort.findServing(examId).orElseThrow();
        GrantOrderResult.Line fullGrant = AttemptTestFixtures.grantExam(
                grantService, student, examId, 1, List.of(), serving.version().versionNo());
        GrantOrderResult.Line scoreGrant = AttemptTestFixtures.grantExam(
                grantService, student, examId, 1, List.of(), serving.version().versionNo());

        Attempt fullAttempt = startAndAwaitOpen(student, fullGrant.entitlementId());
        UUID fullSession = claimSession(student, fullAttempt.getId(), false);
        Map<UUID, AttemptItem> fullItems = itemsByQuestionId(fullAttempt.getId());
        submitAttempt(student, fullAttempt.getId(), fullSession, List.of(
                new FinalAnswerChange(
                        fullItems.get(set.tfChildId()).getId(),
                        1L,
                        new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true))),
                new FinalAnswerChange(
                        fullItems.get(set.matchChildId()).getId(),
                        1L,
                        new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3"))),
                new FinalAnswerChange(
                        fullItems.get(set.scChildId()).getId(),
                        1L,
                        new AnswerValue.SingleChoice("a"))));

        Attempt scoreOnlyAttempt = startAndAwaitOpen(student, scoreGrant.entitlementId());
        UUID scoreSession = claimSession(student, scoreOnlyAttempt.getId(), false);
        Map<UUID, AttemptItem> scoreItems = itemsByQuestionId(scoreOnlyAttempt.getId());
        submitAttempt(student, scoreOnlyAttempt.getId(), scoreSession, List.of(
                new FinalAnswerChange(
                        scoreItems.get(set.tfChildId()).getId(),
                        1L,
                        new AnswerValue.TrueFalse(Map.of("s1", true, "s2", false, "s3", true, "s4", true))),
                new FinalAnswerChange(
                        scoreItems.get(set.matchChildId()).getId(),
                        1L,
                        new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r2", "l3", "r3"))),
                new FinalAnswerChange(
                        scoreItems.get(set.scChildId()).getId(),
                        1L,
                        new AnswerValue.SingleChoice("a"))));

        JsonNode fullResultBefore = getResultOk(student, fullAttempt.getId());
        assertThat(fullResultBefore.path("rawScore").decimalValue()).isEqualByComparingTo("2.00");
        JsonNode fullReviewBefore = getReviewOk(student, fullAttempt.getId());
        JsonNode scoreResultBefore = getResultOk(student, scoreOnlyAttempt.getId());
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(scoreResultBefore);

        publishVersionB(set);

        // Neither /result nor /review emits time-dependent fields at read time (timestamps come from persisted attempt state), so compare full JSON.
        JsonNode fullResultAfter = getResultOk(student, fullAttempt.getId());
        assertThat(fullResultAfter).isEqualTo(fullResultBefore);
        assertThat(fullResultAfter.path("rawScore").decimalValue()).isEqualByComparingTo("2.00");
        assertThat(fullResultAfter.path("displayScore").decimalValue()).isEqualByComparingTo("2.00");

        JsonNode fullReviewAfter = getReviewOk(student, fullAttempt.getId());
        assertThat(fullReviewAfter).isEqualTo(fullReviewBefore);
        assertThat(findReviewItem(fullReviewAfter, fullItems.get(set.parentId()).getId())
                .path("body")
                .path("passage")
                .asText())
                .contains("Ngữ liệu dùng chung phiên bản A");
        JsonNode tfRev = findReviewItem(fullReviewAfter, fullItems.get(set.tfChildId()).getId());
        JsonNode matchRev = findReviewItem(fullReviewAfter, fullItems.get(set.matchChildId()).getId());
        JsonNode scRev = findReviewItem(fullReviewAfter, fullItems.get(set.scChildId()).getId());
        assertThat(tfRev.path("outcome").asText()).isEqualTo("WRONG");
        assertThat(tfRev.path("earnedPoints").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(matchRev.path("content").asText()).contains("Ghép đôi phiên bản A");
        assertThat(matchRev.path("outcome").asText()).isEqualTo("CORRECT");
        assertThat(matchRev.path("earnedPoints").decimalValue()).isEqualByComparingTo("1.00");
        assertMatchingKeys(matchRev, Map.of("l1", "r1", "l2", "r2", "l3", "r3"));
        assertThat(scRev.path("outcome").asText()).isEqualTo("CORRECT");
        assertThat(scRev.path("earnedPoints").decimalValue()).isEqualByComparingTo("1.00");

        // Second scored attempt keeps pinned version A score and allows full review
        JsonNode scoreResult = getResultOk(student, scoreOnlyAttempt.getId());
        assertThat(scoreResult).isEqualTo(scoreResultBefore);
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(scoreResult);
        assertThat(scoreResult.path("rawScore").decimalValue()).isEqualByComparingTo("2.00");
        assertThat(scoreResult.path("displayScore").decimalValue()).isEqualByComparingTo("2.00");
        assertThat(scoreResult.has("resultView")).isFalse();
        assertThat(scoreResult.path("reviewAvailable").asBoolean()).isTrue();

        MvcResult secondReview = mockMvc.perform(get("/api/v1/me/attempts/{attemptId}/review", scoreOnlyAttempt.getId())
                        .with(AttemptTestFixtures.asExamUser(student, "learner")))
                .andReturn();
        assertThat(secondReview.getResponse().getStatus()).isEqualTo(200);
        JsonNode secondReviewNode = objectMapper.readTree(secondReview.getResponse().getContentAsString());
        ForbiddenKeysAssert.assertNoForbiddenKeys(
                secondReviewNode,
                java.util.Set.of("gradingGuide", "rubric", "sampleAnswer", "commonMistakes", "exactFraction"),
                "review-scored");
        assertThat(secondReviewNode.has("resultView")).isFalse();
        JsonNode secondMatchRev = findReviewItem(secondReviewNode, scoreItems.get(set.matchChildId()).getId());
        assertThat(secondMatchRev.path("content").asText()).contains("Ghép đôi phiên bản A");
        assertThat(secondMatchRev.path("solution").asText()).contains("Lời giải phiên bản A");
        assertThat(secondMatchRev.path("outcome").asText()).isEqualTo("CORRECT");
        assertThat(secondMatchRev.path("earnedPoints").decimalValue()).isEqualByComparingTo("1.00");
        assertMatchingKeys(secondMatchRev, Map.of("l1", "r1", "l2", "r2", "l3", "r3"));
    }

    private record SetIds(UUID parentId, UUID tfChildId, UUID matchChildId, UUID scChildId) {}

    private SetIds insertVersionedQuestionSet(UUID subjectId) throws Exception {
        UUID parentId = UUID.randomUUID();
        UUID tfId = UUID.randomUUID();
        UUID matchId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        createdQuestionIds.add(parentId);

        jdbc.update(
                "INSERT INTO questionbank.question(id, code, type, status, subject_item_id, current_version_no, points) "
                        + "VALUES (?,?,'QUESTION_SET','READY',?,1,3)",
                parentId, "TSA-VP-SET-" + parentId, subjectId);

        insertChildRow(tfId, "TSA-VP-TF-" + tfId, "TRUE_FALSE", parentId, 0);
        insertChildRow(matchId, "TSA-VP-MA-" + matchId, "MATCHING", parentId, 1);
        insertChildRow(scId, "TSA-VP-SC-" + scId, "SINGLE_CHOICE", parentId, 2);

        SetIds set = new SetIds(parentId, tfId, matchId, scId);
        insertSetVersion(set, 1, "A", Map.of("l1", "r1", "l2", "r2", "l3", "r3"));
        return set;
    }

    private void publishVersionB(SetIds set) throws Exception {
        insertSetVersion(set, 2, "B", Map.of("l1", "r2", "l2", "r3", "l3", "r1"));
        for (UUID qId : List.of(set.parentId(), set.tfChildId(), set.matchChildId(), set.scChildId())) {
            jdbc.update("UPDATE questionbank.question SET current_version_no = 2 WHERE id = ?", qId);
        }
    }

    private void insertSetVersion(
            SetIds set, int versionNo, String verLabel, Map<String, String> matchingPairs) throws Exception {
        String tfContent = "<p>Đúng sai 4 mệnh đề</p>";
        String matchContent = "<p>Ghép đôi phiên bản " + verLabel + "</p>";
        String matchSolution = "<p>Lời giải phiên bản " + verLabel + "</p>";
        String scContent = "<p>Một lựa chọn</p>";

        Map<String, Object> tfBody = tfBody();
        Map<String, Object> matchBody = matchingBody(verLabel, matchingPairs);
        Map<String, Object> scBody = scBody();

        insertQuestionVersion(set.tfChildId(), versionNo, childSnapshotJson(tfContent, null, tfBody));
        insertQuestionVersion(set.matchChildId(), versionNo, childSnapshotJson(matchContent, matchSolution, matchBody));
        insertQuestionVersion(set.scChildId(), versionNo, childSnapshotJson(scContent, null, scBody));

        List<Map<String, Object>> embeddedChildren = List.of(
                embeddedChild(set.tfChildId(), "TRUE_FALSE", tfContent, null, tfBody),
                embeddedChild(set.matchChildId(), "MATCHING", matchContent, matchSolution, matchBody),
                embeddedChild(set.scChildId(), "SINGLE_CHOICE", scContent, null, scBody));
        insertQuestionVersion(set.parentId(), versionNo, parentSnapshotJson(verLabel, embeddedChildren));
    }

    private void insertQuestionVersion(UUID questionId, int versionNo, String snapshotJson) {
        jdbc.update(
                "INSERT INTO questionbank.question_version(question_id, version_no, snapshot) VALUES (?, ?, cast(? as jsonb))",
                questionId,
                versionNo,
                snapshotJson);
    }

    private void insertChildRow(UUID id, String code, String type, UUID parentId, int position) {
        jdbc.update(
                "INSERT INTO questionbank.question(id, code, type, status, parent_id, position, points) "
                        + "VALUES (?,?,?,'READY',?,?,1)",
                id, code, type, parentId, position);
    }

    private String childSnapshotJson(
            String content, String solution, Map<String, Object> body) throws Exception {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("content", content);
        if (solution != null) {
            snap.put("solution", solution);
        }
        snap.put("points", 1);
        snap.put("body", body);
        return objectMapper.writeValueAsString(snap);
    }

    private Map<String, Object> embeddedChild(
            UUID id, String type, String content, String solution, Map<String, Object> body) {
        Map<String, Object> child = new LinkedHashMap<>();
        child.put("id", id.toString());
        child.put("type", type);
        child.put("content", content);
        if (solution != null) {
            child.put("solution", solution);
        }
        child.put("points", 1);
        child.put("body", body);
        return child;
    }

    private String parentSnapshotJson(String verLabel, List<Map<String, Object>> children) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "content", "<p>Chùm TSA kiểm tra ghim phiên bản</p>",
                "points", 3,
                "body", Map.of(
                        "type", "QUESTION_SET",
                        "passage", "<p>Ngữ liệu dùng chung phiên bản " + verLabel + "</p>",
                        "children", children)));
    }

    private static Map<String, Object> tfBody() {
        return Map.of(
                "type", "TRUE_FALSE",
                "scoringMethod", "PER_STATEMENT",
                "statements", List.of(
                        Map.of("id", "s1", "content", "S1", "answer", true, "points", 0.25),
                        Map.of("id", "s2", "content", "S2", "answer", false, "points", 0.25),
                        Map.of("id", "s3", "content", "S3", "answer", true, "points", 0.25),
                        Map.of("id", "s4", "content", "S4", "answer", false, "points", 0.25)));
    }

    private static Map<String, Object> matchingBody(String verLabel, Map<String, String> expectedPairs) {
        List<Map<String, Object>> pairs = List.of(
                Map.of("leftId", "l1", "rightId", expectedPairs.get("l1"), "points", 0.33),
                Map.of("leftId", "l2", "rightId", expectedPairs.get("l2"), "points", 0.33),
                Map.of("leftId", "l3", "rightId", expectedPairs.get("l3"), "points", 0.34));
        return Map.of(
                "type", "MATCHING",
                "reuseRight", false,
                "left", List.of(
                        Map.of("id", "l1", "content", "Trái " + verLabel + "1"),
                        Map.of("id", "l2", "content", "Trái " + verLabel + "2"),
                        Map.of("id", "l3", "content", "Trái " + verLabel + "3")),
                "right", List.of(
                        Map.of("id", "r1", "content", "Phải " + verLabel + "1"),
                        Map.of("id", "r2", "content", "Phải " + verLabel + "2"),
                        Map.of("id", "r3", "content", "Phải " + verLabel + "3")),
                "pairs", pairs);
    }

    private static Map<String, Object> scBody() {
        return Map.of(
                "type", "SINGLE_CHOICE",
                "options", List.of(
                        Map.of("id", "a", "content", "A", "correct", true),
                        Map.of("id", "b", "content", "B", "correct", false),
                        Map.of("id", "c", "content", "C", "correct", false),
                        Map.of("id", "d", "content", "D", "correct", false)));
    }

    private UUID publishTsaSetExam(UUID subjectId) throws Exception {
        UUID examId = UUID.randomUUID();
        createdExamIds.add(examId);
        UUID kindItemId = ensureTsaKindId();
        String partsJson = """
                [{"id":"p1","order":1,"name":"Phần 1","questionCount":3,"questionCountOnPaper":3,"questionCountRequired":3,"maxPoints":3.00,
                  "participation":{"mode":"ALL","choose":null},
                  "sections":[{"id":"sec1","subjectCode":"%s","questionCount":3,
                    "blocks":[{"id":"b1","name":"Set","questionType":"QUESTION_SET","questionCount":3,"setCount":1,"setSize":3,"requiredPointsPerQuestion":1}]}],
                  "options":[]}]
                """.formatted(subjectCode(subjectId));

        jdbc.update(
                "INSERT INTO exam.exam (id, code, code_normalized, name, kind_item_id, scope, timing, duration_minutes, question_count, max_score, has_unpublished_changes) "
                        + "VALUES (?, ?, ?, 'TSA Version Pin Exam', ?, 'FULL', 'SHARED', 60, 3, 3.00, true)",
                examId, examId.toString(), examId.toString(), kindItemId);
        jdbc.update(
                "INSERT INTO exam.exam_structure (exam_id, parts, structure_hash) VALUES (?, cast(? as jsonb), 'tsa-ver-pin')",
                examId, "{\"parts\":" + partsJson + "}");
        jdbc.update(
                "INSERT INTO exam.exam_block_ref(id, exam_id, block_id, part_id, section_id, subject_item_id) VALUES (?, ?, 'b1', 'p1', 'sec1', ?)",
                UUID.randomUUID(), examId, subjectId);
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

    private UUID ensureTsaKindId() {
        List<UUID> existing = jdbc.queryForList(
                """
                SELECT ci.id FROM catalog.catalog_item ci
                JOIN catalog.catalog_group cg ON cg.id = ci.group_id
                WHERE cg.code_normalized = 'exam' AND ci.code_normalized = 'tsa'
                LIMIT 1
                """,
                UUID.class);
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
                VALUES (?, ?, 'TSA', 'tsa', (SELECT COALESCE(MAX(value),0)+1 FROM catalog.catalog_item WHERE group_id = ?),
                    'Đánh giá tư duy (TSA)', 'Thinking Skills Assessment (TSA)', 9, 1, false, 1, ?)
                """,
                id, examGroup, examGroup, "/" + id + "/");
        createdTsaKindId = id;
        return id;
    }

    private UUID createSubject() {
        UUID id = UUID.randomUUID();
        createdSubjectIds.add(id);
        UUID subjectGroup = jdbc.queryForObject(
                "SELECT group_id FROM catalog.catalog_item WHERE code = 'TOAN' LIMIT 1", UUID.class);
        String code = "TSAVP_" + id.toString().replace("-", "");
        jdbc.update(
                """
                INSERT INTO catalog.catalog_item (id, group_id, code, code_normalized, value,
                    name_vi, name_en, display_order, status, is_system, depth, path)
                VALUES (?, ?, ?, ?, (SELECT COALESCE(MAX(value),0)+1 FROM catalog.catalog_item WHERE group_id=?),
                    'TSA Version Subject', 'TSA Version Subject', 0, 1, false, 1, ?)
                """,
                id, subjectGroup, code, code.toLowerCase(Locale.ROOT), subjectGroup, "/" + id + "/");
        return id;
    }

    private String subjectCode(UUID subjectId) {
        return jdbc.queryForObject("SELECT code FROM catalog.catalog_item WHERE id = ?", String.class, subjectId);
    }

    private UUID createStudent(String label) {
        UUID id = AttemptTestFixtures.createStudentAccount(
                jdbc, label + "-" + UUID.randomUUID().toString().substring(0, 6));
        createdUserIds.add(id);
        return id;
    }

    private Attempt startAndAwaitOpen(UUID userId, UUID entitlementId) throws Exception {
        var prepared = mockMvc.perform(get("/api/v1/me/entitlements/{id}/prepare", entitlementId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner")))
                .andExpect(status().isOk()).andReturn();
        String token = objectMapper.readTree(prepared.getResponse().getContentAsByteArray())
                .path("preparationToken").asText(null);
        MvcResult res = mockMvc.perform(post("/api/v1/me/attempts")
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new StartAttemptRequest(entitlementId, token))))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID attemptId = UUID.fromString(json(res).path("attemptId").asText());
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            Attempt current = attemptRepository.findById(attemptId).orElse(null);
            if (current != null && current.getState() == AttemptState.IN_PROGRESS) {
                return current;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for attempt " + attemptId + " to become IN_PROGRESS");
    }

    private UUID claimSession(UUID userId, UUID attemptId, boolean takeover) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/session", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ClaimSessionRequest(null, takeover))))
                .andExpect(status().isOk())
                .andReturn();
        return UUID.fromString(json(res).path("sessionId").asText());
    }

    private void submitAttempt(
            UUID userId, UUID attemptId, UUID sessionId, List<FinalAnswerChange> finalAnswers) throws Exception {
        mockMvc.perform(post("/api/v1/me/attempts/{attemptId}/submit", attemptId)
                        .with(AttemptTestFixtures.asExamUser(userId, "learner"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .header("X-Attempt-Session", sessionId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SubmitAttemptRequest(finalAnswers))))
                .andExpect(status().isOk());
        drainAllOutbox();
    }

    private Map<UUID, AttemptItem> itemsByQuestionId(UUID attemptId) {
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptId);
        List<AttemptItem> items = new ArrayList<>(attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attemptId));
        Map<UUID, Integer> partOrd = new HashMap<>(parts.size());
        for (AttemptPart part : parts) {
            partOrd.put(part.getId(), part.getOrd());
        }
        items.sort(Comparator
                .comparingInt((AttemptItem i) -> partOrd.getOrDefault(i.getPartId(), Integer.MAX_VALUE))
                .thenComparingInt(AttemptItem::getOrd));
        Map<UUID, AttemptItem> map = new LinkedHashMap<>();
        for (AttemptItem item : items) {
            map.put(item.getQuestionId(), item);
        }
        return map;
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

    private static JsonNode findStateItemByType(JsonNode stateJson, String questionType) {
        for (JsonNode part : stateJson.path("parts")) {
            for (JsonNode item : part.path("items")) {
                if (questionType.equals(item.path("questionType").asText())) {
                    return item;
                }
            }
        }
        throw new AssertionError("Missing state item of type " + questionType);
    }

    private static JsonNode findReviewItem(JsonNode reviewJson, UUID itemId) {
        for (JsonNode item : reviewJson.path("items")) {
            if (itemId.toString().equals(item.path("itemId").asText())) {
                return item;
            }
        }
        throw new AssertionError("Missing review item " + itemId);
    }

    private static void assertMatchingKeys(JsonNode reviewItem, Map<String, String> expected) {
        Map<String, String> actual = new LinkedHashMap<>();
        for (JsonNode keyNode : reviewItem.path("expectedAnswer").path("matchingKeys")) {
            actual.put(keyNode.path("leftId").asText(), keyNode.path("rightId").asText());
        }
        assertThat(actual).containsExactlyInAnyOrderEntriesOf(expected);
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
