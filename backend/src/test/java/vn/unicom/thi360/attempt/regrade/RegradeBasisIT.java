package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest.Decision;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;

class RegradeBasisIT extends AbstractRegradeIT {

    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void changedBasisOnSecondItemRejectsEntireApprovalAtomically() throws Exception {
        UUID student = createStudent("basis-s");
        UUID graderA = createEligibleGrader("basis-a", "Giám khảo A", "basis-a@thi360.test");
        UUID graderB = createEligibleGrader("basis-b", "Giám khảo B", "basis-b@thi360.test");
        UUID manager = createManageAccount("basis-m", "Quản lý M", "basis-m@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm câu 41</p>");
        UUID item41 = sub.essayItemId();
        UUID item42 = addSecondEssayItem(sub.attemptId(), item41, 42, "10.00");

        claimAndFinalize(graderA, item41, "7", "Chấm câu 41");
        claimAndFinalize(graderA, item42, "6", "Chấm câu 42");
        assertThat(attemptRepository.findById(sub.attemptId()).orElseThrow().getState())
                .isEqualTo(AttemptState.SCORED);

        MvcResult reqRes = requestStaffRegrade(
                graderA,
                sub.attemptId(),
                List.of(item41, item42),
                "Yêu cầu mở chấm lại cả câu 41 và câu 42");
        assertThat(reqRes.getResponse().getStatus()).isEqualTo(200);
        UUID caseId = UUID.fromString(json(reqRes).path("id").asText());
        long version = json(reqRes).path("version").asLong();

        // Simulate item 42 being superseded and re-finalized with a newer FINAL grade before approval
        EssayGrade oldFinal42 = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(item42).orElseThrow();
        UUID newerFinal42Id = Ids.newId();
        Instant later = mutableClock.instant().plus(Duration.ofMinutes(10));
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update(
                    "UPDATE attempt.essay_grade SET superseded_by = ?, updated_at = ? WHERE id = ?",
                    newerFinal42Id,
                    Timestamp.from(later),
                    oldFinal42.getId());
            jdbc.update(
                    """
                    INSERT INTO attempt.essay_grade
                        (id, attempt_item_id, grader_id, points, comment, grading_guide_version, state,
                         claimed_at, last_activity_at, finalized_at, round, sla_start_at, due_at,
                         previous_final_id, version, created_at, updated_at)
                    VALUES (?, ?, ?, 8.0000, 'Bản chấm mới hơn', ?, 'FINAL',
                            ?, ?, ?, 'STAFF_REGRADE', ?, ?, ?, 0, ?, ?)
                    """,
                    newerFinal42Id,
                    item42,
                    graderB,
                    oldFinal42.getGradingGuideVersion(),
                    Timestamp.from(later),
                    Timestamp.from(later),
                    Timestamp.from(later),
                    Timestamp.from(later),
                    Timestamp.from(later.plus(Duration.ofDays(3))),
                    oldFinal42.getId(),
                    Timestamp.from(later),
                    Timestamp.from(later));
        });

        MvcResult approveRes = decideStaffRegrade(
                asUser(manager, "manager", Permissions.GRADING_MANAGE),
                caseId,
                Decision.APPROVE,
                graderB,
                null,
                version);
        assertThat(approveRes.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(approveRes).path("code").asText()).isEqualTo("REGRADE_BASIS_CHANGED");

        // Item 41 MUST NOT have been opened; case stays PENDING; attempt stays SCORED
        EssayGrade active41 = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(item41).orElseThrow();
        assertThat(active41.getState()).isEqualTo(EssayGradeState.FINAL);
        assertThat(active41.getPoints()).isEqualByComparingTo(new BigDecimal("7"));
        assertThat(regradeCaseRepository.findById(caseId).orElseThrow().getState())
                .isEqualTo(RegradeState.PENDING);
        assertThat(attemptRepository.findById(sub.attemptId()).orElseThrow().getState())
                .isEqualTo(AttemptState.SCORED);
    }
}
