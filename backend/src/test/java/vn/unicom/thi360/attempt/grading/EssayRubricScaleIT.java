package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.EssayCriterionInput;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.SaveEssayDraftRequest;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.grading.EssayAiAutoDecision;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.Confidence;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.CriterionDraft;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.shared.ids.Ids;

class EssayRubricScaleIT extends AbstractGradingOpsIT {

    @Test
    void twoExams() throws Exception {
        UUID stA = createStudent("rubric-ac15-a");
        UUID stB = createStudent("rubric-ac15-b");
        UUID grader = createEligibleGrader("rubric-ac15-g", "Giám khảo Tỷ Trọng", "rubric.ac15@test.local");

        EssaySubmission subA = submitBcaEssay(stA, "<p>Bài A 10 điểm</p>");
        EssaySubmission subB = submitBcaEssay(stB, "<p>Bài B 4 điểm</p>");
        AttemptItem itemA = attemptItemRepository.findById(subA.essayItemId()).orElseThrow();
        AttemptItem itemB = attemptItemRepository.findById(subB.essayItemId()).orElseThrow();

        ObjectNode origSnap = loadSnapshot(itemA);
        ObjectNode patchedSnap = withRubric(origSnap, new BigDecimal("1"), new BigDecimal("1"), new BigDecimal("2"));

        try {
            jdbc.update("UPDATE attempt.attempt_item SET points_max = 10.0000 WHERE id = ?", itemA.getId());
            jdbc.update(
                    "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = ?, points_max = 4.0000 WHERE id = ?",
                    itemA.getQuestionId(),
                    itemA.getQuestionVersionNo(),
                    itemB.getId());
            saveSnapshot(itemA, patchedSnap);

            assertThat(performClaim(asModifyOnly(grader, "gr"), itemA.getId()).getResponse().getStatus())
                    .isEqualTo(200);
            MvcResult res = performFinalize(
                    asModifyOnly(grader, "gr"),
                    itemA.getId(),
                    new FinalizeEssayRequest(
                            null,
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("2.5"), null),
                                    new EssayCriterionInput("c2", new BigDecimal("2.5"), null),
                                    new EssayCriterionInput("c3", new BigDecimal("5"), null)),
                            new BigDecimal("10"),
                            "Đạt tối đa"));
            int status = res.getResponse().getStatus();
            String code = status == 200 ? "" : json(res).path("code").asText();
            assertThat(status).withFailMessage("expected 200 but was %d %s", status, code).isEqualTo(200);

            JsonNode detailA = json(performGetDetail(asModifyOnly(grader, "gr"), itemA.getId()));
            assertThat(detailA.path("rubric")).hasSize(3);
            assertThat(new BigDecimal(detailA.path("rubric").get(0).path("max").asText())).isEqualByComparingTo("2.5");
            assertThat(new BigDecimal(detailA.path("rubric").get(1).path("max").asText())).isEqualByComparingTo("2.5");
            assertThat(new BigDecimal(detailA.path("rubric").get(2).path("max").asText())).isEqualByComparingTo("5");

            JsonNode detailB = json(performGetDetail(asModifyOnly(grader, "gr"), itemB.getId()));
            assertThat(detailB.path("rubric")).hasSize(3);
            assertThat(new BigDecimal(detailB.path("rubric").get(0).path("max").asText())).isEqualByComparingTo("1");
            assertThat(new BigDecimal(detailB.path("rubric").get(1).path("max").asText())).isEqualByComparingTo("1");
            assertThat(new BigDecimal(detailB.path("rubric").get(2).path("max").asText())).isEqualByComparingTo("2");

            AttemptItem reloadedA = attemptItemRepository.findById(itemA.getId()).orElseThrow();
            assertThat(reloadedA.getEarnedPoints()).isEqualByComparingTo("10");
            assertThat(reloadedA.getOutcome()).isEqualTo(ItemOutcome.CORRECT);
        } finally {
            saveSnapshot(itemA, origSnap);
        }
    }

    @Test
    void finalizeRules() throws Exception {
        UUID stOk = createStudent("rubric-ac16-ok");
        UUID stOver = createStudent("rubric-ac16-over");
        UUID stStep = createStudent("rubric-ac16-step");
        UUID stSum = createStudent("rubric-ac16-sum");
        UUID prevGrader = createEligibleGrader("rubric-ac16-prev", "Giám khảo Nháp Trước", "rubric.ac16.prev@test.local");
        UUID grader = createEligibleGrader("rubric-ac16-g", "Giám khảo Luật Chốt", "rubric.ac16@test.local");

        EssaySubmission subOk = submitBcaEssay(stOk, "<p>Chốt 1:1:1 thành công</p>");
        EssaySubmission subOver = submitBcaEssay(stOver, "<p>Từ chối 3.35</p>");
        EssaySubmission subStep = submitBcaEssay(stStep, "<p>Từ chối 3.333</p>");
        EssaySubmission subSum = submitBcaEssay(stSum, "<p>Từ chối lệch tổng</p>");

        AttemptItem refItem = attemptItemRepository.findById(subOk.essayItemId()).orElseThrow();
        ObjectNode origSnap = loadSnapshot(refItem);

        try {
            for (UUID id : List.of(
                    subOk.essayItemId(),
                    subOver.essayItemId(),
                    subStep.essayItemId(),
                    subSum.essayItemId())) {
                jdbc.update(
                        "UPDATE attempt.attempt_item SET question_id = ?, question_version_no = ?, points_max = 10.0000 WHERE id = ?",
                        refItem.getQuestionId(),
                        refItem.getQuestionVersionNo(),
                        id);
            }
            saveSnapshot(refItem, withRubric(origSnap, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE));

            long prevVer = json(performClaim(asModifyOnly(prevGrader, "prev"), subOk.essayItemId()))
                    .path("version")
                    .asLong();
            assertThat(performSaveDraft(
                    asModifyOnly(prevGrader, "prev"),
                    subOk.essayItemId(),
                    new SaveEssayDraftRequest(
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("1"), null),
                                    new EssayCriterionInput("c2", new BigDecimal("1"), null),
                                    new EssayCriterionInput("c3", new BigDecimal("1"), null)),
                            new BigDecimal("3"),
                            "Nháp trước đè",
                            prevVer))
                    .getResponse().getStatus()).isEqualTo(200);
            mutableClock.advance(Duration.ofMinutes(31));

            assertThat(performClaim(asModifyOnly(grader, "gr"), subOk.essayItemId()).getResponse().getStatus())
                    .isEqualTo(200);
            assertThat(performFinalize(
                    asModifyOnly(grader, "gr"),
                    subOk.essayItemId(),
                    new FinalizeEssayRequest(
                            null,
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("3.34"), null),
                                    new EssayCriterionInput("c2", new BigDecimal("3.33"), null),
                                    new EssayCriterionInput("c3", new BigDecimal("3.33"), null)),
                            new BigDecimal("10"),
                            "Đủ điểm"))
                    .getResponse().getStatus()).isEqualTo(200);

            AttemptItem okReloaded = attemptItemRepository.findById(subOk.essayItemId()).orElseThrow();
            assertThat(okReloaded.getEarnedPoints()).isEqualByComparingTo("10");
            assertThat(okReloaded.getOutcome()).isEqualTo(ItemOutcome.CORRECT);

            JsonNode detailOk = json(performGetDetail(asModifyOnly(grader, "gr"), subOk.essayItemId()));
            assertThat(new BigDecimal(detailOk.path("rubric").get(0).path("max").asText())).isEqualByComparingTo("3.34");
            assertThat(new BigDecimal(detailOk.path("rubric").get(1).path("max").asText())).isEqualByComparingTo("3.33");
            assertThat(new BigDecimal(detailOk.path("rubric").get(2).path("max").asText())).isEqualByComparingTo("3.33");
            assertThat(detailOk.path("activeGrade").path("state").asText()).isEqualTo("FINAL");
            JsonNode activeCrit = detailOk.path("activeGrade").path("criteria");
            assertThat(new BigDecimal(activeCrit.get(0).path("max").asText())).isEqualByComparingTo("3.34");
            assertThat(new BigDecimal(activeCrit.get(1).path("max").asText())).isEqualByComparingTo("3.33");
            assertThat(new BigDecimal(activeCrit.get(2).path("max").asText())).isEqualByComparingTo("3.33");
            assertThat(detailOk.path("history")).hasSize(1);
            JsonNode histCrit = detailOk.path("history").get(0).path("criteria");
            assertThat(new BigDecimal(histCrit.get(0).path("max").asText())).isEqualByComparingTo("3.34");
            assertThat(new BigDecimal(histCrit.get(1).path("max").asText())).isEqualByComparingTo("3.33");
            assertThat(new BigDecimal(histCrit.get(2).path("max").asText())).isEqualByComparingTo("3.33");

            // 2. Reject 3.35 -> 422 ESSAY_CRITERIA_INVALID; unchanged
            assertThat(performClaim(asModifyOnly(grader, "gr"), subOver.essayItemId()).getResponse().getStatus())
                    .isEqualTo(200);
            MvcResult rOver = performFinalize(
                    asModifyOnly(grader, "gr"),
                    subOver.essayItemId(),
                    new FinalizeEssayRequest(
                            null,
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("3.35"), null),
                                    new EssayCriterionInput("c2", new BigDecimal("3.33"), null),
                                    new EssayCriterionInput("c3", new BigDecimal("3.32"), null)),
                            new BigDecimal("10"),
                            "Vượt trần"));
            assertThat(rOver.getResponse().getStatus()).isEqualTo(422);
            assertThat(json(rOver).path("code").asText()).isEqualTo("ESSAY_CRITERIA_INVALID");
            assertItemUnfinalized(subOver.essayItemId());

            // 3. Reject 3.333 -> 422 ESSAY_CRITERIA_INVALID; unchanged
            assertThat(performClaim(asModifyOnly(grader, "gr"), subStep.essayItemId()).getResponse().getStatus())
                    .isEqualTo(200);
            MvcResult rStep = performFinalize(
                    asModifyOnly(grader, "gr"),
                    subStep.essayItemId(),
                    new FinalizeEssayRequest(
                            null,
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("3.333"), null),
                                    new EssayCriterionInput("c2", new BigDecimal("3.337"), null),
                                    new EssayCriterionInput("c3", new BigDecimal("3.33"), null)),
                            new BigDecimal("10"),
                            "Sai bước"));
            assertThat(rStep.getResponse().getStatus()).isEqualTo(422);
            assertThat(json(rStep).path("code").asText()).isEqualTo("ESSAY_CRITERIA_INVALID");
            assertItemUnfinalized(subStep.essayItemId());

            // 4. Reject sum mismatch (10 != 9) -> 422 ESSAY_CRITERIA_SUM_MISMATCH; unchanged
            assertThat(performClaim(asModifyOnly(grader, "gr"), subSum.essayItemId()).getResponse().getStatus())
                    .isEqualTo(200);
            MvcResult rSum = performFinalize(
                    asModifyOnly(grader, "gr"),
                    subSum.essayItemId(),
                    new FinalizeEssayRequest(
                            null,
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("3.34"), null),
                                    new EssayCriterionInput("c2", new BigDecimal("3.33"), null),
                                    new EssayCriterionInput("c3", new BigDecimal("3.33"), null)),
                            new BigDecimal("9"),
                            "Lệch tổng"));
            assertThat(rSum.getResponse().getStatus()).isEqualTo(422);
            assertThat(json(rSum).path("code").asText()).isEqualTo("ESSAY_CRITERIA_SUM_MISMATCH");
            assertItemUnfinalized(subSum.essayItemId());
        } finally {
            saveSnapshot(refItem, origSnap);
        }
    }

    @Test
    void finalizeRulesRejectsThreeDecimalOnCentUnit() throws Exception {
        UUID student = createStudent("rubric-ac16-3125");
        UUID grader = createEligibleGrader(
                "rubric-ac16-3125-g", "Giám khảo Luật Chốt 3 Số Lẻ", "rubric.ac16.3125@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Từ chối 3.125</p>");
        AttemptItem item = attemptItemRepository.findById(sub.essayItemId()).orElseThrow();
        ObjectNode origSnap = loadSnapshot(item);

        try {
            jdbc.update("UPDATE attempt.attempt_item SET points_max = 10.0000 WHERE id = ?", item.getId());
            saveSnapshot(item, withRubric(origSnap, new BigDecimal("5"), new BigDecimal("5")));

            assertThat(performClaim(asModifyOnly(grader, "gr"), item.getId()).getResponse().getStatus())
                    .isEqualTo(200);
            MvcResult res = performFinalize(
                    asModifyOnly(grader, "gr"),
                    item.getId(),
                    new FinalizeEssayRequest(
                            null,
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("3.125"), null),
                                    new EssayCriterionInput("c2", new BigDecimal("1.875"), null)),
                            new BigDecimal("5"),
                            "Sai bước 0.01"));
            int status = res.getResponse().getStatus();
            String code = status == 200 ? "" : json(res).path("code").asText();
            assertThat(status)
                    .withFailMessage("expected 422 ESSAY_CRITERIA_INVALID for 3.125 but was %d", status)
                    .isEqualTo(422);
            assertThat(code)
                    .withFailMessage("expected 422 ESSAY_CRITERIA_INVALID for 3.125 but was %d %s", status, code)
                    .isEqualTo("ESSAY_CRITERIA_INVALID");
            assertItemUnfinalized(item.getId());
        } finally {
            saveSnapshot(item, origSnap);
        }
    }

    @Test
    void stableAcrossRepublish() throws Exception {
        UUID student = createStudent("rubric-ac17-st");
        UUID grader = createEligibleGrader("rubric-ac17-g", "Giám khảo Ổn Định", "rubric.ac17@test.local");
        UUID grader2 = createEligibleGrader("rubric-ac17-g2", "Giám khảo Đè Nháp", "rubric.ac17.g2@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài ổn định trần sau công bố lại</p>");
        AttemptItem essayItem = attemptItemRepository.findById(sub.essayItemId()).orElseThrow();
        int v1No = essayItem.getQuestionVersionNo();
        int v2No = v1No + 1;
        ObjectNode origSnap = loadSnapshot(essayItem);
        ObjectNode v1Snap = withRubric(origSnap, new BigDecimal("1"), new BigDecimal("1"), new BigDecimal("2"));
        ObjectNode v2Snap = withRubric(origSnap, new BigDecimal("1"), new BigDecimal("1"), new BigDecimal("1"));

        try {
            jdbc.update("UPDATE attempt.attempt_item SET points_max = 10.0000 WHERE id = ?", essayItem.getId());
            saveSnapshot(essayItem, v1Snap);
            // Simulate question bank updating to v2 (1:1:1) after attempt was issued at v1 (1:1:2)
            jdbc.update(
                    """
                    INSERT INTO questionbank.question_version (question_id, version_no, snapshot)
                    VALUES (?, ?, ?::jsonb)
                    ON CONFLICT (question_id, version_no) DO UPDATE SET snapshot = EXCLUDED.snapshot
                    """,
                    essayItem.getQuestionId(),
                    v2No,
                    objectMapper.writeValueAsString(v2Snap));
            jdbc.update(
                    "UPDATE questionbank.question SET current_version_no = ? WHERE id = ?",
                    v2No,
                    essayItem.getQuestionId());

            JsonNode detail = json(performGetDetail(asModifyOnly(grader, "gr"), essayItem.getId()));
            assertThat(new BigDecimal(detail.path("rubric").get(0).path("max").asText())).isEqualByComparingTo("2.5");
            assertThat(new BigDecimal(detail.path("rubric").get(1).path("max").asText())).isEqualByComparingTo("2.5");
            assertThat(new BigDecimal(detail.path("rubric").get(2).path("max").asText())).isEqualByComparingTo("5");

            // Draft with 0.1234 on unit 0.01 -> saveDraft 200, finalize 422 until fixed
            long v0 = json(performClaim(asModifyOnly(grader, "gr"), essayItem.getId())).path("version").asLong();
            MvcResult draftRes = performSaveDraft(
                    asModifyOnly(grader, "gr"),
                    essayItem.getId(),
                    new SaveEssayDraftRequest(
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("0.1234"), null),
                                    new EssayCriterionInput("c2", new BigDecimal("2.00"), null),
                                    new EssayCriterionInput("c3", new BigDecimal("3.00"), null)),
                            new BigDecimal("5.1234"),
                            "Nháp 4 số lẻ",
                            v0));
            assertThat(draftRes.getResponse().getStatus()).isEqualTo(200);

            MvcResult badFin = performFinalize(asModifyOnly(grader, "gr"), essayItem.getId(), null);
            assertThat(badFin.getResponse().getStatus()).isEqualTo(422);
            assertThat(json(badFin).path("code").asText()).isEqualTo("ESSAY_CRITERIA_INVALID");

            mutableClock.advance(Duration.ofMinutes(31));
            assertThat(performClaim(asModifyOnly(grader2, "gr2"), essayItem.getId()).getResponse().getStatus())
                    .isEqualTo(200);

            MvcResult fixedFin = performFinalize(
                    asModifyOnly(grader2, "gr2"),
                    essayItem.getId(),
                    new FinalizeEssayRequest(
                            null,
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("2.5"), null),
                                    new EssayCriterionInput("c2", new BigDecimal("2.5"), null),
                                    new EssayCriterionInput("c3", new BigDecimal("5"), null)),
                            new BigDecimal("10"),
                            "Đã sửa"));
            assertThat(fixedFin.getResponse().getStatus()).isEqualTo(200);

            JsonNode afterFinal = json(performGetDetail(asModifyOnly(grader2, "gr2"), essayItem.getId()));
            assertThat(afterFinal.path("activeGrade").path("state").asText()).isEqualTo("FINAL");
            JsonNode activeCrit = afterFinal.path("activeGrade").path("criteria");
            assertThat(new BigDecimal(activeCrit.get(0).path("max").asText())).isEqualByComparingTo("2.5");
            assertThat(new BigDecimal(activeCrit.get(1).path("max").asText())).isEqualByComparingTo("2.5");
            assertThat(new BigDecimal(activeCrit.get(2).path("max").asText())).isEqualByComparingTo("5");
            assertThat(afterFinal.path("history")).hasSize(1);
            JsonNode histCrit = afterFinal.path("history").get(0).path("criteria");
            assertThat(new BigDecimal(histCrit.get(0).path("max").asText())).isEqualByComparingTo("2.5");
            assertThat(new BigDecimal(histCrit.get(1).path("max").asText())).isEqualByComparingTo("2.5");
            assertThat(new BigDecimal(histCrit.get(2).path("max").asText())).isEqualByComparingTo("5");
        } finally {
            jdbc.update(
                    "UPDATE questionbank.question SET current_version_no = ? WHERE id = ?",
                    v1No,
                    essayItem.getQuestionId());
            saveSnapshot(essayItem, origSnap);
            jdbc.update(
                    "DELETE FROM questionbank.question_version WHERE question_id = ? AND version_no = ?",
                    essayItem.getQuestionId(),
                    v2No);
        }
    }

    @Test
    void unitTenThousandth() throws Exception {
        UUID student = createStudent("rubric-ac18-st");
        UUID grader = createEligibleGrader("rubric-ac18-g", "Giám khảo 0.0001", "rubric.ac18@test.local");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài đơn vị 0.0001</p>");
        AttemptItem essayItem = attemptItemRepository.findById(sub.essayItemId()).orElseThrow();
        ObjectNode origSnap = loadSnapshot(essayItem);
        ObjectNode patchedSnap = withRubric(origSnap, new BigDecimal("1"), new BigDecimal("2"));

        try {
            jdbc.update("UPDATE attempt.attempt_item SET points_max = 0.1250 WHERE id = ?", essayItem.getId());
            saveSnapshot(essayItem, patchedSnap);

            UUID outputId = Ids.newId();
            Instant now = mutableClock.instant();
            EssayAiDraftRecord aiRecord = EssayAiDraftRecord.forAutoDecision(
                    essayItem.getId(), EssayAiAutoDecision.REQUESTED, now);
            aiRecord.markGenerating("rk-0125", now);
            aiRecord.publish(
                    new EssayAiDraft(
                            List.of(
                                    new CriterionDraft("c1", new BigDecimal("0.0417"), "Đạt 1"),
                                    new CriterionDraft("c2", new BigDecimal("0.0833"), "Đạt 2")),
                            new BigDecimal("0.1250"),
                            "AI 0.125",
                            Confidence.HIGH),
                    outputId,
                    now);
            essayAiDraftRepository.saveAndFlush(aiRecord);

            long v0 = json(performClaim(asModifyOnly(grader, "gr"), essayItem.getId())).path("version").asLong();

            // 0.04175 -> 422 ESSAY_CRITERIA_INVALID
            MvcResult badPrecision = performFinalize(
                    asModifyOnly(grader, "gr"),
                    essayItem.getId(),
                    new FinalizeEssayRequest(
                            v0,
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("0.04175"), null),
                                    new EssayCriterionInput("c2", new BigDecimal("0.08325"), null)),
                            new BigDecimal("0.125"),
                            "Quá 4 số"));
            assertThat(badPrecision.getResponse().getStatus()).isEqualTo(422);
            assertThat(json(badPrecision).path("code").asText()).isEqualTo("ESSAY_CRITERIA_INVALID");

            // Save draft with AI values, then finalize
            MvcResult draft = performSaveDraft(
                    asModifyOnly(grader, "gr"),
                    essayItem.getId(),
                    new SaveEssayDraftRequest(
                            List.of(
                                    new EssayCriterionInput("c1", new BigDecimal("0.0417"), "Đạt 1"),
                                    new EssayCriterionInput("c2", new BigDecimal("0.0833"), "Đạt 2")),
                            new BigDecimal("0.125"),
                            "Dùng điểm AI",
                            v0));
            assertThat(draft.getResponse().getStatus()).isEqualTo(200);

            MvcResult fin = performFinalize(asModifyOnly(grader, "gr"), essayItem.getId(), null);
            assertThat(fin.getResponse().getStatus()).isEqualTo(200);

            // Read back in fresh transaction / GET detail
            JsonNode detail = json(performGetDetail(asModifyOnly(grader, "gr"), essayItem.getId()));
            assertThat(new BigDecimal(detail.path("rubric").get(0).path("max").asText())).isEqualByComparingTo("0.0417");
            assertThat(new BigDecimal(detail.path("rubric").get(1).path("max").asText())).isEqualByComparingTo("0.0833");
            JsonNode activeCrit = detail.path("activeGrade").path("criteria");
            assertThat(new BigDecimal(activeCrit.get(0).path("points").asText())).isEqualByComparingTo("0.0417");
            assertThat(new BigDecimal(activeCrit.get(1).path("points").asText())).isEqualByComparingTo("0.0833");

            AttemptItem reloadedItem = attemptItemRepository.findById(essayItem.getId()).orElseThrow();
            assertThat(reloadedItem.getEarnedPoints()).isEqualByComparingTo("0.1250");
            assertThat(reloadedItem.getOutcome()).isEqualTo(ItemOutcome.CORRECT);

            EssayGrade finalGrade = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(essayItem.getId())
                    .orElseThrow();
            assertThat(finalGrade.getAiOutputId()).isEqualTo(outputId);
            assertThat(finalGrade.getAiPoints()).isEqualByComparingTo("0.1250");
            assertThat(finalGrade.getMatchesAi()).isTrue();
        } finally {
            saveSnapshot(essayItem, origSnap);
        }
    }

    private void assertItemUnfinalized(UUID itemId) {
        AttemptItem item = attemptItemRepository.findById(itemId).orElseThrow();
        assertThat(item.getOutcome()).isEqualTo(ItemOutcome.PENDING_REVIEW);
        EssayGrade grade = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(itemId).orElseThrow();
        assertThat(grade.getState()).isEqualTo(EssayGradeState.DRAFT);
    }

    private ObjectNode loadSnapshot(AttemptItem item) {
        return questionSourcePort.loadVersions(List.of(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo())))
                .getFirst()
                .snapshot()
                .deepCopy();
    }

    private void saveSnapshot(AttemptItem item, ObjectNode snap) throws Exception {
        jdbc.update(
                "UPDATE questionbank.question_version SET snapshot = ?::jsonb WHERE question_id = ? AND version_no = ?",
                objectMapper.writeValueAsString(snap),
                item.getQuestionId(),
                item.getQuestionVersionNo());
    }

    private ObjectNode withRubric(ObjectNode base, BigDecimal... weights) {
        ObjectNode copy = base.deepCopy();
        ArrayNode arr = objectMapper.createArrayNode();
        for (int i = 0; i < weights.length; i++) {
            arr.add(objectMapper.createObjectNode()
                    .put("id", "c" + (i + 1))
                    .put("description", "Tiêu chí " + (i + 1))
                    .put("points", weights[i]));
        }
        ((ObjectNode) copy.path("body")).set("rubric", arr);
        return copy;
    }
}
