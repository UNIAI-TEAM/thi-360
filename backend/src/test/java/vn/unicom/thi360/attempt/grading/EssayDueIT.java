package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.domain.EssayAssignment;

class EssayDueIT extends AbstractGradingOpsIT {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @Test
    void workingDayDueOverdueFilterCountsAndSettings() throws Exception {
        UUID student1 = createStudent("due-ac8-st1");
        UUID student2 = createStudent("due-ac8-st2");
        UUID graderA = createEligibleGrader("due-ac8-a", "Giám khảo Hạn", "due.ac8.a@test.local");
        UUID manager = createGraderAccount("due-ac8-m", "Quản Lý Hạn", "due.ac8.m@test.local");
        RequestPostProcessor mgr = asManageOnly(manager, "mgr");
        RequestPostProcessor grA = asModifyOnly(graderA, "grader.a");

        // Thursday 2026-11-19 08:00 Asia/Ho_Chi_Minh -> 3 working days = Tuesday 2026-11-24 08:00 VN
        Instant thu08 = ZonedDateTime.of(2026, 11, 19, 8, 0, 0, 0, VN).toInstant();
        Instant tue08 = ZonedDateTime.of(2026, 11, 24, 8, 0, 0, 0, VN).toInstant();
        mutableClock.setAt(thu08);

        EssaySubmission sub1 = submitBcaEssay(student1, "<p>Bài kiểm hạn chấm 3 ngày làm việc</p>");
        EssayAssignment asg1 = essayAssignmentRepository.findById(sub1.essayItemId()).orElseThrow();
        assertThat(asg1.getDueAt()).isEqualTo(tue08);

        assertThat(performAssign(mgr, List.of(sub1.essayItemId()), graderA, null).getResponse().getStatus())
                .isEqualTo(200);

        mutableClock.setAt(tue08);
        JsonNode detailOnTime = json(performGetDetail(grA, sub1.essayItemId()));
        assertThat(detailOnTime.path("assignment").path("overdue").asBoolean()).isFalse();
        JsonNode countsOnTime = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items/counts")
                                .param("exam", sub1.examId().toString())
                                .with(grA))
                .andReturn());
        long overdueBefore = countsOnTime.path("overdue").asLong();
        assertThat(countsOnTime.path("myOverdue").asLong()).isZero();

        mutableClock.setAt(tue08.plus(Duration.ofMinutes(1)));
        JsonNode detailOverdue = json(performGetDetail(grA, sub1.essayItemId()));
        assertThat(detailOverdue.path("assignment").path("overdue").asBoolean()).isTrue();

        JsonNode overdueList = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items")
                                .param("exam", sub1.examId().toString())
                                .param("overdue", "true")
                                .param("sort", "due")
                                .with(grA))
                .andReturn());
        assertThat(overdueList.path("items")).extracting(n -> n.path("itemId").asText())
                .contains(sub1.essayItemId().toString());
        assertThat(overdueList.path("items").get(0).path("overdue").asBoolean()).isTrue();

        JsonNode countsOverdue = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items/counts")
                                .param("exam", sub1.examId().toString())
                                .with(grA))
                .andReturn());
        assertThat(countsOverdue.path("overdue").asLong()).isEqualTo(overdueBefore + 1L);
        assertThat(countsOverdue.path("myOverdue").asLong()).isEqualTo(1L);

        // Non-manager trying to change due -> 403
        assertThat(performUpdateDue(grA, sub1.essayItemId(), tue08.plus(Duration.ofDays(2)), asg1.getVersion())
                .getResponse().getStatus()).isEqualTo(403);

        // Finalize -> no longer overdue
        assertThat(performClaim(grA, sub1.essayItemId()).getResponse().getStatus()).isEqualTo(200);
        assertThat(performFinalize(grA, sub1.essayItemId(),
                new FinalizeEssayRequest(null, null, new BigDecimal("10"), "Chốt xong")).getResponse().getStatus())
                .isEqualTo(200);

        JsonNode detailAfterFinal = json(performGetDetail(grA, sub1.essayItemId()));
        assertThat(detailAfterFinal.path("assignment").path("overdue").asBoolean()).isFalse();
        JsonNode overdueAfterFinal = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items")
                                .param("exam", sub1.examId().toString())
                                .param("overdue", "true")
                                .with(grA))
                .andReturn());
        assertThat(overdueAfterFinal.path("items")).extracting(n -> n.path("itemId").asText())
                .doesNotContain(sub1.essayItemId().toString());
        JsonNode countsAfterFinal = json(mockMvc.perform(
                        get("/api/v1/admin/grading/items/counts")
                                .param("exam", sub1.examId().toString())
                                .with(grA))
                .andReturn());
        assertThat(countsAfterFinal.path("overdue").asLong()).isEqualTo(overdueBefore);
        assertThat(countsAfterFinal.path("myOverdue").asLong()).isZero();

        // Settings default = 3; 0 and 31 -> 422; change 3 -> 2 only affects subsequent submissions
        JsonNode initialSettings = json(performGetSettings(mgr));
        assertThat(initialSettings.path("defaultWorkingDays").asInt()).isEqualTo(3);
        long settingsVer = initialSettings.path("version").asLong();

        assertThat(performUpdateSettings(mgr, 0, settingsVer).getResponse().getStatus()).isEqualTo(422);
        assertThat(performUpdateSettings(mgr, 31, settingsVer).getResponse().getStatus()).isEqualTo(422);

        MvcResult updatedSettings = performUpdateSettings(mgr, 2, settingsVer);
        assertThat(updatedSettings.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(updatedSettings).path("defaultWorkingDays").asInt()).isEqualTo(2);
        assertThat(json(updatedSettings).path("version").asLong()).isEqualTo(settingsVer + 1);

        // Existing item due unchanged
        assertThat(essayAssignmentRepository.findById(sub1.essayItemId()).orElseThrow().getDueAt()).isEqualTo(tue08);

        // New submission on Thursday 08:00 VN -> 2 working days = Monday 2026-11-23 08:00 VN
        mutableClock.setAt(thu08);
        Instant mon08 = ZonedDateTime.of(2026, 11, 23, 8, 0, 0, 0, VN).toInstant();
        EssaySubmission sub2 = submitBcaEssay(student2, "<p>Bài kiểm hạn chấm 2 ngày làm việc</p>");
        assertThat(essayAssignmentRepository.findById(sub2.essayItemId()).orElseThrow().getDueAt()).isEqualTo(mon08);
    }

    @Test
    void staleAssignmentVersion() throws Exception {
        UUID student = createStudent("due-ver-st");
        UUID manager = createGraderAccount("due-ver-m", "Quản Lý Version", "due.ver.m@test.local");
        RequestPostProcessor mgr = asManageOnly(manager, "mgr");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm khóa lạc quan hạn chấm</p>");
        JsonNode detail = json(performGetDetail(mgr, sub.essayItemId()));
        long v = detail.path("assignment").path("version").asLong();
        Instant initialDue = Instant.parse(detail.path("assignment").path("dueAt").asText());

        Instant due1 = initialDue.plus(Duration.ofDays(2));
        MvcResult firstUpdate = performUpdateDue(mgr, sub.essayItemId(), due1, v);
        assertThat(firstUpdate.getResponse().getStatus()).isEqualTo(200);
        JsonNode firstJson = json(firstUpdate);
        assertThat(Instant.parse(firstJson.path("dueAt").asText())).isEqualTo(due1);
        assertThat(firstJson.path("version").asLong()).isGreaterThan(v);

        Instant due2 = initialDue.plus(Duration.ofDays(5));
        MvcResult staleUpdate = performUpdateDue(mgr, sub.essayItemId(), due2, v);
        assertThat(staleUpdate.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(staleUpdate).path("code").asText()).isEqualTo("VERSION_CONFLICT");

        assertThat(essayAssignmentRepository.findById(sub.essayItemId()).orElseThrow().getDueAt()).isEqualTo(due1);
    }

    @Test
    void audit() throws Exception {
        UUID student = createStudent("due-audit-st");
        UUID grader = createEligibleGrader("due-audit-g", "Giám khảo", "due.audit.g@test.local");
        UUID manager = createGraderAccount("due-audit-m", "Quản Lý Audit Hạn", "due.audit.m@test.local");
        RequestPostProcessor mgr = asManageOnly(manager, "mgr");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài kiểm audit đổi hạn</p>");
        EssayAssignment asg = essayAssignmentRepository.findById(sub.essayItemId()).orElseThrow();
        Instant oldDue = asg.getDueAt();
        Instant newDue = oldDue.plus(Duration.ofDays(4));

        assertThat(performUpdateDue(asModifyOnly(grader, "gr"), sub.essayItemId(), newDue, asg.getVersion())
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(performUpdateDue(mgr, sub.essayItemId(), newDue, asg.getVersion() + 99)
                .getResponse().getStatus()).isEqualTo(409);
        drainAllOutbox();
        assertThat(findAuditRows(sub.essayItemId().toString(), "ESSAY_DUE_CHANGED")).isEmpty();

        assertThat(performUpdateDue(mgr, sub.essayItemId(), newDue, asg.getVersion())
                .getResponse().getStatus()).isEqualTo(200);
        drainAllOutbox();
        List<AuditRow> dueRows = findAuditRows(sub.essayItemId().toString(), "ESSAY_DUE_CHANGED");
        assertThat(dueRows).hasSize(1);
        AuditRow dueRow = dueRows.getFirst();
        assertThat(dueRow.actorId()).isEqualTo(manager);
        assertThat(dueRow.action()).isEqualTo("ESSAY_DUE_CHANGED");
        assertThat(dueRow.targetType()).isEqualTo("ATTEMPT_ITEM");
        assertThat(dueRow.targetId()).isEqualTo(sub.essayItemId().toString());
        assertThat(Instant.parse(dueRow.before().path("dueAt").asText())).isEqualTo(oldDue);
        assertThat(Instant.parse(dueRow.after().path("dueAt").asText())).isEqualTo(newDue);
    }

    @Test
    void settingsAudit() throws Exception {
        UUID grader = createEligibleGrader("set-audit-g", "Giám khảo", "set.audit.g@test.local");
        UUID manager = createGraderAccount("set-audit-m", "Quản Lý Cài Đặt", "set.audit.m@test.local");
        RequestPostProcessor mgr = asManageOnly(manager, "mgr");

        Set<UUID> beforeIds = findAuditRows("grading.sla.workingDays", "GRADING_SETTINGS_CHANGED")
                .stream()
                .map(AuditRow::id)
                .collect(Collectors.toSet());
        long version = json(performGetSettings(mgr)).path("version").asLong();

        assertThat(performUpdateSettings(asModifyOnly(grader, "gr"), 5, version).getResponse().getStatus())
                .isEqualTo(403);
        assertThat(performUpdateSettings(mgr, 0, version).getResponse().getStatus()).isEqualTo(422);
        assertThat(performUpdateSettings(mgr, 5, version + 50).getResponse().getStatus()).isEqualTo(409);
        drainAllOutbox();
        assertThat(findAuditRows("grading.sla.workingDays", "GRADING_SETTINGS_CHANGED"))
                .hasSize(beforeIds.size());

        assertThat(performUpdateSettings(mgr, 4, version).getResponse().getStatus()).isEqualTo(200);
        drainAllOutbox();
        List<AuditRow> added = findAuditRows("grading.sla.workingDays", "GRADING_SETTINGS_CHANGED")
                .stream()
                .filter(row -> !beforeIds.contains(row.id()))
                .toList();
        assertThat(added).hasSize(1);
        AuditRow row = added.getFirst();
        assertThat(row.actorId()).isEqualTo(manager);
        assertThat(row.action()).isEqualTo("GRADING_SETTINGS_CHANGED");
        assertThat(row.targetType()).isEqualTo("SYSTEM_SETTING");
        assertThat(row.targetId()).isEqualTo("grading.sla.workingDays");
        assertThat(row.before().path("defaultWorkingDays").asInt()).isEqualTo(3);
        assertThat(row.after().path("defaultWorkingDays").asInt()).isEqualTo(4);
    }
}
