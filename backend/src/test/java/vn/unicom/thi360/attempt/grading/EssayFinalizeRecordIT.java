package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.grading.EssayAiAutoDecision;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.Confidence;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.CriterionDraft;
import vn.unicom.thi360.attempt.domain.grading.GradingRound;
import vn.unicom.thi360.shared.ids.Ids;

class EssayFinalizeRecordIT extends AbstractGradingOpsIT {

    @Test
    void recordsAiDraftMetadataAndFiltersAiQueue() throws Exception {
        UUID student1 = createStudent("finrec-ac9-st1");
        UUID student2 = createStudent("finrec-ac9-st2");
        UUID grader = createEligibleGrader("finrec-ac9-g", "Giám khảo AI", "finrec.ac9@test.local");

        EssaySubmission subReady = submitBcaEssay(student1, "<p>Bài có AI nháp READY</p>");
        EssaySubmission subLow = submitBcaEssay(student2, "<p>Bài có AI nháp LOW</p>");

        UUID outputId = Ids.newId();
        Instant now = mutableClock.instant();
        EssayAiDraftRecord readyRecord = EssayAiDraftRecord.forAutoDecision(
                subReady.essayItemId(), EssayAiAutoDecision.REQUESTED, now);
        readyRecord.markGenerating("rk-ready", now);
        readyRecord.publish(
                new EssayAiDraft(
                        List.of(
                                new CriterionDraft("c1", new BigDecimal("3"), "Tốt"),
                                new CriterionDraft("c2", new BigDecimal("4"), "Rõ ý")),
                        new BigDecimal("7"),
                        "Nhận xét AI",
                        Confidence.HIGH),
                outputId,
                now);
        essayAiDraftRepository.saveAndFlush(readyRecord);

        EssayAiDraftRecord lowRecord = EssayAiDraftRecord.forAutoDecision(
                subLow.essayItemId(), EssayAiAutoDecision.REQUESTED, now);
        lowRecord.markGenerating("rk-low", now);
        lowRecord.publish(
                new EssayAiDraft(List.of(), new BigDecimal("5"), "Không chắc", Confidence.LOW),
                Ids.newId(),
                now);
        essayAiDraftRepository.saveAndFlush(lowRecord);

        // Detail exposes aiDraft from essay_ai_draft
        JsonNode detail = json(performGetDetail(asModifyOnly(grader, "gr"), subReady.essayItemId()));
        assertThat(detail.path("aiDraft").path("state").asText()).isEqualTo("READY");
        assertThat(new BigDecimal(detail.path("aiDraft").path("points").asText())).isEqualByComparingTo("7");
        assertThat(detail.path("aiDraft").path("confidence").asText()).isEqualTo("HIGH");
        assertThat(detail.path("aiDraft").path("summary").asText()).isEqualTo("Nhận xét AI");
        assertThat(detail.path("canRunAi").asBoolean()).isFalse();

        // Queue ai=UNCERTAIN matches LOW only
        JsonNode uncertainList = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items")
                                .param("exam", subReady.examId().toString())
                                .param("ai", "UNCERTAIN")
                                .with(asModifyOnly(grader, "gr")))
                .andReturn());
        assertThat(uncertainList.path("items")).extracting(n -> n.path("itemId").asText())
                .contains(subLow.essayItemId().toString())
                .doesNotContain(subReady.essayItemId().toString());

        // Finalize with modified score 6 (AI was 7) -> matches_ai = false, ai_output_id = outputId
        assertThat(performClaim(asModifyOnly(grader, "gr"), subReady.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);
        MvcResult finRes = performFinalize(
                asModifyOnly(grader, "gr"),
                subReady.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("6"), "Chỉnh điểm"));
        assertThat(finRes.getResponse().getStatus()).isEqualTo(200);

        EssayAssignment assignment = essayAssignmentRepository.findById(subReady.essayItemId()).orElseThrow();
        EssayGrade finalGrade = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(subReady.essayItemId())
                .orElseThrow();
        assertThat(finalGrade.getState()).isEqualTo(EssayGradeState.FINAL);
        assertThat(finalGrade.getRound()).isEqualTo(GradingRound.FIRST);
        assertThat(finalGrade.getSlaStartAt()).isEqualTo(assignment.getSlaStartAt());
        assertThat(finalGrade.getDueAt()).isEqualTo(assignment.getDueAt());
        assertThat(finalGrade.getAiOutputId()).isEqualTo(outputId);
        assertThat(finalGrade.getAiPoints()).isEqualByComparingTo("7");
        assertThat(finalGrade.getMatchesAi()).isFalse();
    }

    @Test
    void finalizeWhileAiRunning() throws Exception {
        UUID student = createStudent("finrec-ac11-st");
        UUID grader = createEligibleGrader("finrec-ac11-g", "Giám khảo Đang Chạy AI", "finrec.ac11@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài chốt khi AI đang chạy</p>");
        Instant now = mutableClock.instant();
        EssayAiDraftRecord generating = EssayAiDraftRecord.forAutoDecision(
                sub.essayItemId(), EssayAiAutoDecision.REQUESTED, now);
        generating.markGenerating("rk-running", now);
        essayAiDraftRepository.saveAndFlush(generating);

        assertThat(performClaim(asModifyOnly(grader, "gr"), sub.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);
        MvcResult finRes = performFinalize(
                asModifyOnly(grader, "gr"),
                sub.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("8.50"), "Chốt trước AI"));
        assertThat(finRes.getResponse().getStatus()).isEqualTo(200);

        EssayAssignment assignment = essayAssignmentRepository.findById(sub.essayItemId()).orElseThrow();
        EssayGrade finalGrade = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(sub.essayItemId())
                .orElseThrow();
        assertThat(finalGrade.getState()).isEqualTo(EssayGradeState.FINAL);
        assertThat(finalGrade.getRound()).isEqualTo(GradingRound.FIRST);
        assertThat(finalGrade.getSlaStartAt()).isEqualTo(assignment.getSlaStartAt());
        assertThat(finalGrade.getDueAt()).isEqualTo(assignment.getDueAt());
        assertThat(finalGrade.getAiOutputId()).isNull();
        assertThat(finalGrade.getAiPoints()).isNull();
        assertThat(finalGrade.getMatchesAi()).isNull();
    }

    @Test
    void immutableColumns() throws Exception {
        UUID student = createStudent("finrec-ac13-st");
        UUID grader = createEligibleGrader("finrec-ac13-g", "Giám khảo Bất Biến", "finrec.ac13@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm cột bất biến FINAL</p>");
        assertThat(performClaim(asModifyOnly(grader, "gr"), sub.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinalize(
                asModifyOnly(grader, "gr"),
                sub.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("9.00"), "Chốt bất biến"))
                .getResponse().getStatus()).isEqualTo(200);

        EssayGrade finalGrade = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(sub.essayItemId())
                .orElseThrow();

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE attempt.essay_grade SET round = 'APPEAL' WHERE id = ?", finalGrade.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE attempt.essay_grade SET ai_points = 5.0000 WHERE id = ?", finalGrade.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE attempt.essay_grade SET matches_ai = true WHERE id = ?", finalGrade.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
