package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest.Decision;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.attempt.domain.RegradeCase;
import vn.unicom.thi360.attempt.domain.grading.GradingRound;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;
import vn.unicom.thi360.identity.spi.Permissions;

class AppealFlowIT extends AbstractRegradeIT {

    @Test
    void approveRegradeLowerScoreAndRejectFlow() throws Exception {
        UUID student = createStudent("appeal-ac6");
        UUID graderA = createEligibleGrader("appeal-a", "Giám khảo A", "ap-a@thi360.test");
        UUID graderB = createEligibleGrader("appeal-b", "Giám khảo B", "ap-b@thi360.test");
        UUID manager = createManageAccount("appeal-m", "Quản lý M", "ap-m@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài luận phúc khảo</p>");
        claimAndFinalize(graderA, sub.essayItemId(), "6", "Chấm lần đầu 6 điểm");

        // Student submits appeal -> SUBMITTED, remaining = 2, score stays 6
        MvcResult submitRes = submitAppeal(
                student,
                sub.attemptId(),
                List.of(sub.essayItemId()),
                "Em xin phúc khảo câu tự luận vì em đã trình bày đủ các ý chính",
                "idem-ap-1");
        assertThat(submitRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(submitRes).path("state").asText()).isEqualTo("SUBMITTED");

        JsonNode resultSubmitted = json(getResult(student, sub.attemptId()));
        assertThat(new BigDecimal(resultSubmitted.path("displayScore").asText())).isEqualByComparingTo("6");
        assertThat(resultSubmitted.path("appeal").path("canSubmit").asBoolean()).isFalse();
        assertThat(resultSubmitted.path("appeal").path("remaining").asInt()).isEqualTo(2);
        assertThat(resultSubmitted.path("appeal").path("openCase").path("state").asText()).isEqualTo("SUBMITTED");

        RegradeCase openCase = regradeCaseRepository.findOpenByAttemptId(sub.attemptId()).orElseThrow();

        // Approve on Monday 10:00 VN -> APPEAL_APPROVED, due Thursday 10:00 VN
        Instant monday10Vn = Instant.parse("2026-12-14T03:00:00Z");
        mutableClock.setAt(monday10Vn);
        MvcResult approveRes = decideAppeal(
                asUser(manager, "manager", Permissions.GRADING_MANAGE),
                openCase.getId(),
                Decision.APPROVE,
                graderB,
                null,
                openCase.getVersion());
        assertThat(approveRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(approveRes).path("state").asText()).isEqualTo("APPROVED");

        EssayAssignment assignment = essayAssignmentRepository.findById(sub.essayItemId()).orElseThrow();
        assertThat(assignment.getRound()).isEqualTo(GradingRound.APPEAL);
        assertThat(assignment.getDueAt()).isEqualTo(Instant.parse("2026-12-17T03:00:00Z"));

        List<Map<String, Object>> approvedNotifs = jdbc.queryForList(
                "SELECT payload::text AS payload FROM attempt.student_notification WHERE user_id = ? AND kind = 'APPEAL_APPROVED'",
                student);
        assertThat(approvedNotifs).hasSize(1);

        JsonNode resultApproved = json(getResult(student, sub.attemptId()));
        assertThat(resultApproved.path("state").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(resultApproved.path("regrading").asBoolean()).isTrue();
        assertThat(resultApproved.path("appeal").path("openCase").path("state").asText()).isEqualTo("APPROVED");

        // B finalizes 4 (score decreases) -> RESOLVED, ESSAY_REGRADED "6 -> 4", last shows 6 -> 4
        mutableClock.advance(Duration.ofHours(2));
        assertThat(finalizeDirectly(graderB, sub.essayItemId(), "4", "Chấm lại phúc khảo 4 điểm")
                .getResponse().getStatus()).isEqualTo(200);

        Attempt scoredAfter = attemptRepository.findById(sub.attemptId()).orElseThrow();
        assertThat(scoredAfter.getState()).isEqualTo(AttemptState.SCORED);
        assertThat(scoredAfter.getDisplayScore()).isEqualByComparingTo("4");
        assertThat(regradeCaseRepository.findById(openCase.getId()).orElseThrow().getState())
                .isEqualTo(RegradeState.RESOLVED);

        List<Map<String, Object>> regradedNotifs = jdbc.queryForList(
                "SELECT payload::text AS payload FROM attempt.student_notification WHERE user_id = ? AND kind = 'ESSAY_REGRADED'",
                student);
        assertThat(regradedNotifs).hasSize(1);
        JsonNode regradedPayload = objectMapper.readTree((String) regradedNotifs.getFirst().get("payload"));
        assertThat(new BigDecimal(regradedPayload.path("before").asText())).isEqualByComparingTo("6");
        assertThat(new BigDecimal(regradedPayload.path("after").asText())).isEqualByComparingTo("4");
        assertThat(regradedPayload.path("isAppeal").asBoolean()).isTrue();

        JsonNode resultResolved = json(getResult(student, sub.attemptId()));
        assertThat(resultResolved.path("appeal").path("openCase").isMissingNode()).isTrue();
        assertThat(resultResolved.path("appeal").path("last").path("state").asText()).isEqualTo("RESOLVED");
        assertThat(new BigDecimal(resultResolved.path("appeal").path("last").path("before").asText()))
                .isEqualByComparingTo("6");
        assertThat(new BigDecimal(resultResolved.path("appeal").path("last").path("after").asText()))
                .isEqualByComparingTo("4");

        // Second appeal -> rejected with reason -> APPEAL_REJECTED, score stays 4
        mutableClock.advance(Duration.ofDays(1));
        assertThat(submitAppeal(
                        student,
                        sub.attemptId(),
                        List.of(sub.essayItemId()),
                        "Em xin xem xét lại lần thứ hai vì em nghĩ bài có thêm ý phụ",
                        "idem-ap-2")
                .getResponse().getStatus()).isEqualTo(200);
        RegradeCase appeal2 = regradeCaseRepository.findOpenByAttemptId(sub.attemptId()).orElseThrow();
        MvcResult rejectRes = decideAppeal(
                asUser(manager, "manager", Permissions.GRADING_MANAGE),
                appeal2.getId(),
                Decision.REJECT,
                null,
                "Bài chấm phúc khảo đã đủ căn cứ",
                appeal2.getVersion());
        assertThat(rejectRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(rejectRes).path("state").asText()).isEqualTo("REJECTED");

        assertThat(attemptRepository.findById(sub.attemptId()).orElseThrow().getDisplayScore())
                .isEqualByComparingTo("4");
        List<Map<String, Object>> rejectedNotifs = jdbc.queryForList(
                "SELECT payload::text AS payload FROM attempt.student_notification WHERE user_id = ? AND kind = 'APPEAL_REJECTED'",
                student);
        assertThat(rejectedNotifs).hasSize(1);
        assertThat(objectMapper.readTree((String) rejectedNotifs.getFirst().get("payload"))
                .path("rejectReason").asText()).isEqualTo("Bài chấm phúc khảo đã đủ căn cứ");

        JsonNode resultRejected = json(getResult(student, sub.attemptId()));
        assertThat(resultRejected.path("appeal").path("remaining").asInt()).isEqualTo(1);
        assertThat(resultRejected.path("appeal").path("last").path("state").asText()).isEqualTo("REJECTED");
        assertThat(resultRejected.path("appeal").path("last").path("rejectReason").asText())
                .isEqualTo("Bài chấm phúc khảo đã đủ căn cứ");
    }

    @Test
    void refusals() throws Exception {
        UUID student = createStudent("appeal-ac8");
        UUID otherStudent = createStudent("appeal-ac8-other");
        UUID grader = createEligibleGrader("appeal-ac8-g", "Giám khảo 8", "ap8@thi360.test");
        UUID manager = createManageAccount("appeal-ac8-m", "Quản lý 8", "ap8m@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm kiểm tra từ chối phúc khảo</p>");

        // While PENDING_REVIEW first round -> 409 REGRADE_NOT_ALLOWED
        MvcResult pendingRes = submitAppeal(
                student,
                sub.attemptId(),
                List.of(sub.essayItemId()),
                "Em xin phúc khảo khi bài chưa có điểm chính thức",
                "idem-ref-pending");
        assertThat(pendingRes.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(pendingRes).path("code").asText()).isEqualTo("REGRADE_NOT_ALLOWED");

        claimAndFinalize(grader, sub.essayItemId(), "7", "Lần 1");

        // Other student -> 404
        MvcResult otherRes = submitAppeal(
                otherStudent,
                sub.attemptId(),
                List.of(sub.essayItemId()),
                "Người khác gọi API gửi phúc khảo cho lượt không phải của mình",
                "idem-ref-other");
        assertThat(otherRes.getResponse().getStatus()).isEqualTo(404);

        // Single-choice (non-essay) item -> 422 APPEAL_ITEM_INVALID
        MvcResult mcRes = submitAppeal(
                student,
                sub.attemptId(),
                List.of(sub.singleChoiceItemId()),
                "Em chọn nhầm câu trắc nghiệm để gửi phúc khảo",
                "idem-ref-mc");
        assertThat(mcRes.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(mcRes).path("code").asText()).isEqualTo("APPEAL_ITEM_INVALID");

        // Outside 7-day window -> 422 APPEAL_WINDOW_CLOSED
        mutableClock.advance(Duration.ofDays(8));
        MvcResult closedRes = submitAppeal(
                student,
                sub.attemptId(),
                List.of(sub.essayItemId()),
                "Em gửi phúc khảo sau khi đã hết hạn 7 ngày của cửa sổ",
                "idem-ref-closed");
        assertThat(closedRes.getResponse().getStatus()).isEqualTo(422);
        assertThat(json(closedRes).path("code").asText()).isEqualTo("APPEAL_WINDOW_CLOSED");

        // Move back inside window, submit appeal 1 and approve -> second appeal while APPROVED -> 409 REGRADE_ALREADY_OPEN
        mutableClock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START.plus(Duration.ofDays(2)));
        assertThat(submitAppeal(
                        student,
                        sub.attemptId(),
                        List.of(sub.essayItemId()),
                        "Em gửi phúc khảo lần 1 trong thời hạn 7 ngày hợp lệ",
                        "idem-ref-1")
                .getResponse().getStatus()).isEqualTo(200);
        RegradeCase c1 = regradeCaseRepository.findOpenByAttemptId(sub.attemptId()).orElseThrow();
        assertThat(decideAppeal(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        c1.getId(),
                        Decision.APPROVE,
                        grader,
                        null,
                        c1.getVersion())
                .getResponse().getStatus()).isEqualTo(200);

        MvcResult whileApproved = submitAppeal(
                student,
                sub.attemptId(),
                List.of(sub.essayItemId()),
                "Em gửi lần 2 trong lúc lần 1 vẫn đang được chấm lại",
                "idem-ref-while-open");
        assertThat(whileApproved.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(whileApproved).path("code").asText()).isEqualTo("REGRADE_ALREADY_OPEN");

        // Finish appeal 1, reject appeals 2 & 3 -> 4th appeal -> 409 APPEAL_LIMIT_REACHED
        assertThat(finalizeDirectly(grader, sub.essayItemId(), "7.5", "Xong lần 1")
                .getResponse().getStatus()).isEqualTo(200);
        for (int round = 2; round <= 3; round++) {
            mutableClock.advance(Duration.ofDays(1));
            assertThat(submitAppeal(
                            student,
                            sub.attemptId(),
                            List.of(sub.essayItemId()),
                            "Em gửi phúc khảo hợp lệ lần thứ " + round + " cho câu tự luận",
                            "idem-ref-" + round)
                    .getResponse().getStatus()).isEqualTo(200);
            RegradeCase open = regradeCaseRepository.findOpenByAttemptId(sub.attemptId()).orElseThrow();
            assertThat(decideAppeal(
                            asUser(manager, "manager", Permissions.GRADING_MANAGE),
                            open.getId(),
                            Decision.REJECT,
                            null,
                            "Từ chối lần " + round,
                            open.getVersion())
                    .getResponse().getStatus()).isEqualTo(200);
        }

        mutableClock.advance(Duration.ofDays(1));
        MvcResult fourth = submitAppeal(
                student,
                sub.attemptId(),
                List.of(sub.essayItemId()),
                "Em cố gắng gửi phúc khảo lần thứ tư vượt quá giới hạn",
                "idem-ref-4");
        assertThat(fourth.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(fourth).path("code").asText()).isEqualTo("APPEAL_LIMIT_REACHED");
    }

    @Test
    void anonymousAdminView() throws Exception {
        UUID student = createStudent("appeal-anon");
        jdbc.update(
                """
                UPDATE identity.user_account
                SET full_name = ?, email = ?, email_normalized = ?, username = ?, username_normalized = ?
                WHERE id = ?
                """,
                "Trần Thị Ẩn Danh",
                "secret.appeal.student@thi360.test",
                "secret.appeal.student@thi360.test",
                "secret_appeal_login",
                "secret_appeal_login",
                student);
        UUID grader = createEligibleGrader("appeal-anon-g", "Giám khảo 10", "ap10@thi360.test");
        UUID manager = createManageAccount("appeal-anon-m", "Quản lý 10", "ap10m@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm ẩn danh phúc khảo</p>");
        claimAndFinalize(grader, sub.essayItemId(), "7", "Lần 1");

        assertThat(submitAppeal(
                        student,
                        sub.attemptId(),
                        List.of(sub.essayItemId()),
                        "Em xin xem xét lại tiêu chí lập luận của câu tự luận",
                        "idem-anon-1")
                .getResponse().getStatus()).isEqualTo(200);

        MvcResult listRes = mockMvc.perform(get("/api/v1/admin/grading/appeals")
                        .with(asUser(manager, "manager", Permissions.GRADING_MANAGE)))
                .andReturn();
        assertThat(listRes.getResponse().getStatus()).isEqualTo(200);
        String raw = listRes.getResponse().getContentAsString();
        assertThat(raw)
                .doesNotContain(student.toString())
                .doesNotContain("Trần Thị Ẩn Danh")
                .doesNotContain("secret.appeal.student@thi360.test")
                .doesNotContain("secret_appeal_login")
                .doesNotContain("requester")
                .doesNotContain("userId");
    }

    @Test
    void audit() throws Exception {
        UUID student = createStudent("appeal-ac16");
        UUID graderA = createEligibleGrader("appeal-16a", "Giám khảo 16A", "ap16a@thi360.test");
        UUID graderB = createEligibleGrader("appeal-16b", "Giám khảo 16B", "ap16b@thi360.test");
        UUID manager = createManageAccount("appeal-16m", "Quản lý 16M", "ap16m@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm kiểm nhật ký phúc khảo</p>");
        claimAndFinalize(graderA, sub.essayItemId(), "6", "Lần 1");
        drainAllOutbox();

        // Appeal 1: submitted -> approved -> resolved
        assertThat(submitAppeal(
                        student,
                        sub.attemptId(),
                        List.of(sub.essayItemId()),
                        "Em xin phúc khảo lần 1 để ghi đủ nhật ký hệ thống",
                        "idem-aud-1")
                .getResponse().getStatus()).isEqualTo(200);
        RegradeCase c1 = regradeCaseRepository.findOpenByAttemptId(sub.attemptId()).orElseThrow();
        assertThat(decideAppeal(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        c1.getId(),
                        Decision.APPROVE,
                        graderB,
                        null,
                        c1.getVersion())
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(finalizeDirectly(graderB, sub.essayItemId(), "7", "Chốt phúc khảo 1")
                .getResponse().getStatus()).isEqualTo(200);

        // Appeal 2: submitted -> rejected
        mutableClock.advance(Duration.ofDays(1));
        assertThat(submitAppeal(
                        student,
                        sub.attemptId(),
                        List.of(sub.essayItemId()),
                        "Em xin phúc khảo lần 2 để kiểm tra nhật ký từ chối",
                        "idem-aud-2")
                .getResponse().getStatus()).isEqualTo(200);
        RegradeCase c2 = regradeCaseRepository.findOpenByAttemptId(sub.attemptId()).orElseThrow();
        assertThat(decideAppeal(
                        asUser(manager, "manager", Permissions.GRADING_MANAGE),
                        c2.getId(),
                        Decision.REJECT,
                        null,
                        "Không có căn cứ thay đổi",
                        c2.getVersion())
                .getResponse().getStatus()).isEqualTo(200);

        drainAllOutbox();
        assertThat(countAudit("APPEAL_SUBMITTED", c1.getId().toString())).isEqualTo(1L);
        assertThat(countAudit("APPEAL_APPROVED", c1.getId().toString())).isEqualTo(1L);
        assertThat(countAudit("ESSAY_REOPENED", sub.essayItemId().toString())).isEqualTo(1L);
        assertThat(countAudit("APPEAL_RESOLVED", c1.getId().toString())).isEqualTo(1L);
        assertThat(countAudit("APPEAL_SUBMITTED", c2.getId().toString())).isEqualTo(1L);
        assertThat(countAudit("APPEAL_REJECTED", c2.getId().toString())).isEqualTo(1L);
    }

    private long countAudit(String action, String targetId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = 'attempt' AND action = ? AND target_id = ?",
                Long.class,
                action,
                targetId);
    }
}
