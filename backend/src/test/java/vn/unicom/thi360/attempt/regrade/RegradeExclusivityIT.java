package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

class RegradeExclusivityIT extends AbstractRegradeIT {

    @Test
    void staffPendingBlocksAppealAndAppealSubmittedBlocksStaff() throws Exception {
        UUID student1 = createStudent("excl-s1");
        UUID student2 = createStudent("excl-s2");
        UUID grader = createEligibleGrader("excl-g", "Giám khảo Độc Quyền", "excl-g@thi360.test");

        // Case 1: Staff PENDING -> student appeal returns 409 REGRADE_ALREADY_OPEN
        EssaySubmission sub1 = submitBcaEssay(student1, "<p>Bài làm độc quyền 1</p>");
        claimAndFinalize(grader, sub1.essayItemId(), "7", "Chấm lần 1");

        MvcResult staffReq = requestStaffRegrade(
                grader, sub1.attemptId(), List.of(sub1.essayItemId()), "Nhân viên xin mở chấm lại");
        assertThat(staffReq.getResponse().getStatus()).isEqualTo(200);

        MvcResult blockedAppeal = submitAppeal(
                student1,
                sub1.attemptId(),
                List.of(sub1.essayItemId()),
                "Em muốn phúc khảo câu tự luận này để xem xét lại",
                "idem-excl-1");
        assertThat(blockedAppeal.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(blockedAppeal).path("code").asText()).isEqualTo("REGRADE_ALREADY_OPEN");

        // Case 2: Appeal SUBMITTED -> staff request returns 409 REGRADE_ALREADY_OPEN
        EssaySubmission sub2 = submitBcaEssay(student2, "<p>Bài làm độc quyền 2</p>");
        claimAndFinalize(grader, sub2.essayItemId(), "6", "Chấm lần 1");

        MvcResult appealRes = submitAppeal(
                student2,
                sub2.attemptId(),
                List.of(sub2.essayItemId()),
                "Em xin phúc khảo câu tự luận vì chưa đồng ý kết quả",
                "idem-excl-2");
        assertThat(appealRes.getResponse().getStatus()).isEqualTo(200);

        MvcResult blockedStaff = requestStaffRegrade(
                grader, sub2.attemptId(), List.of(sub2.essayItemId()), "Nhân viên xin mở chấm lại chồng lên");
        assertThat(blockedStaff.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(blockedStaff).path("code").asText()).isEqualTo("REGRADE_ALREADY_OPEN");
    }
}
