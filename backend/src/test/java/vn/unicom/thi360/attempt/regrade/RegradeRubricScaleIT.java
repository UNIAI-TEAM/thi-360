package vn.unicom.thi360.attempt.regrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.EssayCriterionInput;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest.Decision;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;

class RegradeRubricScaleIT extends AbstractRegradeIT {

    @Autowired private QuestionSourcePort questionSourcePort;

    @Test
    void unitKept() throws Exception {
        UUID student = createStudent("rg-scale-ac14");
        UUID graderA = createEligibleGrader("rg-scale-a", "Giám khảo Scale A", "rgsc-a@thi360.test");
        UUID graderB = createEligibleGrader("rg-scale-b", "Giám khảo Scale B", "rgsc-b@thi360.test");
        UUID manager = createManageAccount("rg-scale-m", "Quản lý Scale", "rgsc-m@thi360.test");

        EssaySubmission sub = submitBcaEssay(student, "<p>Bài làm đơn vị 0.0001</p>");
        AttemptItem essayItem = attemptItemRepository.findById(sub.essayItemId()).orElseThrow();
        ObjectNode origSnap = loadSnapshot(essayItem);
        ObjectNode patchedSnap = withRubric(origSnap, new BigDecimal("1"), new BigDecimal("2"));

        try {
            jdbc.update("UPDATE attempt.attempt_item SET points_max = 0.1250 WHERE id = ?", essayItem.getId());
            saveSnapshot(essayItem, patchedSnap);

            // Initial claim & finalize 0.0417 + 0.0833 = 0.1250
            assertThat(mockMvc.perform(post("/api/v1/admin/grading/items/{id}/claim", essayItem.getId())
                            .with(asUser(graderA, "graderA", Permissions.GRADING_MODIFY)))
                    .andReturn().getResponse().getStatus()).isEqualTo(200);
            MvcResult firstFin = finalizeWithCriteria(
                    graderA,
                    essayItem.getId(),
                    List.of(
                            new EssayCriterionInput("c1", new BigDecimal("0.0417"), "Ý 1"),
                            new EssayCriterionInput("c2", new BigDecimal("0.0833"), "Ý 2")),
                    new BigDecimal("0.1250"),
                    "Chấm lần 1");
            assertThat(firstFin.getResponse().getStatus()).isEqualTo(200);

            // Reopen via staff regrade request + manager approval assigning B
            MvcResult reqRes = requestStaffRegrade(
                    graderA, sub.attemptId(), List.of(essayItem.getId()), "Mở chấm lại câu đơn vị 0.0001");
            assertThat(reqRes.getResponse().getStatus()).isEqualTo(200);
            UUID caseId = UUID.fromString(json(reqRes).path("id").asText());
            assertThat(decideStaffRegrade(
                            asUser(manager, "manager", Permissions.GRADING_MANAGE),
                            caseId,
                            Decision.APPROVE,
                            graderB,
                            null,
                            json(reqRes).path("version").asLong())
                    .getResponse().getStatus()).isEqualTo(200);

            // Reopened draft for B keeps 0.0417 and 0.0833, rubric[].max stays 0.0417 and 0.0833
            JsonNode detail = json(getGradingDetail(
                    asUser(graderB, "graderB", Permissions.GRADING_MODIFY), essayItem.getId()));
            assertThat(detail.path("rubric")).hasSize(2);
            assertThat(new BigDecimal(detail.path("rubric").get(0).path("max").asText())).isEqualByComparingTo("0.0417");
            assertThat(new BigDecimal(detail.path("rubric").get(1).path("max").asText())).isEqualByComparingTo("0.0833");
            assertThat(detail.path("activeGrade").path("state").asText()).isEqualTo(EssayGradeState.DRAFT.name());
            assertThat(new BigDecimal(detail.path("activeGrade").path("criteria").get(0).path("points").asText()))
                    .isEqualByComparingTo("0.0417");
            assertThat(new BigDecimal(detail.path("activeGrade").path("criteria").get(1).path("points").asText()))
                    .isEqualByComparingTo("0.0833");

            // Invalid 5-decimal step 0.04175 -> 422 ESSAY_CRITERIA_INVALID
            MvcResult badStep = finalizeWithCriteria(
                    graderB,
                    essayItem.getId(),
                    List.of(
                            new EssayCriterionInput("c1", new BigDecimal("0.04175"), null),
                            new EssayCriterionInput("c2", new BigDecimal("0.08325"), null)),
                    new BigDecimal("0.1250"),
                    "Sai bước điểm");
            assertThat(badStep.getResponse().getStatus()).isEqualTo(422);
            assertThat(json(badStep).path("code").asText()).isEqualTo("ESSAY_CRITERIA_INVALID");

            // Valid re-finalize 0.0417 + 0.0833 = 0.1250 -> 200
            MvcResult okRefinalize = finalizeWithCriteria(
                    graderB,
                    essayItem.getId(),
                    List.of(
                            new EssayCriterionInput("c1", new BigDecimal("0.0417"), "Giữ ý 1"),
                            new EssayCriterionInput("c2", new BigDecimal("0.0833"), "Giữ ý 2")),
                    new BigDecimal("0.1250"),
                    "Chốt lại thành công");
            assertThat(okRefinalize.getResponse().getStatus()).isEqualTo(200);
        } finally {
            saveSnapshot(essayItem, origSnap);
        }
    }

    private MvcResult finalizeWithCriteria(
            UUID graderId, UUID itemId, List<EssayCriterionInput> criteria, BigDecimal points, String comment)
            throws Exception {
        return mockMvc.perform(post("/api/v1/admin/grading/items/{id}/finalize", itemId)
                        .with(asUser(graderId, "grader", Permissions.GRADING_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new FinalizeEssayRequest(null, criteria, points, comment))))
                .andReturn();
    }

    private ObjectNode loadSnapshot(AttemptItem item) {
        return questionSourcePort
                .loadVersions(List.of(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo())))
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
