package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.Permissions;

@Transactional
class SptTemplatesIT extends AbstractIntegrationTest {

    private record ExpectedTemplate(
            String subjectCode,
            int totalQuestions,
            int essayQuestions,
            String maxScore,
            List<String> partMaxPoints,
            String summary) {
    }

    private static final Map<String, ExpectedTemplate> EXPECTED = new LinkedHashMap<>();
    static {
        EXPECTED.put("SPT_MATH_2025", new ExpectedTemplate(
                "TOAN", 25, 3, "10", List.of("4", "2", "4"),
                "25 câu, thang 10 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_LY_2025", new ExpectedTemplate(
                "LY", 21, 2, "9", List.of("3", "3", "3"),
                "21 câu, thang 9 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_HOA_2025", new ExpectedTemplate(
                "HOA", 27, 1, "9", List.of("5", "2", "2"),
                "27 câu, thang 9 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_SINH_2025", new ExpectedTemplate(
                "SINH", 22, 3, "10", List.of("3", "3", "4"),
                "22 câu, thang 10 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_SU_2025", new ExpectedTemplate(
                "SU", 25, 3, "10", List.of("5", "5"),
                "25 câu, thang 10 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_DIA_2025", new ExpectedTemplate(
                "DIA", 20, 1, "8", List.of("3", "3", "2"),
                "20 câu, thang 8 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_ECON_LAW_2025", new ExpectedTemplate(
                "ECON_LAW", 21, 2, "9", List.of("4", "5"),
                "21 câu, thang 9 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_TECH_INDUSTRY_2025", new ExpectedTemplate(
                "TECH_INDUSTRY", 24, 2, "9", List.of("4", "2", "3"),
                "24 câu, thang 9 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_TECH_AGRICULTURE_2025", new ExpectedTemplate(
                "TECH_AGRICULTURE", 24, 2, "9", List.of("4", "2", "3"),
                "24 câu, thang 9 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_VAN_2025", new ExpectedTemplate(
                "VAN", 12, 2, "5", java.util.Arrays.asList("3", null),
                "12 câu, thang 5 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_ANH_2025", new ExpectedTemplate(
                "ANH", 33, 1, "9", List.of("4.5", "2.5", "2"),
                "33 câu, thang 9 điểm (điểm tự luận tạm tính)."));
        EXPECTED.put("SPT_INFORMATICS_2025", new ExpectedTemplate(
                "INFORMATICS", 25, 3, "10", List.of("5", "5"),
                "25 câu, thang 10 điểm (điểm tự luận tạm tính)."));
    }

    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void everySptStandardTemplateCarriesRealScalePartMaxPointsAndUpdatedSummary() throws Exception {
        JsonNode all = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exam-templates")
                        .param("kind", "SPT")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        Map<String, JsonNode> standard = new LinkedHashMap<>();
        JsonNode review = null;
        for (JsonNode tpl : all) {
            if ("STANDARD".equals(tpl.path("buildMode").asText())) {
                standard.put(tpl.path("code").asText(), tpl);
            } else if ("REVIEW".equals(tpl.path("buildMode").asText())) {
                review = tpl;
            }
        }

        assertThat(standard.keySet()).containsExactlyInAnyOrderElementsOf(EXPECTED.keySet());
        assertThat(review).as("SPT_REVIEW exists and stays untouched").isNotNull();
        assertThat(review.path("maxScore").isNull()).isTrue();
        assertThat(review.path("summary").isNull()).isTrue();

        for (var entry : EXPECTED.entrySet()) {
            String code = entry.getKey();
            ExpectedTemplate exp = entry.getValue();
            JsonNode tpl = standard.get(code);
            assertThat(tpl.path("subjectCode").asText()).as(code).isEqualTo(exp.subjectCode());
            assertThat(tpl.path("maxScore").decimalValue()).as("%s maxScore", code)
                    .isEqualByComparingTo(exp.maxScore());
            assertThat(tpl.path("summary").asText()).as("%s summary", code).isEqualTo(exp.summary());

            JsonNode parts = tpl.path("structure").path("parts");
            assertThat(parts).as("%s parts count", code).hasSize(exp.partMaxPoints().size());
            int essayCount = 0;
            for (int i = 0; i < parts.size(); i++) {
                JsonNode part = parts.get(i);
                String expectedPartMax = exp.partMaxPoints().get(i);
                if (expectedPartMax == null) {
                    assertThat(part.hasNonNull("maxPoints")).as("%s part %d maxPoints", code, i).isFalse();
                } else {
                    assertThat(part.path("maxPoints").decimalValue()).as("%s part %d maxPoints", code, i)
                            .isEqualByComparingTo(expectedPartMax);
                }
                for (JsonNode section : part.path("sections")) {
                    for (JsonNode block : section.path("blocks")) {
                        if ("ESSAY".equals(block.path("questionType").asText())) {
                            essayCount += block.path("questionCount").asInt();
                        }
                    }
                }
            }
            assertThat(essayCount).as("%s essay count", code).isEqualTo(exp.essayQuestions());
        }
    }

    @Test
    void everySptTemplateCreatesAnExamPassingPrePublishPointsChecks() throws Exception {
        var rows = jdbc.queryForList("""
                SELECT code, scope, subject_code
                FROM exam.exam_template
                WHERE kind_code = 'SPT' AND build_mode = 'STANDARD' AND active
                ORDER BY code
                """);
        assertThat(rows).hasSize(EXPECTED.size());

        for (var row : rows) {
            String code = (String) row.get("code");
            String scope = (String) row.get("scope");
            String subjectCode = (String) row.get("subject_code");
            ExpectedTemplate exp = EXPECTED.get(code);
            assertThat(exp).as("unexpected SPT template %s", code).isNotNull();

            ObjectNode create = mapper.createObjectNode()
                    .put("kind", "SPT")
                    .put("scope", scope)
                    .put("subjectCode", subjectCode)
                    .put("buildMode", "STANDARD")
                    .put("name", "SPT check " + subjectCode)
                    .put("code", "SPT-CHK-" + UUID.randomUUID().toString().substring(0, 8))
                    .put("durationMinutes", 90);
            JsonNode created = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                            .with(asUser(Permissions.EXAM_MODIFY))
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(create.toString()))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString());

            assertThat(created.path("templateCode").asText()).as(code).isEqualTo(code);
            assertThat(created.path("questionCount").asInt()).as("%s questionCount", code)
                    .isEqualTo(exp.totalQuestions());
            assertThat(created.path("maxScore").decimalValue()).as("%s exam maxScore", code)
                    .isEqualByComparingTo(new BigDecimal(exp.maxScore()));

            String base = "/api/v1/admin/exams/" + created.path("id").asText();
            JsonNode check = mapper.readTree(mockMvc.perform(post(base + "/check")
                            .with(asUser(Permissions.EXAM_MODIFY)))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString());

            JsonNode pointsGroup = findGroup(check, "POINTS");
            assertThat(pointsGroup).as("%s POINTS group", code).isNotNull();
            assertThat(pointsGroup.path("status").asText()).as("%s POINTS status: %s", code, pointsGroup)
                    .isEqualTo("PASS");
            assertThat(pointsGroup.path("issues")).as("%s POINTS issues", code).isEmpty();

            List<String> allIssueCodes = check.path("groups").findValuesAsText("code");
            assertThat(allIssueCodes).as("%s check issue codes", code)
                    .doesNotContain("POINTS_TOTAL_MISMATCH", "PART_POINTS_MISMATCH");
            assertThat(allIssueCodes).as("%s check warns manual grading", code)
                    .contains("MANUAL_GRADING_REQUIRED");
            assertThat(Set.copyOf(allIssueCodes)).doesNotContain("PART_EMPTY", "PART_TOTAL_MISMATCH",
                    "PATH_TOTAL_MISMATCH", "SECTION_TOTAL_MISMATCH");
        }
    }

    private static JsonNode findGroup(JsonNode check, String group) {
        for (JsonNode g : check.path("groups")) {
            if (group.equals(g.path("group").asText())) return g;
        }
        return null;
    }
}
