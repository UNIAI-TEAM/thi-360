package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest.Decision;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.RegradeCase;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.ids.Ids;

class AppealWindowIT extends AbstractRegradeIT {

    private static final Instant DAY_1 = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void ac71MultiRoundWindowsAndAc87StaffRegradeAndCorrectionDoNotExtendRound1() throws Exception {
        UUID student1 = createStudent("win-ac71");
        UUID student2 = createStudent("win-ac87");
        UUID graderA = createEligibleGrader("win-a", "Giám khảo W1", "win-a@thi360.test");
        UUID graderB = createEligibleGrader("win-b", "Giám khảo W2", "win-b@thi360.test");
        UUID manager = createManageAccount("win-m", "Quản lý W", "win-m@thi360.test");

        // --- AC-71 progression ---
        mutableClock.setAt(DAY_1);
        EssaySubmission sub1 = submitBcaEssay(student1, "<p>Bài luận AC-71</p>");
        claimAndFinalize(graderA, sub1.essayItemId(), "7", "Chốt ngày 1");

        // Day 7: appeal 1 allowed
        mutableClock.setAt(day(7));
        assertThat(submitAppeal(
                        student1,
                        sub1.attemptId(),
                        List.of(sub1.essayItemId()),
                        "Em gửi phúc khảo lần 1 vào ngày thứ bảy hợp lệ",
                        "idem-w71-1")
                .getResponse().getStatus()).isEqualTo(200);
        RegradeCase c1 = regradeCaseRepository.findOpenByAttemptId(sub1.attemptId()).orElseThrow();

        mutableClock.setAt(day(8));
        assertThat(decideAppeal(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        c1.getId(),
                        Decision.APPROVE,
                        graderB,
                        null,
                        c1.getVersion())
                .getResponse().getStatus()).isEqualTo(200);

        // Day 12: appeal 1 resolved (score decreased 7 -> 5)
        mutableClock.setAt(day(12));
        assertThat(finalizeDirectly(graderB, sub1.essayItemId(), "5", "Chốt phúc khảo ngày 12")
                .getResponse().getStatus()).isEqualTo(200);

        // Day 18: appeal 2 allowed (within 7 days of day 12)
        mutableClock.setAt(day(18));
        assertThat(submitAppeal(
                        student1,
                        sub1.attemptId(),
                        List.of(sub1.essayItemId()),
                        "Em gửi phúc khảo lần 2 vào ngày 18 trong cửa sổ mới",
                        "idem-w71-2")
                .getResponse().getStatus()).isEqualTo(200);
        RegradeCase c2 = regradeCaseRepository.findOpenByAttemptId(sub1.attemptId()).orElseThrow();

        // Day 19: appeal 2 rejected
        mutableClock.setAt(day(19));
        assertThat(decideAppeal(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        c2.getId(),
                        Decision.REJECT,
                        null,
                        "Từ chối ngày 19",
                        c2.getVersion())
                .getResponse().getStatus()).isEqualTo(200);

        // Day 27: appeal 3 -> 422 APPEAL_WINDOW_CLOSED (> 7 days from day 19)
        mutableClock.setAt(day(27));
        MvcResult day27 = submitAppeal(
                student1,
                sub1.attemptId(),
                List.of(sub1.essayItemId()),
                "Em gửi phúc khảo lần 3 vào ngày 27 đã quá hạn 7 ngày",
                "idem-w71-3-late");
        assertThat(day27.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(day27).path("code").asText()).isEqualTo("APPEAL_WINDOW_CLOSED");

        // Day 25: appeal 3 allowed (within 7 days of day 19)
        mutableClock.setAt(day(25));
        assertThat(submitAppeal(
                        student1,
                        sub1.attemptId(),
                        List.of(sub1.essayItemId()),
                        "Em gửi phúc khảo lần 3 vào ngày 25 còn trong cửa sổ",
                        "idem-w71-3-ok")
                .getResponse().getStatus()).isEqualTo(200);

        // --- AC-87: staff regrade + machine correction on day 5 do NOT extend round-1 window ---
        mutableClock.setAt(DAY_1);
        EssaySubmission sub2 = submitBcaEssay(student2, "<p>Bài luận AC-87</p>");
        claimAndFinalize(graderA, sub2.essayItemId(), "7", "Chốt lần đầu ngày 1");

        // Day 5: staff regrade completes (graded_at moves to day 5)
        mutableClock.setAt(day(5));
        MvcResult staffReq = requestStaffRegrade(
                graderA, sub2.attemptId(), List.of(sub2.essayItemId()), "Nhân viên chấm lại ngày 5");
        UUID staffCaseId = UUID.fromString(json(staffReq).path("id").asText());
        assertThat(decideStaffRegrade(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        staffCaseId,
                        Decision.APPROVE,
                        graderB,
                        null,
                        json(staffReq).path("version").asLong())
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(finalizeDirectly(graderB, sub2.essayItemId(), "7.5", "Chốt lại nhân viên ngày 5")
                .getResponse().getStatus()).isEqualTo(200);

        // Also record a published machine correction on day 5 (updates graded_at and adds CORRECTION official revision)
        Instant day5Later = day(5).plus(Duration.ofHours(2));
        Attempt sub2Attempt = attemptRepository.findById(sub2.attemptId()).orElseThrow();
        AttemptItem scItem = attemptItemRepository.findById(sub2.singleChoiceItemId()).orElseThrow();
        long baseVersion = sub2Attempt.getVersion();
        long resultVersion = baseVersion + 1;
        UUID corrId = Ids.newId();
        UUID pubId = Ids.newId();
        String digest64 = "a".repeat(64);
        jdbc.update(
                """
                INSERT INTO attempt.score_correction
                    (id, question_id, issued_question_version, rule_version, evidence_id,
                     maker_id, maker_realm, created_at, state, version, rule_digest,
                     decided_at, reviewer_id, reviewer_realm, delegation_id, delegation_version, reviewer_session)
                VALUES (?, ?, ?, ?, ?, ?, 'ADMIN', ?, 'APPROVED', 2, ?, ?, ?, 'ADMIN', ?, 1, 'sess-ac87')
                """,
                corrId,
                scItem.getQuestionId(),
                scItem.getQuestionVersionNo(),
                scItem.getQuestionVersionNo() + 1,
                Ids.newId(),
                graderA,
                Timestamp.from(day5Later),
                digest64,
                Timestamp.from(day5Later),
                manager,
                Ids.newId());
        jdbc.update(
                """
                INSERT INTO attempt.score_correction_target
                    (correction_id, attempt_id, base_version, before_score, preview_score)
                VALUES (?, ?, ?, 7.5000, 8.0000)
                """,
                corrId,
                sub2.attemptId(),
                baseVersion);
        jdbc.update(
                """
                INSERT INTO attempt.score_publication
                    (id, correction_id, attempt_id, base_version, result_version,
                     before_result, after_result, publisher_id, publisher_realm, published_at)
                VALUES (?, ?, ?, ?, ?, '{}'::jsonb, '{}'::jsonb, ?, 'ADMIN', ?)
                """,
                pubId,
                corrId,
                sub2.attemptId(),
                baseVersion,
                resultVersion,
                graderA,
                Timestamp.from(day5Later));
        jdbc.update("UPDATE attempt.attempt SET version = ?, graded_at = ?, updated_at = ? WHERE id = ?",
                resultVersion, Timestamp.from(day5Later), Timestamp.from(day5Later), sub2.attemptId());
        attemptRepository.captureOfficialGrade(sub2.attemptId(), pubId, "CORRECTION", false, pubId);
        // score_publication & score_correction_target are immutable by trigger, so retain student2's attempt
        createdUserIds.remove(student2);

        // Day 9 (> day 1 + 7 days, even though < day 5 + 7 days) -> MUST be 422 APPEAL_WINDOW_CLOSED
        mutableClock.setAt(day(9));
        MvcResult day9Res = submitAppeal(
                student2,
                sub2.attemptId(),
                List.of(sub2.essayItemId()),
                "Em gửi phúc khảo ngày 9 sau khi nhân viên đã chấm lại ngày 5",
                "idem-w87-day9");
        assertThat(day9Res.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(day9Res).path("code").asText()).isEqualTo("APPEAL_WINDOW_CLOSED");

        // Day 8 (exact boundary: day 1 + 7 days) -> MUST be accepted, proving DB anchor is still day 1
        mutableClock.setAt(day(8));
        MvcResult day8Res = submitAppeal(
                student2,
                sub2.attemptId(),
                List.of(sub2.essayItemId()),
                "Em gửi phúc khảo đúng ngày 8 vẫn trong hạn 7 ngày từ ngày 1",
                "idem-w87-day8");
        assertThat(day8Res.getResponse().getStatus()).isEqualTo(200);
    }

    private static Instant day(int dayNumber) {
        return DAY_1.plus(Duration.ofDays(dayNumber - 1L));
    }
}
