package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter.Kind;

class EssayGradedNotificationIT extends AbstractGradingOpsIT {

    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void finalizingLastEssayRecordsSingleNotificationAndNoEmail() throws Exception {
        UUID student = createStudent("notif-ac12-st");
        UUID grader = createEligibleGrader("notif-ac12-g", "Giám khảo Báo Điểm", "notif.ac12@test.local");

        Integer emailCountBefore = jdbc.queryForObject("SELECT COUNT(*) FROM shared.email_message", Integer.class);
        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm hai câu tự luận</p>");
        AttemptItem essay1 = attemptItemRepository.findById(sub.essayItemId()).orElseThrow();
        UUID essay2Id = addSecondEssayItem(sub.attemptId(), essay1, new BigDecimal("10.00"));

        assertThat(performClaim(asModifyOnly(grader, "grader"), essay1.getId()).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinalize(
                asModifyOnly(grader, "grader"),
                essay1.getId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("10.00"), "Câu 1"))
                .getResponse().getStatus()).isEqualTo(200);

        assertThat(countNotifications(student)).isZero();

        assertThat(performClaim(asModifyOnly(grader, "grader"), essay2Id).getResponse().getStatus())
                .isEqualTo(200);
        assertThat(performFinalize(
                asModifyOnly(grader, "grader"),
                essay2Id,
                new FinalizeEssayRequest(null, null, new BigDecimal("6.50"), "Câu 2"))
                .getResponse().getStatus()).isEqualTo(200);

        int countAfterSecond = countNotifications(student);
        assertThat(countAfterSecond)
                .withFailMessage("expected 1 notification but found %d", countAfterSecond)
                .isEqualTo(1);

        Attempt scored = attemptRepository.findById(sub.attemptId()).orElseThrow();
        assertThat(scored.getState()).isEqualTo(AttemptState.SCORED);
        assertThat(scored.getDisplayScore()).isNotNull();
        assertThat(scored.getMaxScore()).isNotNull();

        String payloadRaw = jdbc.queryForObject(
                "SELECT payload::text FROM attempt.student_notification WHERE user_id = ? AND kind = 'ESSAY_GRADED'",
                String.class,
                student);
        JsonNode payload = objectMapper.readTree(payloadRaw);
        assertThat(payload.path("examName").asText()).isEqualTo(scored.getExamName());
        assertThat(new BigDecimal(payload.path("score").asText())).isEqualByComparingTo(scored.getDisplayScore());
        assertThat(new BigDecimal(payload.path("scaleMax").asText())).isEqualByComparingTo(scored.getMaxScore());

        Integer emailCountAfter = jdbc.queryForObject("SELECT COUNT(*) FROM shared.email_message", Integer.class);
        assertThat(emailCountAfter).isEqualTo(emailCountBefore);

        // Replay after success does not duplicate notification
        MvcResult dupFinalize = performFinalize(
                asModifyOnly(grader, "grader"),
                essay2Id,
                new FinalizeEssayRequest(null, null, new BigDecimal("6.50"), "Chốt lại"));
        assertThat(dupFinalize.getResponse().getStatus()).isEqualTo(409);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> studentNotificationWriter.record(
                student,
                Kind.ESSAY_GRADED,
                "ESSAY_GRADED:" + sub.attemptId(),
                sub.attemptId(),
                Map.of("examName", "Dup")));
        assertThat(countNotifications(student)).isEqualTo(1);
    }

    @Test
    void allBlankEssaysScoredWithoutNotification() throws Exception {
        UUID student = createStudent("notif-blank-st");
        EssaySubmission sub = submitBcaEssay(student, null);

        Attempt reloaded = attemptRepository.findById(sub.attemptId()).orElseThrow();
        assertThat(reloaded.getState()).isEqualTo(AttemptState.SCORED);
        assertThat(countNotifications(student)).isZero();
    }

    @Test
    void notificationFailureRollsBackFinalize() throws Exception {
        UUID student = createStudent("notif-rb-st");
        UUID grader = createEligibleGrader("notif-rb-g", "Giám khảo Lỗi TB", "notif.rb@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm rollback khi ghi thông báo lỗi</p>");
        assertThat(performClaim(asModifyOnly(grader, "grader"), sub.essayItemId()).getResponse().getStatus())
                .isEqualTo(200);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> doThrow(
                        new IllegalStateException("simulated notification failure"))
                .when(studentNotificationWriter)
                .record(any(), any(), any(), any(), any()));

        MvcResult res = performFinalize(
                asModifyOnly(grader, "grader"),
                sub.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("10.00"), "Chốt lỗi"));
        assertThat(res.getResponse().getStatus()).isEqualTo(500);

        EssayGrade grade = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(sub.essayItemId())
                .orElseThrow();
        AttemptItem item = attemptItemRepository.findById(sub.essayItemId()).orElseThrow();
        Attempt attempt = attemptRepository.findById(sub.attemptId()).orElseThrow();
        assertThat(grade.getState()).isEqualTo(EssayGradeState.DRAFT);
        assertThat(item.getOutcome()).isEqualTo(ItemOutcome.PENDING_REVIEW);
        assertThat(attempt.getState()).isEqualTo(AttemptState.PENDING_REVIEW);
        assertThat(countNotifications(student)).isZero();
    }

    private int countNotifications(UUID studentId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE user_id = ? AND kind = 'ESSAY_GRADED'",
                Integer.class,
                studentId);
        return count == null ? 0 : count;
    }
}
