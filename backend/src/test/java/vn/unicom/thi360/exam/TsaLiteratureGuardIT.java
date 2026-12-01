package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;

@Transactional
class TsaLiteratureGuardIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;

    @Test
    void tsaAddingReadingRowKeepsScaleAtTwenty() throws Exception {
        UUID examId = createTsaReadingBase();
        assertThat(examMaxScore(examId)).isEqualByComparingTo("20");

        JsonNode before = structure(examId);
        ObjectNode part = (ObjectNode) before.path("parts").get(0).deepCopy();
        ObjectNode section = (ObjectNode) part.path("sections").get(0);
        ArrayNode blocks = (ArrayNode) section.path("blocks");
        QuestionBlock extraRow = TsaStructureFixtures.readingSetBlock("van-3", "Đọc hiểu thêm", 1, 5);
        blocks.add(mapper.valueToTree(extraRow));
        adjustSectionAndPartCounts(part, section, 5, new BigDecimal("5"));

        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                before.path("revision").asLong(), mapper.createArrayNode().add(part)).andExpect(status().isOk());

        assertThat(examMaxScore(examId)).isEqualByComparingTo("20");
    }

    @Test
    void tsaRemovingReadingRowKeepsScaleAtTwenty() throws Exception {
        UUID examId = createTsaReadingBase();
        assertThat(examMaxScore(examId)).isEqualByComparingTo("20");

        JsonNode before = structure(examId);
        ObjectNode part = (ObjectNode) before.path("parts").get(0).deepCopy();
        ObjectNode section = (ObjectNode) part.path("sections").get(0);
        ArrayNode blocks = (ArrayNode) section.path("blocks");
        blocks.remove(1);
        adjustSectionAndPartCounts(part, section, -10, new BigDecimal("-10"));

        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                before.path("revision").asLong(), mapper.createArrayNode().add(part)).andExpect(status().isOk());

        assertThat(examMaxScore(examId)).isEqualByComparingTo("20");
    }

    @Test
    void tsaReloadingTemplateAfterCountEditRequiresOverviewConfirmAndKeepsEdited() throws Exception {
        ExamPart templatePart = TsaStructureFixtures.partOf("p-van", 1, "Đọc hiểu", 30, tsaReadingBaseSection());
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String templateCode = "TSA_VAN_" + suffix;
        jdbc.update("""
                UPDATE exam.exam_template SET is_default = false
                WHERE kind_code = 'TSA' AND scope = 'SUBJECT' AND subject_code = 'VAN' AND build_mode = 'STANDARD'
                """);
        TsaStructureFixtures.insertTemplate(jdbc, templateCode, "TSA", "SUBJECT", null, "VAN",
                "PER_PART", 30, new BigDecimal("20"), true,
                new ExamStructureCodec(mapper).writeString(new ExamStructureDocument(List.of(templatePart))));

        UUID examId = createExam(mapper.createObjectNode()
                .put("kind", "TSA")
                .put("scope", "SUBJECT")
                .put("subjectCode", "VAN")
                .put("durationMinutes", 30)
                .put("code", "TSA-VAN-" + suffix)
                .put("name", "TSA VAN Guard"));

        JsonNode before = structure(examId);
        ObjectNode editedPart = (ObjectNode) before.path("parts").get(0).deepCopy();
        ObjectNode editedSection = (ObjectNode) editedPart.path("sections").get(0);
        adjustSectionAndPartCounts(editedPart, editedSection, 2, BigDecimal.ZERO);

        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                before.path("revision").asLong(), mapper.createArrayNode().add(editedPart)).andExpect(status().isOk());

        long revAfterEdit = structure(examId).path("revision").asLong();
        String conflictBody = reloadTemplate(examId, templateCode, revAfterEdit, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXAM_OVERVIEW_CONFIRM"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode conflict = mapper.readTree(conflictBody);
        JsonNode currentRows = null;
        for (JsonNode fieldError : conflict.path("fieldErrors")) {
            if ("overview.current".equals(fieldError.path("field").asText())) {
                currentRows = mapper.readTree(fieldError.path("message").asText());
                break;
            }
        }
        assertThat(currentRows).isNotNull();
        boolean hasVanCount22 = false;
        for (JsonNode row : currentRows) {
            if ("VAN".equals(row.path("subjectCode").asText()) && row.path("questionCount").asInt() == 22) {
                hasVanCount22 = true;
            }
        }
        assertThat(hasVanCount22).isTrue();

        reloadTemplate(examId, templateCode, revAfterEdit, "KEEP_EDITED").andExpect(status().isOk());
        JsonNode reloaded = structure(examId);
        assertThat(reloaded.path("parts").get(0).path("questionCount").asInt()).isEqualTo(22);
        assertThat(reloaded.path("parts").get(0).path("sections").get(0).path("questionCount").asInt()).isEqualTo(22);
    }

    @Test
    void bcaAddingEssayRowMovesScaleFromTwentyFiveToFifty() throws Exception {
        UUID examId = createBcaVanExam();
        assertThat(examMaxScore(examId)).isEqualByComparingTo("25");

        addEssayRow(examId, 25);

        assertThat(examMaxScore(examId)).isEqualByComparingTo("50");
    }

    @Test
    void bcaRemovingAddedEssayRowMovesScaleBackFromFiftyToTwentyFive() throws Exception {
        UUID examId = createBcaVanExam();
        addEssayRow(examId, 25);
        assertThat(examMaxScore(examId)).isEqualByComparingTo("50");

        JsonNode before = structure(examId);
        ObjectNode part = (ObjectNode) before.path("parts").get(0).deepCopy();
        ObjectNode section = (ObjectNode) part.path("sections").get(0);
        ArrayNode blocks = (ArrayNode) section.path("blocks");
        assertThat(blocks).hasSize(2);
        blocks.remove(1);
        adjustSectionAndPartCounts(part, section, -1, new BigDecimal("-25"));

        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                before.path("revision").asLong(), mapper.createArrayNode().add(part)).andExpect(status().isOk());

        assertThat(examMaxScore(examId)).isEqualByComparingTo("25");
    }

    @Test
    void bcaReloadingTemplateAfterCountEditDoesNotPromptOverviewConfirmForVan() throws Exception {
        UUID examId = createBcaVanExam();

        JsonNode before = structure(examId);
        ObjectNode part = (ObjectNode) before.path("parts").get(0).deepCopy();
        ObjectNode section = (ObjectNode) part.path("sections").get(0);
        adjustSectionAndPartCounts(part, section, 2, BigDecimal.ZERO);

        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                before.path("revision").asLong(), mapper.createArrayNode().add(part)).andExpect(status().isOk());

        long revAfterEdit = structure(examId).path("revision").asLong();
        reloadTemplate(examId, "BCA_SUBJECT_VAN", revAfterEdit, null).andExpect(status().isOk());

        JsonNode reloaded = structure(examId);
        assertThat(reloaded.path("parts").get(0).path("questionCount").asInt()).isEqualTo(1);
        assertThat(reloaded.path("parts").get(0).path("sections").get(0).path("questionCount").asInt()).isEqualTo(1);
    }

    private UUID createTsaReadingBase() throws Exception {
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "VAN", 30, new BigDecimal("20"));
        ExamPart part = TsaStructureFixtures.partOf("p-van", 1, "Đọc hiểu", 30, tsaReadingBaseSection());
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                structure(examId).path("revision").asLong(), List.of(part)).andExpect(status().isOk());
        return examId;
    }

    private static ExamSection tsaReadingBaseSection() {
        return TsaStructureFixtures.readingSection("sec-van", 20, null, List.of(), List.of(
                TsaStructureFixtures.readingSetBlock("van-1", "Đọc hiểu 1", 1, 10),
                TsaStructureFixtures.readingSetBlock("van-2", "Đọc hiểu 2", 1, 10)
        ));
    }

    private UUID createBcaVanExam() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return createExam(mapper.createObjectNode()
                .put("kind", "BCA")
                .put("scope", "SUBJECT")
                .put("subjectCode", "VAN")
                .put("durationMinutes", 60)
                .put("code", "BCA-VAN-" + suffix)
                .put("name", "BCA VAN Control"));
    }

    private void addEssayRow(UUID examId, int points) throws Exception {
        JsonNode before = structure(examId);
        ObjectNode part = (ObjectNode) before.path("parts").get(0).deepCopy();
        ObjectNode section = (ObjectNode) part.path("sections").get(0);
        ((ArrayNode) section.path("blocks")).addObject()
                .put("name", "Essay " + UUID.randomUUID())
                .put("questionType", "ESSAY")
                .put("questionCount", 1)
                .put("requiredPointsPerQuestion", points);
        adjustSectionAndPartCounts(part, section, 1, BigDecimal.valueOf(points));

        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                before.path("revision").asLong(), mapper.createArrayNode().add(part)).andExpect(status().isOk());
    }

    private UUID createExam(ObjectNode requestBody) throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return UUID.fromString(mapper.readTree(body).path("id").asText());
    }

    private ResultActions reloadTemplate(UUID examId, String templateCode, long expectedRevision,
            String overviewPolicy) throws Exception {
        ObjectNode body = mapper.createObjectNode()
                .put("templateCode", templateCode)
                .put("confirmReplace", true)
                .put("expectedRevision", expectedRevision);
        if (overviewPolicy != null) {
            body.put("overviewPolicy", overviewPolicy);
        }
        return mockMvc.perform(post("/api/v1/admin/exams/{id}/structure/template", examId)
                .with(asUser(Permissions.EXAM_MODIFY))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    private JsonNode structure(UUID examId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private BigDecimal examMaxScore(UUID examId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/admin/exams/{id}", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body).path("maxScore").decimalValue();
    }

    private static void adjustSectionAndPartCounts(ObjectNode part, ObjectNode section,
            int questionDelta, BigDecimal pointsDelta) {
        section.put("questionCount", section.path("questionCount").asInt() + questionDelta);
        for (String field : List.of("questionCount", "questionCountOnPaper", "questionCountRequired")) {
            if (part.hasNonNull(field)) {
                part.put(field, part.path(field).asInt() + questionDelta);
            }
        }
        if (part.hasNonNull("maxPoints") && pointsDelta.signum() != 0) {
            part.put("maxPoints", part.path("maxPoints").decimalValue().add(pointsDelta));
        }
    }
}
