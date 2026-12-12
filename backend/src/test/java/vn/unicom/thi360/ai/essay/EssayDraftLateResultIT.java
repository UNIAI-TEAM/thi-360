package vn.unicom.thi360.ai.essay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class EssayDraftLateResultIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private QuestionAssetRepository assetRepository;
    @Autowired private ObjectStorage objectStorage;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private AttemptGradingService attemptGradingService;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private AiTaskWorker worker;

    private EssayDraftTestSupport fixtures;
    private FakeAiProvider fakeProvider;

    @BeforeEach
    void setUp() throws Exception {
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM shared.outbox_event WHERE topic = 'attempt.essay-pending'");
        fixtures = new EssayDraftTestSupport(
                jdbcTemplate, objectMapper, grantService, entitlementPort, assetRepository, objectStorage);
        fakeProvider = new FakeAiProvider();
        fakeProvider
                .expectKey("sk-essay-late-1111")
                .chatReply(
                        """
                        {
                          "criteria": [
                            {"id": "c1", "points": 3, "reason": "AI chấm 3."},
                            {"id": "c2", "points": 3, "reason": "AI chấm 3."}
                          ],
                          "points": 6,
                          "summary": "AI chấm muộn sau khi chốt.",
                          "confidence": "HIGH"
                        }
                        """,
                        "gpt-6.1-terra",
                        110,
                        40);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-late-1111");
    }

    @AfterEach
    void tearDown() {
        if (fakeProvider != null) {
            fakeProvider.close();
        }
        fixtures.cleanup();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM shared.outbox_event WHERE topic = 'attempt.essay-pending'");
    }

    @Test
    void aiCompletingAfterHumanFinalizePublishesDraftWithoutMutatingFinalGradeAttemptOrOfficialRevision()
            throws Exception {
        UUID student = fixtures.createStudent("essay-late");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-LATE",
                "<p>Viết bài phân tích.</p>",
                "Chấm theo hai tiêu chí.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "5"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Diễn đạt", "5")),
                null,
                null,
                List.of());

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID itemId = fixtures.insertEssayItem(
                attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm học viên.</p>", 4);

        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM attempt.essay_ai_draft WHERE item_id = ?", String.class, itemId))
                .isEqualTo("GENERATING");

        // Human grader claims and finalizes at 8.5 points WHILE AI task is still pending/running
        MvcResult claimRes = mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/claim", itemId)
                        .with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andReturn();
        long draftVersion = objectMapper.readTree(claimRes.getResponse().getContentAsString()).path("version").asLong();

        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/finalize", itemId)
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedVersion": %d,
                                  "points": 8.5,
                                  "criteria": [{"id":"c1","points":4.5},{"id":"c2","points":4}],
                                  "comment": "Giáo viên chấm 8.5"
                                }
                                """.formatted(draftVersion)))
                .andExpect(status().isOk());

        // Snapshot every column of essay_grade, attempt_item, attempt, and official_grade_revision BEFORE worker finishes
        Map<String, Object> gradeBefore = jdbcTemplate.queryForMap(
                "SELECT * FROM attempt.essay_grade WHERE attempt_item_id = ? AND superseded_by IS NULL", itemId);
        Map<String, Object> itemBefore = jdbcTemplate.queryForMap(
                "SELECT outcome, earned_points, grading_detail::text AS detail_txt FROM attempt.attempt_item WHERE id = ?",
                itemId);
        Map<String, Object> attemptBefore = jdbcTemplate.queryForMap(
                "SELECT state, raw_score, display_score, graded_at, version FROM attempt.attempt WHERE id = ?",
                attempt.attemptId());
        List<Map<String, Object>> revisionsBefore = jdbcTemplate.queryForList(
                "SELECT id, revision_no, raw_score, display_score, source_kind FROM attempt.official_grade_revision WHERE attempt_id = ? ORDER BY revision_no",
                attempt.attemptId());

        assertThat(gradeBefore.get("state")).isEqualTo("FINAL");
        assertThat(attemptBefore.get("state")).isEqualTo("SCORED");
        assertThat(revisionsBefore).hasSize(1);

        // Real worker completes the AI task AFTER human finalize
        worker.drainAll();

        Map<String, Object> draftAfter = jdbcTemplate.queryForMap(
                "SELECT state, output_id, published_at, draft::text AS draft_txt FROM attempt.essay_ai_draft WHERE item_id = ?",
                itemId);
        String actualState = (String) draftAfter.get("state");
        assertThat(actualState)
                .withFailMessage("expected essay_ai_draft READY after finalize but was %s", actualState)
                .isEqualTo("READY");
        assertThat(draftAfter.get("output_id")).isNotNull();
        assertThat(draftAfter.get("published_at")).isNotNull();
        JsonNode draftJson = objectMapper.readTree((String) draftAfter.get("draft_txt"));
        assertThat(draftJson.path("points").decimalValue()).isEqualByComparingTo("6");

        // Compare every column of essay_grade, attempt_item, attempt, and official_grade_revision AFTER worker finishes
        Map<String, Object> gradeAfter = jdbcTemplate.queryForMap(
                "SELECT * FROM attempt.essay_grade WHERE attempt_item_id = ? AND superseded_by IS NULL", itemId);
        Map<String, Object> itemAfter = jdbcTemplate.queryForMap(
                "SELECT outcome, earned_points, grading_detail::text AS detail_txt FROM attempt.attempt_item WHERE id = ?",
                itemId);
        Map<String, Object> attemptAfter = jdbcTemplate.queryForMap(
                "SELECT state, raw_score, display_score, graded_at, version FROM attempt.attempt WHERE id = ?",
                attempt.attemptId());
        List<Map<String, Object>> revisionsAfter = jdbcTemplate.queryForList(
                "SELECT id, revision_no, raw_score, display_score, source_kind FROM attempt.official_grade_revision WHERE attempt_id = ? ORDER BY revision_no",
                attempt.attemptId());

        assertThat(gradeAfter).isEqualTo(gradeBefore);
        assertThat(itemAfter).isEqualTo(itemBefore);
        assertThat(attemptAfter).isEqualTo(attemptBefore);
        assertThat(revisionsAfter).isEqualTo(revisionsBefore);
    }
}
