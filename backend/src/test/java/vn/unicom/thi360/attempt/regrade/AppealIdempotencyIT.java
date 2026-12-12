package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.domain.grading.RegradeSource;

class AppealIdempotencyIT extends AbstractRegradeIT {

    @Test
    void duplicateSubmitWithSameIdempotencyKeyReturnsSameResponseWithoutSecondCaseOrAudit() throws Exception {
        UUID student = createStudent("idem-s");
        UUID grader = createEligibleGrader("idem-g", "Giám khảo Idem", "idem-g@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm kiểm idempotency phúc khảo</p>");
        claimAndFinalize(grader, sub.essayItemId(), "7", "Chấm lần đầu");
        drainAllOutbox();

        String idemKey = "appeal-idem-" + UUID.randomUUID();
        String reason = "Em gửi phúc khảo với khoá idempotency để tránh trùng khi mạng chập chờn";

        MvcResult first = submitAppeal(student, sub.attemptId(), List.of(sub.essayItemId()), reason, idemKey);
        MvcResult second = submitAppeal(student, sub.attemptId(), List.of(sub.essayItemId()), reason, idemKey);

        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        assertThat(second.getResponse().getStatus()).isEqualTo(200);

        JsonNode j1 = json(first);
        JsonNode j2 = json(second);
        assertThat(j2.path("state").asText()).isEqualTo(j1.path("state").asText()).isEqualTo("SUBMITTED");
        assertThat(j2.path("submittedAt").asText()).isEqualTo(j1.path("submittedAt").asText());

        assertThat(regradeCaseRepository.countByAttemptIdAndSource(sub.attemptId(), RegradeSource.APPEAL))
                .isEqualTo(1L);

        drainAllOutbox();
        UUID caseId = regradeCaseRepository.findOpenByAttemptId(sub.attemptId()).orElseThrow().getId();
        Long auditCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = 'attempt' AND action = 'APPEAL_SUBMITTED' AND target_id = ?",
                Long.class,
                caseId.toString());
        assertThat(auditCount).isEqualTo(1L);
    }
}
