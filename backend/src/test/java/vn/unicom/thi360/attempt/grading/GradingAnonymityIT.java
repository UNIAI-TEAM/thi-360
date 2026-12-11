package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;
import vn.unicom.thi360.attempt.domain.grading.EssayAiAutoDecision;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.Confidence;
import vn.unicom.thi360.shared.ids.Ids;

class GradingAnonymityIT extends AbstractGradingOpsIT {

    @Test
    void queueAndAiDraftDetailNeverLeakLearnerIdentity() throws Exception {
        UUID student = createStudent("anon-t7-st");
        jdbc.update(
                """
                UPDATE identity.user_account
                SET code = ?, username = ?, username_normalized = ?, full_name = ?, email = ?, email_normalized = ?, phone = ?
                WHERE id = ?
                """,
                "SV-ANON-7788",
                "hidden.student.t7",
                "hidden.student.t7",
                "Lê Thị Ẩn Danh",
                "hidden.student.t7@thi360.test",
                "hidden.student.t7@thi360.test",
                "0987654321",
                student);
        UUID graderA = createEligibleGrader("anon-t7-a", "Giám khảo A", "grader.anon.a@test.local");
        UUID manager = createGraderAccount("anon-t7-m", "Quản Lý Ẩn Danh", "mgr.anon@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm ẩn danh có AI nháp</p>");
        assertThat(performAssign(asManageOnly(manager, "mgr"), List.of(sub.essayItemId()), graderA, null)
                .getResponse().getStatus()).isEqualTo(200);

        Instant now = mutableClock.instant();
        EssayAiDraftRecord aiRecord = EssayAiDraftRecord.forAutoDecision(
                sub.essayItemId(), EssayAiAutoDecision.REQUESTED, now);
        aiRecord.markGenerating("rk-anon", now);
        aiRecord.publish(
                new EssayAiDraft(List.of(), new BigDecimal("7.50"), "Bài viết mạch lạc", Confidence.HIGH),
                Ids.newId(),
                now);
        essayAiDraftRepository.saveAndFlush(aiRecord);

        MvcResult listRes = mockMvc.perform(
                        get("/api/v1/admin/grading/items")
                                .param("exam", sub.examId().toString())
                                .with(asManageOnly(manager, "mgr")))
                .andReturn();
        assertThat(listRes.getResponse().getStatus()).isEqualTo(200);
        assertNoStudentLeak(listRes.getResponse().getContentAsString(), student);

        MvcResult detailRes = performGetDetail(asModifyOnly(graderA, "grader.a"), sub.essayItemId());
        assertThat(detailRes.getResponse().getStatus()).isEqualTo(200);
        assertNoStudentLeak(detailRes.getResponse().getContentAsString(), student);
    }

    private static void assertNoStudentLeak(String rawJson, UUID studentId) {
        assertThat(rawJson)
                .doesNotContain(studentId.toString())
                .doesNotContain("SV-ANON-7788")
                .doesNotContain("hidden.student.t7")
                .doesNotContain("Lê Thị Ẩn Danh")
                .doesNotContain("hidden.student.t7@thi360.test")
                .doesNotContain("0987654321");
    }
}
