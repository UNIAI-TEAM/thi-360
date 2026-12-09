package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.mobilecontract.MobileFixtureCertifier;
import vn.unicom.thi360.shared.security.TestSecurity;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.support.LegacyShapeDatabase;
import vn.unicom.thi360.support.intake.spi.SupportReferenceSource;

/**
 * AC-1 (spec AC-73, AC-53): full state x endpoint x owner/stranger matrix on legacy attempts
 * seeded BEFORE migration with {@code attempt.result_view = 'SCORE'} and
 * {@code commerce.entitlement_grant.result_view = 'SCORE'}.
 */
public class ResultViewRemovalMatrixIT extends AbstractIntegrationTest {

    public static final class Fixtures {
        public static final Set<String> SET = Set.of(
                "api/attempts-review-200-legacy-score-scored.json",
                "api/attempts-review-200-legacy-score-pending-review.json",
                "api/attempts-review-200-legacy-score-regrading.json");

        private Fixtures() {}
    }

    private static final UUID OWNER_ID = UUID.fromString("01960000-0001-7000-8000-000000000001");
    private static final UUID STRANGER_ID = UUID.fromString("01960000-0001-7000-8000-000000000002");
    private static final UUID EXAM_ID = UUID.fromString("01960000-0001-7000-8000-000000000010");
    private static final UUID ENTITLEMENT_ID = UUID.fromString("01960000-0001-7000-8000-000000000020");
    private static final UUID GRANT_ID = UUID.fromString("01960000-0001-7000-8000-000000000021");

    private static final UUID ATTEMPT_SCORED = UUID.fromString("01960000-0001-7000-8000-000000000101");
    private static final UUID ATTEMPT_PENDING_FIRST = UUID.fromString("01960000-0001-7000-8000-000000000102");
    private static final UUID ATTEMPT_PENDING_REGRADING = UUID.fromString("01960000-0001-7000-8000-000000000103");
    private static final UUID ATTEMPT_IN_PROGRESS = UUID.fromString("01960000-0001-7000-8000-000000000104");
    private static final UUID LEGACY_SCORE_REVISION_ID = UUID.fromString("01960000-0001-7000-8000-000000000150");
    private static final UUID LEGACY_TICKET_ID = UUID.fromString("01960000-0001-7000-8000-000000000160");
    private static final UUID LEGACY_QUEUE_ID = UUID.fromString("01960000-0001-7000-8000-000000000161");

    private static final UUID MCQ_Q_ID = UUID.fromString("01960000-0001-7000-8000-000000000201");
    private static final UUID ESSAY_GRADED_Q_ID = UUID.fromString("01960000-0001-7000-8000-000000000202");
    private static final UUID ESSAY_PENDING_Q_ID = UUID.fromString("01960000-0001-7000-8000-000000000203");
    private static final UUID OUT_OF_SCOPE_Q_ID = UUID.fromString("01960000-0001-7000-8000-000000000204");

    private static final UUID MCQ_SOL_ASSET_ID = UUID.fromString("01960000-0001-7000-8000-000000000301");
    private static final UUID ESSAY_GRADED_SOL_ASSET_ID = UUID.fromString("01960000-0001-7000-8000-000000000302");
    private static final UUID ESSAY_PENDING_SOL_ASSET_ID = UUID.fromString("01960000-0001-7000-8000-000000000303");
    private static final UUID OUT_OF_SCOPE_SOL_ASSET_ID = UUID.fromString("01960000-0001-7000-8000-000000000304");

    private static final String MCQ_SOL_KEY = "questions/r13-mcq-sol.png";
    private static final String ESSAY_GRADED_SOL_KEY = "questions/r13-essay-graded-sol.png";
    private static final String ESSAY_PENDING_SOL_KEY = "questions/r13-essay-pending-sol.png";
    private static final String OUT_OF_SCOPE_SOL_KEY = "questions/r13-out-of-scope-sol.png";

    private static final byte[] MCQ_BYTES = "R13-MCQ-SOLUTION-PNG".getBytes(StandardCharsets.UTF_8);
    private static final byte[] ESSAY_GRADED_BYTES = "R13-ESSAY-GRADED-SOLUTION-PNG".getBytes(StandardCharsets.UTF_8);
    private static final byte[] ESSAY_PENDING_BYTES = "R13-ESSAY-PENDING-SOLUTION-PNG".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OUT_OF_SCOPE_BYTES = "R13-OUT-OF-SCOPE-SOLUTION-PNG".getBytes(StandardCharsets.UTF_8);

    private static final String DB_URL = LegacyShapeDatabase.createAndSeed(
            POSTGRES, "r13_matrix_legacy", ResultViewRemovalMatrixIT::seedLegacyData);

    @DynamicPropertySource
    static void pointToLegacyDb(DynamicPropertyRegistry registry) {
        LegacyShapeDatabase.pointAt(registry, DB_URL);
    }

    @Autowired private ObjectMapper objectMapper;
    @Autowired private ObjectStorage objectStorage;
    @Autowired private JdbcTemplate jdbc;
    @Autowired @Qualifier("examResultReferenceSource") private SupportReferenceSource resultReferences;
    @Autowired @Qualifier("examAttemptReferenceSource") private SupportReferenceSource attemptReferences;

    @BeforeEach
    void loadAssetsIntoMemoryStorage() {
        objectStorage.put(MCQ_SOL_KEY, MCQ_BYTES, "image/png");
        objectStorage.put(ESSAY_GRADED_SOL_KEY, ESSAY_GRADED_BYTES, "image/png");
        objectStorage.put(ESSAY_PENDING_SOL_KEY, ESSAY_PENDING_BYTES, "image/png");
        objectStorage.put(OUT_OF_SCOPE_SOL_KEY, OUT_OF_SCOPE_BYTES, "image/png");
    }

    private static void seedLegacyData(JdbcTemplate jdbc) {
        LegacyShapeDatabase.insertStudent(jdbc, OWNER_ID, "r13.owner", "R13 Owner");
        LegacyShapeDatabase.insertStudent(jdbc, STRANGER_ID, "r13.stranger", "R13 Stranger");

        insertAsset(jdbc, MCQ_SOL_ASSET_ID, MCQ_SOL_KEY, "r13-mcq-sol.png", MCQ_BYTES);
        insertAsset(jdbc, ESSAY_GRADED_SOL_ASSET_ID, ESSAY_GRADED_SOL_KEY, "r13-essay-graded-sol.png", ESSAY_GRADED_BYTES);
        insertAsset(jdbc, ESSAY_PENDING_SOL_ASSET_ID, ESSAY_PENDING_SOL_KEY, "r13-essay-pending-sol.png", ESSAY_PENDING_BYTES);
        insertAsset(jdbc, OUT_OF_SCOPE_SOL_ASSET_ID, OUT_OF_SCOPE_SOL_KEY, "r13-out-of-scope-sol.png", OUT_OF_SCOPE_BYTES);

        insertMcqQuestion(jdbc, MCQ_Q_ID, "R13-Q-MCQ", MCQ_SOL_ASSET_ID, "Lời giải trắc nghiệm");
        insertEssayQuestion(jdbc, ESSAY_GRADED_Q_ID, "R13-Q-ESSAY-G", ESSAY_GRADED_SOL_ASSET_ID, "Lời giải tự luận đã chấm");
        insertEssayQuestion(jdbc, ESSAY_PENDING_Q_ID, "R13-Q-ESSAY-P", ESSAY_PENDING_SOL_ASSET_ID, "Lời giải tự luận chờ chấm");
        insertMcqQuestion(jdbc, OUT_OF_SCOPE_Q_ID, "R13-Q-OUT", OUT_OF_SCOPE_SOL_ASSET_ID, "Lời giải ngoài tổ hợp");

        UUID orderId = UUID.fromString("01960000-0001-7000-8000-000000000030");
        jdbc.update(
                """
                INSERT INTO commerce.purchase_order
                    (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                     product_code, product_name, list_price_vnd, promotion_discount_vnd, voucher_discount_vnd,
                     discount_applied, amount_due_vnd, attempts_granted, benefits, result_view,
                     payment_method, state, paid_at, fulfilled_at, created_at, updated_at, version)
                VALUES (?, 'R13-ORD-01', ?, 'r13.owner', 'R13 Owner', 'EXAM', ?, 1,
                        'R13-EXAM-01', 'R13 Legacy Score Exam', 0, 0, 0,
                        'NONE', 0, 10, '{"aiExplanation":true,"practice":true}'::jsonb, 'SCORE',
                        'FREE', 'FULFILLED', now(), now(), now(), now(), 0)
                """,
                orderId, OWNER_ID, EXAM_ID);

        jdbc.update(
                """
                INSERT INTO commerce.entitlement (id, user_id, exam_id, source, attempts_total, attempts_used)
                VALUES (?, ?, ?, 'PURCHASE', 10, 4)
                """,
                ENTITLEMENT_ID, OWNER_ID, EXAM_ID);
        jdbc.update(
                """
                INSERT INTO commerce.entitlement_grant
                    (id, entitlement_id, kind, order_id, order_code, exam_id, attempts, attempts_used,
                     benefits, result_view, exam_version_no, granted_at, granted_by)
                VALUES (?, ?, 'PURCHASE', ?, 'R13-ORD-01', ?, 10, 4,
                        '{"aiExplanation":true,"practice":true}'::jsonb, 'SCORE', 1, now(), 'legacy-seed')
                """,
                GRANT_ID, ENTITLEMENT_ID, orderId, EXAM_ID);

        // 1. SCORED legacy attempt (result_view = 'SCORE')
        seedAttempt(jdbc, ATTEMPT_SCORED, "SCORED", false, true);
        UUID pScored = insertPart(jdbc, ATTEMPT_SCORED, "P1", "Phần 1", 0, "CLOSED");
        insertItem(jdbc, ATTEMPT_SCORED, pScored, MCQ_Q_ID, "SINGLE_CHOICE", 0, true, "CORRECT", "1.0",
                "{\"type\":\"SINGLE_CHOICE\",\"optionId\":\"A\"}", "{\"itemType\":\"SINGLE_CHOICE\",\"selectedOptionId\":\"A\"}");
        insertItem(jdbc, ATTEMPT_SCORED, pScored, ESSAY_GRADED_Q_ID, "ESSAY", 1, true, "CORRECT", "2.0",
                "{\"type\":\"ESSAY\",\"html\":\"<p>Bài làm tốt</p>\",\"wordCount\":3}",
                "{\"blankEssay\":false,\"wordCount\":3,\"comment\":\"Nhận xét tự luận đã chấm\"}");
        insertItem(jdbc, ATTEMPT_SCORED, pScored, OUT_OF_SCOPE_Q_ID, "SINGLE_CHOICE", 2, false, "BLANK", "0.0",
                null, null);

        // 2. PENDING_REVIEW first-time (regrading = false)
        seedAttempt(jdbc, ATTEMPT_PENDING_FIRST, "PENDING_REVIEW", false, false);
        UUID pPending = insertPart(jdbc, ATTEMPT_PENDING_FIRST, "P1", "Phần 1", 0, "CLOSED");
        insertItem(jdbc, ATTEMPT_PENDING_FIRST, pPending, MCQ_Q_ID, "SINGLE_CHOICE", 0, true, "CORRECT", "1.0",
                "{\"type\":\"SINGLE_CHOICE\",\"optionId\":\"A\"}", "{\"itemType\":\"SINGLE_CHOICE\",\"selectedOptionId\":\"A\"}");
        insertItem(jdbc, ATTEMPT_PENDING_FIRST, pPending, ESSAY_PENDING_Q_ID, "ESSAY", 1, true, "PENDING_REVIEW", null,
                "{\"type\":\"ESSAY\",\"html\":\"<p>Chờ chấm lần đầu</p>\",\"wordCount\":4}", null);
        insertItem(jdbc, ATTEMPT_PENDING_FIRST, pPending, OUT_OF_SCOPE_Q_ID, "SINGLE_CHOICE", 2, false, "BLANK", "0.0",
                null, null);

        // 3. PENDING_REVIEW during regrading (regrading = true): 1 graded essay + 1 reopened pending essay
        seedAttempt(jdbc, ATTEMPT_PENDING_REGRADING, "PENDING_REVIEW", true, false);
        UUID pRegrade = insertPart(jdbc, ATTEMPT_PENDING_REGRADING, "P1", "Phần 1", 0, "CLOSED");
        insertItem(jdbc, ATTEMPT_PENDING_REGRADING, pRegrade, MCQ_Q_ID, "SINGLE_CHOICE", 0, true, "CORRECT", "1.0",
                "{\"type\":\"SINGLE_CHOICE\",\"optionId\":\"A\"}", "{\"itemType\":\"SINGLE_CHOICE\",\"selectedOptionId\":\"A\"}");
        insertItem(jdbc, ATTEMPT_PENDING_REGRADING, pRegrade, ESSAY_GRADED_Q_ID, "ESSAY", 1, true, "CORRECT", "2.0",
                "{\"type\":\"ESSAY\",\"html\":\"<p>Tự luận đã chấm</p>\",\"wordCount\":4}",
                "{\"blankEssay\":false,\"wordCount\":4,\"comment\":\"Nhận xét giữ lại khi chấm lại\"}");
        insertItem(jdbc, ATTEMPT_PENDING_REGRADING, pRegrade, ESSAY_PENDING_Q_ID, "ESSAY", 2, true, "PENDING_REVIEW", null,
                "{\"type\":\"ESSAY\",\"html\":\"<p>Tự luận vừa mở lại</p>\",\"wordCount\":4}", null);
        insertItem(jdbc, ATTEMPT_PENDING_REGRADING, pRegrade, OUT_OF_SCOPE_Q_ID, "SINGLE_CHOICE", 3, false, "BLANK", "0.0",
                null, null);

        // 4. IN_PROGRESS
        seedAttempt(jdbc, ATTEMPT_IN_PROGRESS, "IN_PROGRESS", false, false);
        UUID pActive = insertPart(jdbc, ATTEMPT_IN_PROGRESS, "P1", "Phần 1", 0, "OPEN");
        insertItem(jdbc, ATTEMPT_IN_PROGRESS, pActive, MCQ_Q_ID, "SINGLE_CHOICE", 0, true, null, null, null, null);

        // 5. Legacy official_grade_revision + RESULT support ticket created BEFORE migration (AC-3 / AC75b)
        jdbc.update(
                """
                INSERT INTO attempt.official_grade_revision
                    (id, attempt_id, revision_no, previous_id, attempt_version, initial_issuance,
                     source_kind, effective_at, exam_id, exam_version_no, exam_kind_code, scope,
                     grant_id, scoring_method, raw_score, display_score, raw_max, scale_max, end_reason)
                VALUES (?, ?, 1, NULL, 1, true,
                        'AUTOMATIC', now(), ?, 1, 'HSA', 'FULL',
                        ?, 'RAW', 3.00, 3.00, 10.00, 10.00, 'SUBMITTED')
                """,
                LEGACY_SCORE_REVISION_ID, ATTEMPT_SCORED, EXAM_ID, GRANT_ID);
        jdbc.update(
                """
                INSERT INTO support.ticket
                    (id, owner_id, request_key, fingerprint, queue_id, category, channel,
                     source_id, state, version, received_at)
                VALUES (?, ?, 'legacy-r13-req', decode('01020304', 'hex'), ?, 'RESULT', 'WEB',
                        ?, 'NEW', 0, now())
                """,
                LEGACY_TICKET_ID, OWNER_ID, LEGACY_QUEUE_ID, LEGACY_SCORE_REVISION_ID);
        jdbc.update(
                """
                INSERT INTO support.message
                    (id, ticket_id, author_id, kind, message_key, fingerprint, body, hidden, received_at)
                VALUES (?, ?, ?, 'INITIAL', 'legacy-r13-msg', decode('01020304', 'hex'),
                        'Phiếu hỗ trợ tạo trước migration', false, now())
                """,
                UUID.randomUUID(), LEGACY_TICKET_ID, OWNER_ID);
    }

    private static void insertAsset(JdbcTemplate jdbc, UUID id, String objectKey, String fileName, byte[] bytes) {
        jdbc.update(
                """
                INSERT INTO questionbank.question_asset
                    (id, kind, object_key, file_name, mime, size, sha256, width, height)
                VALUES (?, 'IMAGE', ?, ?, 'image/png', ?, ?, 100, 100)
                """,
                id, objectKey, fileName, bytes.length, sha256(bytes));
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void insertMcqQuestion(
            JdbcTemplate jdbc, UUID qId, String code, UUID solAssetId, String solText) {
        jdbc.update(
                """
                INSERT INTO questionbank.question
                    (id, code, type, status, points, current_version_no, working_version_no, has_solution)
                VALUES (?, ?, 'SINGLE_CHOICE', 'READY', 1, 1, 1, true)
                """,
                qId, code);
        String snap = """
                {
                  "content": "<p>Câu hỏi %s</p>",
                  "body": {
                    "options": [
                      {"id": "A", "content": "<p>Đáp án A</p>", "correct": true},
                      {"id": "B", "content": "<p>Đáp án B</p>", "correct": false}
                    ]
                  },
                  "solution": "<p>%s <img data-asset-id=\\"%s\\"></p>"
                }
                """.formatted(code, solText, solAssetId);
        jdbc.update(
                "INSERT INTO questionbank.question_version (question_id, version_no, snapshot) VALUES (?, 1, ?::jsonb)",
                qId, snap);
    }

    private static void insertEssayQuestion(
            JdbcTemplate jdbc, UUID qId, String code, UUID solAssetId, String solText) {
        jdbc.update(
                """
                INSERT INTO questionbank.question
                    (id, code, type, status, points, current_version_no, working_version_no, has_solution)
                VALUES (?, ?, 'ESSAY', 'READY', 2, 1, 1, true)
                """,
                qId, code);
        String snap = """
                {
                  "content": "<p>Tự luận %s</p>",
                  "body": {"wordLimit": 500},
                  "solution": "<p>%s <img data-asset-id=\\"%s\\"></p>"
                }
                """.formatted(code, solText, solAssetId);
        jdbc.update(
                "INSERT INTO questionbank.question_version (question_id, version_no, snapshot) VALUES (?, 1, ?::jsonb)",
                qId, snap);
    }

    private static void seedAttempt(
            JdbcTemplate jdbc, UUID attemptId, String state, boolean regrading, boolean scored) {
        String resultJson = scored
                ? "{\"practiceScoring\":\"RAW\",\"scaleMax\":10,\"finalScore\":3}"
                : null;
        jdbc.update(
                """
                INSERT INTO attempt.attempt
                    (id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name,
                     exam_kind_code, scope, timing, navigation_mode, seed, generation_token,
                     state, regrading, result_view, practice_scoring, max_score,
                     raw_score, display_score, result, started_at, finished_at, graded_at)
                VALUES (?, ?, ?, 1, ?, ?, 'R13 Legacy Score Exam',
                        'HSA', 'FULL', 'SHARED', 'SEQUENTIAL', 1, gen_random_uuid(),
                        ?, ?, 'SCORE', 'RAW', 10,
                        ?, ?, ?::jsonb, now() - interval '30 minutes',
                        CASE WHEN ? = 'IN_PROGRESS' THEN NULL ELSE now() - interval '5 minutes' END,
                        CASE WHEN ? THEN now() ELSE NULL END)
                """,
                attemptId, OWNER_ID, EXAM_ID, ENTITLEMENT_ID, GRANT_ID,
                state, regrading,
                scored ? 3 : null, scored ? 3 : null, resultJson, state, scored);
        jdbc.update(
                """
                INSERT INTO commerce.entitlement_usage (id, grant_id, attempt_id, state)
                VALUES (?, ?, ?, 'USED')
                """,
                UUID.randomUUID(), GRANT_ID, attemptId);
    }

    private static UUID insertPart(
            JdbcTemplate jdbc, UUID attemptId, String code, String name, int ord, String state) {
        UUID partId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO attempt.attempt_part (id, attempt_id, part_code, part_name, ord, state, seed, max_points)
                VALUES (?, ?, ?, ?, ?, ?, 1, 10)
                """,
                partId, attemptId, code, name, ord, state);
        return partId;
    }

    private static void insertItem(
            JdbcTemplate jdbc,
            UUID attemptId,
            UUID partId,
            UUID questionId,
            String questionType,
            int ord,
            boolean inScope,
            String outcome,
            String earnedPoints,
            String answerJson,
            String gradingDetailJson) {
        jdbc.update(
                """
                INSERT INTO attempt.attempt_item
                    (id, attempt_id, part_id, section_id, block_id, ord, display_no, unit_count,
                     question_id, question_version_no, question_type, points_max, in_scope,
                     outcome, earned_points, answer, grading_detail)
                VALUES (?, ?, ?, 'sec-1', 'blk-1', ?, ?, 1,
                        ?, 1, ?, 2, ?,
                        ?, ?::numeric, ?::jsonb, ?::jsonb)
                """,
                UUID.randomUUID(), attemptId, partId, ord, ord + 1,
                questionId, questionType, inScope,
                outcome, earnedPoints, answerJson, gradingDetailJson);
    }

    private RequestPostProcessor asStudentUser(UUID userId, String username) {
        return testSecuritySupport.apply(new TestSecurity.SimulatedPrincipal(
                userId, username, "STUDENT", false, List.of()));
    }

    @Test
    void legacyScoreScoredAttemptAllowsSolutionAssetDownload() throws Exception {
        MvcResult mcqAsset = downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_SCORED, MCQ_SOL_ASSET_ID);
        assertThat(mcqAsset.getResponse().getStatus()).isEqualTo(200);
        assertThat(mcqAsset.getResponse().getContentAsByteArray()).isEqualTo(MCQ_BYTES);

        MvcResult essayAsset = downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_SCORED, ESSAY_GRADED_SOL_ASSET_ID);
        assertThat(essayAsset.getResponse().getStatus()).isEqualTo(200);
        assertThat(essayAsset.getResponse().getContentAsByteArray()).isEqualTo(ESSAY_GRADED_BYTES);

        assertThat(downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_SCORED, OUT_OF_SCOPE_SOL_ASSET_ID)
                .getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void legacyScoreScoredAttemptAllowsResultReviewAndInScopeSolutionAssets() throws Exception {
        MvcResult resultRes = mockMvc.perform(get("/api/v1/me/attempts/{id}/result", ATTEMPT_SCORED)
                        .with(asStudentUser(OWNER_ID, "r13.owner")))
                .andReturn();
        assertThat(resultRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode resultJson = objectMapper.readTree(resultRes.getResponse().getContentAsString());
        assertThat(resultJson.path("reviewAvailable").asBoolean()).isTrue();
        assertThat(resultJson.has("resultView")).isFalse();

        MvcResult reviewRes = mockMvc.perform(get("/api/v1/me/attempts/{id}/review", ATTEMPT_SCORED)
                        .with(asStudentUser(OWNER_ID, "r13.owner")))
                .andReturn();
        assertThat(reviewRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode reviewJson = objectMapper.readTree(reviewRes.getResponse().getContentAsString());
        assertThat(reviewJson.has("resultView")).isFalse();
        assertThat(reviewJson.path("items").size()).isEqualTo(2);
        List<String> solutions = new ArrayList<>();
        String essayComment = null;
        for (JsonNode item : reviewJson.path("items")) {
            solutions.add(item.path("solution").asText(""));
            if ("ESSAY".equals(item.path("questionType").asText())) {
                essayComment = item.path("essayFeedback").path("comment").asText(null);
            }
        }
        assertThat(solutions).allMatch(s -> s.contains("/solution-assets/"));
        assertThat(essayComment).isEqualTo("Nhận xét tự luận đã chấm");

        MvcResult mcqAsset = downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_SCORED, MCQ_SOL_ASSET_ID);
        assertThat(mcqAsset.getResponse().getStatus()).isEqualTo(200);
        assertThat(mcqAsset.getResponse().getContentAsByteArray()).isEqualTo(MCQ_BYTES);

        MvcResult essayAsset = downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_SCORED, ESSAY_GRADED_SOL_ASSET_ID);
        assertThat(essayAsset.getResponse().getStatus()).isEqualTo(200);
        assertThat(essayAsset.getResponse().getContentAsByteArray()).isEqualTo(ESSAY_GRADED_BYTES);

        assertThat(downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_SCORED, OUT_OF_SCOPE_SOL_ASSET_ID)
                .getResponse().getStatus()).isEqualTo(404);

        assertStrangerGets404OnAllThree(ATTEMPT_SCORED, MCQ_SOL_ASSET_ID);
    }

    @Test
    void legacyScorePendingReviewFirstTimeServesOnlyGradedItemsAndTheirSolutionAssets() throws Exception {
        MvcResult resultRes = mockMvc.perform(get("/api/v1/me/attempts/{id}/result", ATTEMPT_PENDING_FIRST)
                        .with(asStudentUser(OWNER_ID, "r13.owner")))
                .andReturn();
        assertThat(resultRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode resultJson = objectMapper.readTree(resultRes.getResponse().getContentAsString());
        assertThat(resultJson.path("reviewAvailable").asBoolean()).isTrue();
        assertThat(resultJson.path("displayScore").isMissingNode() || resultJson.path("displayScore").isNull()).isTrue();
        assertThat(resultJson.has("resultView")).isFalse();

        MvcResult reviewRes = mockMvc.perform(get("/api/v1/me/attempts/{id}/review", ATTEMPT_PENDING_FIRST)
                        .with(asStudentUser(OWNER_ID, "r13.owner")))
                .andReturn();
        assertThat(reviewRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode reviewJson = objectMapper.readTree(reviewRes.getResponse().getContentAsString());
        assertThat(reviewJson.path("items").size()).isEqualTo(1);
        assertThat(reviewJson.path("items").get(0).path("questionType").asText()).isEqualTo("SINGLE_CHOICE");
        assertThat(reviewJson.path("items").get(0).path("solution").asText()).contains("/solution-assets/");

        MvcResult mcqAsset = downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_PENDING_FIRST, MCQ_SOL_ASSET_ID);
        assertThat(mcqAsset.getResponse().getStatus()).isEqualTo(200);
        assertThat(mcqAsset.getResponse().getContentAsByteArray()).isEqualTo(MCQ_BYTES);

        assertThat(downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_PENDING_FIRST, ESSAY_PENDING_SOL_ASSET_ID)
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_PENDING_FIRST, OUT_OF_SCOPE_SOL_ASSET_ID)
                .getResponse().getStatus()).isEqualTo(404);

        assertStrangerGets404OnAllThree(ATTEMPT_PENDING_FIRST, MCQ_SOL_ASSET_ID);
    }

    @Test
    void legacyScoreRegradingHidesReopenedEssayAndItsSolutionAssetWhileKeepingGradedOnes() throws Exception {
        MvcResult resultRes = mockMvc.perform(get("/api/v1/me/attempts/{id}/result", ATTEMPT_PENDING_REGRADING)
                        .with(asStudentUser(OWNER_ID, "r13.owner")))
                .andReturn();
        assertThat(resultRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode resultJson = objectMapper.readTree(resultRes.getResponse().getContentAsString());
        assertThat(resultJson.path("reviewAvailable").asBoolean()).isTrue();

        MvcResult reviewRes = mockMvc.perform(get("/api/v1/me/attempts/{id}/review", ATTEMPT_PENDING_REGRADING)
                        .with(asStudentUser(OWNER_ID, "r13.owner")))
                .andReturn();
        assertThat(reviewRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode reviewJson = objectMapper.readTree(reviewRes.getResponse().getContentAsString());
        assertThat(reviewJson.path("items").size()).isEqualTo(2);
        String gradedEssayComment = null;
        for (JsonNode item : reviewJson.path("items")) {
            assertThat(item.path("solution").asText()).contains("/solution-assets/");
            if ("ESSAY".equals(item.path("questionType").asText())) {
                gradedEssayComment = item.path("essayFeedback").path("comment").asText(null);
            }
        }
        assertThat(gradedEssayComment).isEqualTo("Nhận xét giữ lại khi chấm lại");

        assertThat(downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_PENDING_REGRADING, MCQ_SOL_ASSET_ID)
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_PENDING_REGRADING, ESSAY_GRADED_SOL_ASSET_ID)
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_PENDING_REGRADING, ESSAY_PENDING_SOL_ASSET_ID)
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_PENDING_REGRADING, OUT_OF_SCOPE_SOL_ASSET_ID)
                .getResponse().getStatus()).isEqualTo(404);

        assertStrangerGets404OnAllThree(ATTEMPT_PENDING_REGRADING, MCQ_SOL_ASSET_ID);
    }

    @Test
    void inProgressAttemptReturns409OnResultAndReviewAnd404OnSolutionAsset() throws Exception {
        MvcResult resultRes = mockMvc.perform(get("/api/v1/me/attempts/{id}/result", ATTEMPT_IN_PROGRESS)
                        .with(asStudentUser(OWNER_ID, "r13.owner")))
                .andReturn();
        assertThat(resultRes.getResponse().getStatus()).isEqualTo(409);
        assertThat(objectMapper.readTree(resultRes.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("ATTEMPT_NOT_FINISHED");

        MvcResult reviewRes = mockMvc.perform(get("/api/v1/me/attempts/{id}/review", ATTEMPT_IN_PROGRESS)
                        .with(asStudentUser(OWNER_ID, "r13.owner")))
                .andReturn();
        assertThat(reviewRes.getResponse().getStatus()).isEqualTo(409);
        assertThat(objectMapper.readTree(reviewRes.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("REVIEW_NOT_AVAILABLE");

        assertThat(downloadSolutionAsset(OWNER_ID, "r13.owner", ATTEMPT_IN_PROGRESS, MCQ_SOL_ASSET_ID)
                .getResponse().getStatus()).isEqualTo(404);

        assertStrangerGets404OnAllThree(ATTEMPT_IN_PROGRESS, MCQ_SOL_ASSET_ID);
    }

    @Test
    void legacyHistoryReportsReviewAvailableAndOmitsResultView() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/v1/me/attempts")
                        .with(asStudentUser(OWNER_ID, "r13.owner")))
                .andReturn();
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        JsonNode items = objectMapper.readTree(res.getResponse().getContentAsString()).path("items");
        assertThat(items).hasSize(4);
        for (JsonNode item : items) {
            assertThat(item.has("resultView")).isFalse();
            String id = item.path("attemptId").asText();
            boolean expectedReviewable = !id.equals(ATTEMPT_IN_PROGRESS.toString());
            assertThat(item.path("reviewAvailable").asBoolean())
                    .as("reviewAvailable for legacy attempt %s", id)
                    .isEqualTo(expectedReviewable);
        }
    }

    @Test
    void legacyPreMigrationResultTicketAndRevisionRemainAccessible() throws Exception {
        assertThat(attemptReferences.visibleTo(OWNER_ID, ATTEMPT_SCORED)).isTrue();
        assertThat(attemptReferences.visibleTo(STRANGER_ID, ATTEMPT_SCORED)).isFalse();
        assertThat(resultReferences.visibleTo(OWNER_ID, LEGACY_SCORE_REVISION_ID)).isTrue();
        assertThat(resultReferences.visibleTo(STRANGER_ID, LEGACY_SCORE_REVISION_ID)).isFalse();
        assertThat(resultReferences.suggestions(OWNER_ID, 10)).contains(LEGACY_SCORE_REVISION_ID);
        assertThat(resultReferences.suggestions(STRANGER_ID, 10)).doesNotContain(LEGACY_SCORE_REVISION_ID);
        assertThat(resultReferences.deskKey(OWNER_ID, LEGACY_SCORE_REVISION_ID))
                .contains(ATTEMPT_SCORED.toString());

        MvcResult revRes = mockMvc.perform(get("/api/v1/me/attempts/result-revisions/{id}", LEGACY_SCORE_REVISION_ID)
                        .with(asStudentUser(OWNER_ID, "r13.owner")))
                .andReturn();
        assertThat(revRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(objectMapper.readTree(revRes.getResponse().getContentAsString()).path("attemptId").asText())
                .isEqualTo(ATTEMPT_SCORED.toString());
        assertThat(mockMvc.perform(get("/api/v1/me/attempts/result-revisions/{id}", LEGACY_SCORE_REVISION_ID)
                        .with(asStudentUser(STRANGER_ID, "r13.stranger")))
                .andReturn().getResponse().getStatus()).isEqualTo(404);

        var ticketRow = jdbc.queryForMap(
                "SELECT owner_id, category, source_id FROM support.ticket WHERE id = ?", LEGACY_TICKET_ID);
        UUID ticketOwner = (UUID) ticketRow.get("owner_id");
        UUID ticketSourceId = (UUID) ticketRow.get("source_id");
        assertThat(ticketRow.get("category")).isEqualTo("RESULT");
        assertThat(ticketOwner).isEqualTo(OWNER_ID);
        assertThat(ticketSourceId).isEqualTo(LEGACY_SCORE_REVISION_ID);
        assertThat(resultReferences.visibleTo(ticketOwner, ticketSourceId)).isTrue();
        assertThat(resultReferences.deskKey(ticketOwner, ticketSourceId)).contains(ATTEMPT_SCORED.toString());
    }

    @Test
    void legacyScoreReviewFixturesMatchLiveResponses() throws Exception {
        MobileFixtureCertifier certifier = new MobileFixtureCertifier(objectMapper);
        Set<String> dynamicFields = Set.of("partId", "itemId");
        certifier.certify(
                "api/attempts-review-200-legacy-score-scored.json",
                200,
                mockMvc.perform(get("/api/v1/me/attempts/{id}/review", ATTEMPT_SCORED)
                                .with(asStudentUser(OWNER_ID, "r13.owner")))
                        .andReturn(),
                dynamicFields);
        certifier.certify(
                "api/attempts-review-200-legacy-score-pending-review.json",
                200,
                mockMvc.perform(get("/api/v1/me/attempts/{id}/review", ATTEMPT_PENDING_FIRST)
                                .with(asStudentUser(OWNER_ID, "r13.owner")))
                        .andReturn(),
                dynamicFields);
        certifier.certify(
                "api/attempts-review-200-legacy-score-regrading.json",
                200,
                mockMvc.perform(get("/api/v1/me/attempts/{id}/review", ATTEMPT_PENDING_REGRADING)
                                .with(asStudentUser(OWNER_ID, "r13.owner")))
                        .andReturn(),
                dynamicFields);
        certifier.assertCertifiedExactly(Fixtures.SET);
    }

    private MvcResult downloadSolutionAsset(UUID userId, String username, UUID attemptId, UUID assetId)
            throws Exception {
        return mockMvc.perform(get("/api/v1/me/attempts/{id}/solution-assets/{assetId}", attemptId, assetId)
                        .with(asStudentUser(userId, username)))
                .andReturn();
    }

    private void assertStrangerGets404OnAllThree(UUID attemptId, UUID assetId) throws Exception {
        assertThat(mockMvc.perform(get("/api/v1/me/attempts/{id}/result", attemptId)
                        .with(asStudentUser(STRANGER_ID, "r13.stranger")))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mockMvc.perform(get("/api/v1/me/attempts/{id}/review", attemptId)
                        .with(asStudentUser(STRANGER_ID, "r13.stranger")))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(downloadSolutionAsset(STRANGER_ID, "r13.stranger", attemptId, assetId)
                .getResponse().getStatus()).isEqualTo(404);
    }
}
