package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.identity.spi.Permissions;

class EssayLateAiEndToEndIT extends AbstractRegradeIT {

    @Autowired private AiSecretCipher secretCipher;
    @Autowired private AiTaskWorker worker;

    private FakeAiProvider fakeProvider;
    private UUID bcaExamId;

    @BeforeEach
    void setupAiProvider() throws Exception {
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
        jdbc.update("DELETE FROM shared.outbox_event WHERE topic = 'attempt.essay-pending'");
        bcaExamId = AttemptTestFixtures.dsExamId(jdbc, "DS-BCA-FULL-MINI");
        fakeProvider = new FakeAiProvider();
        AiTaskTestSupport.configureMain(
                jdbc,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-t8-late-ai-1111");
    }

    @AfterEach
    void tearDownAiProvider() {
        if (bcaExamId != null) {
            jdbc.update("UPDATE exam.exam SET ai_essay_draft = false WHERE id = ?", bcaExamId);
        }
        if (fakeProvider != null) {
            fakeProvider.close();
        }
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
        jdbc.update("DELETE FROM shared.outbox_event WHERE topic = 'attempt.essay-pending'");
    }

    @Test
    void lateAiResultAfterFinalizeVisibleOnGradingDetailWithoutMutatingOfficialResult() throws Exception {
        UUID student = createStudent("late-ai-ac17");
        UUID grader = createEligibleGrader("late-ai-g", "Giám khảo AC17", "ac17@thi360.test");

        // Enable AI essay draft on DS-BCA-FULL-MINI via real endpoint
        MvcResult toggleRes = mockMvc.perform(patch("/api/v1/admin/exams/{id}/ai-essay-draft", bcaExamId)
                        .with(asUser(grader, "examAdmin", Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andReturn();
        assertThat(toggleRes.getResponse().getStatus()).isEqualTo(200);

        // Configure AI reply matching BCA essay item rubric (no criteria on default DS BCA essay or dynamic)
        EssaySubmission sub = submitBcaEssay(student, "<p>Bài luận kiểm tra AI về muộn sau khi chốt</p>");

        // Task has been enqueued -> essay_ai_draft is GENERATING
        String draftStateBefore = jdbc.queryForObject(
                "SELECT state FROM attempt.essay_ai_draft WHERE item_id = ?",
                String.class,
                sub.essayItemId());
        assertThat(draftStateBefore).isEqualTo("GENERATING");

        // Prepare AI reply matching the item's actual rubric (if any)
        JsonNode detailBefore = json(getGradingDetail(
                asUser(grader, "grader", Permissions.GRADING_MODIFY), sub.essayItemId()));
        String aiJsonReply = buildMatchingAiReply(detailBefore.path("rubric"));
        fakeProvider.expectKey("sk-t8-late-ai-1111").chatReply(aiJsonReply, "gpt-6.1-terra", 120, 45);

        // Human claims and finalizes while AI task is still GENERATING
        claimAndFinalize(grader, sub.essayItemId(), "8", "Người chấm chốt trước khi AI xong");

        List<Map<String, Object>> revisionsBeforeAi = jdbc.queryForList(
                "SELECT id, revision_no, display_score, raw_score, source_kind FROM attempt.official_grade_revision WHERE attempt_id = ? ORDER BY revision_no ASC",
                sub.attemptId());
        assertThat(revisionsBeforeAi).hasSize(1);

        // Now AI finishes after human finalization
        worker.drainAll();

        // Grading detail shows aiDraft.state = READY and AI points, while activeGrade is FINAL
        JsonNode detailAfter = json(getGradingDetail(
                asUser(grader, "grader", Permissions.GRADING_MODIFY), sub.essayItemId()));
        JsonNode aiDraft = detailAfter.path("aiDraft");
        String actualAiState = aiDraft.isMissingNode() || aiDraft.isNull()
                ? "null"
                : aiDraft.path("state").asText("null");
        assertThat(actualAiState)
                .withFailMessage("expected aiDraft.state READY but was %s", actualAiState)
                .isEqualTo("READY");
        assertThat(new BigDecimal(aiDraft.path("points").asText())).isEqualByComparingTo("6");
        assertThat(detailAfter.path("activeGrade").path("state").asText()).isEqualTo(EssayGradeState.FINAL.name());

        EssayGrade finalGrade = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(sub.essayItemId())
                .orElseThrow();
        assertThat(finalGrade.getAiOutputId()).isNull();
        assertThat(finalGrade.getAiPoints()).isNull();
        assertThat(finalGrade.getMatchesAi()).isNull();

        // Learner result has NO preliminary and displayScore equals finalized score (8)
        JsonNode studentResult = json(getResult(student, sub.attemptId()));
        assertThat(studentResult.path("preliminary").isMissingNode() || studentResult.path("preliminary").isNull())
                .isTrue();
        assertThat(new BigDecimal(studentResult.path("displayScore").asText())).isEqualByComparingTo("8");

        // official_grade_revision unchanged after AI completed
        List<Map<String, Object>> revisionsAfterAi = jdbc.queryForList(
                "SELECT id, revision_no, display_score, raw_score, source_kind FROM attempt.official_grade_revision WHERE attempt_id = ? ORDER BY revision_no ASC",
                sub.attemptId());
        assertThat(revisionsAfterAi).isEqualTo(revisionsBeforeAi);
    }

    private String buildMatchingAiReply(JsonNode rubric) throws Exception {
        var root = objectMapper.createObjectNode();
        var criteria = objectMapper.createArrayNode();
        if (rubric != null && rubric.isArray() && !rubric.isEmpty()) {
            BigDecimal remaining = new BigDecimal("6.00");
            for (int i = 0; i < rubric.size(); i++) {
                JsonNode r = rubric.get(i);
                BigDecimal max = new BigDecimal(r.path("max").asText());
                BigDecimal pts = remaining.min(max);
                remaining = remaining.subtract(pts);
                criteria.add(objectMapper.createObjectNode()
                        .put("id", r.path("id").asText())
                        .put("points", pts)
                        .put("reason", "Nhận xét AI cho tiêu chí " + (i + 1)));
            }
            if (remaining.signum() != 0) {
                throw new IllegalStateException("Rubric total smaller than 6");
            }
        }
        root.set("criteria", criteria);
        root.put("points", new BigDecimal("6.00"));
        root.put("summary", "AI chấm muộn sau khi giáo viên đã chốt điểm.");
        root.put("confidence", "HIGH");
        return objectMapper.writeValueAsString(root);
    }
}
