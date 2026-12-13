package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashSet;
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
class ExamTemplateSaveIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    private final Set<String> withoutMinutes = new LinkedHashSet<>();

    /**
     * D-13 (UNI-3254): các mẫu từng có nhóm tự luận chưa khai điểm riêng nay đưa nhóm vào đề với điểm mặc định
     * 1 điểm/câu của kỳ thi trong khi giữ nguyên max_score phần trắc nghiệm; nên check báo POINTS_TOTAL_MISMATCH.
     */
    private static final Set<String> UNSPECIFIED_ESSAY_SCALE_TEMPLATES = Set.of(
            "SP2E_VAN_2026", "HSCA_SUBJECT_VAN",
            "SPT_MATH_2025", "SPT_LY_2025", "SPT_HOA_2025", "SPT_SINH_2025", "SPT_SU_2025", "SPT_DIA_2025",
            "SPT_ECON_LAW_2025", "SPT_TECH_INDUSTRY_2025", "SPT_TECH_AGRICULTURE_2025",
            "SPT_VAN_2025", "SPT_ANH_2025", "SPT_INFORMATICS_2025");

    @Test
    void eachStandardTemplateCanBeLoadedSavedAndChecked() throws Exception {
        var templates = jdbc.queryForList("""
                select code, kind_code, scope, part_code, subject_code, build_mode, active,
                       structure::text as document
                from exam.exam_template where build_mode = 'STANDARD' and active order by code
                """);
        // Retired templates (active = false, e.g. VACT_PART_THINKING since V202612071510) stay only for old exams.
        assertThat(templates).isNotEmpty();
        Set<String> failures = new LinkedHashSet<>();
        for (var template : templates) {
            String code = (String) template.get("code");
            try {
                checkTemplate(template, failures);
            } catch (AssertionError | Exception failure) {
                failures.add(code + ": " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
            }
        }
        assertThat(failures).as("template save/check failures").isEmpty();
        assertThat(withoutMinutes).as("templates reported for parts without minutes")
                .isNotEmpty()
                .containsExactlyInAnyOrderElementsOf(templates.stream().map(t -> (String) t.get("code"))
                        .filter(code -> code.startsWith("TSA_SUBJECT_")).toList());
    }


    private void checkTemplate(Map<String, Object> template, Set<String> failures) throws Exception {
            String code = (String) template.get("code");
            assertThat(template.get("active")).as("%s must be loadable", code).isEqualTo(true);
            ObjectNode create = mapper.createObjectNode()
                    .put("kind", (String) template.get("kind_code"))
                    .put("scope", (String) template.get("scope"))
                    .put("name", "Template check")
                    .put("code", "T-" + UUID.randomUUID().toString().substring(0, 8))
                    .put("durationMinutes", 60);
            create.put("buildMode", (String) template.get("build_mode"));
            if (template.get("part_code") != null) create.put("partCode", (String) template.get("part_code"));
            if (template.get("subject_code") != null) create.put("subjectCode", (String) template.get("subject_code"));
            if (template.get("subject_code") == null && "SUBJECT".equals(template.get("scope"))) create.put("subjectCode", "TOAN");
            String created = mockMvc.perform(post("/api/v1/admin/exams")
                            .with(asUser(Permissions.EXAM_MODIFY))
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON).content(create.toString()))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
            JsonNode exam = mapper.readTree(created);
            String base = "/api/v1/admin/exams/" + exam.path("id").asText();
            ObjectNode load = mapper.createObjectNode().put("templateCode", code)
                    .put("confirmReplace", true).put("expectedRevision", exam.path("revision").asLong());
            String loaded = mockMvc.perform(post(base + "/structure/template")
                            .with(asUser(Permissions.EXAM_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON).content(load.toString()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            JsonNode structure = mapper.readTree(loaded);
            ObjectNode update = mapper.createObjectNode().put("expectedRevision", structure.path("revision").asLong());
            // Like the exam duration above: a per-part template may leave a part without minutes (ExamPart omits the
            // null key). Kinds with check rules (TSA) report that until the author fills it in (D-101); only then give
            // those parts minutes so the rest is checked. Kinds without the rule keep today's path.
            boolean partWithoutMinutes = "PER_PART".equals(exam.path("timing").asText())
                    && structure.path("parts").valueStream().anyMatch(part -> !part.hasNonNull("durationMinutes"));
            if (partWithoutMinutes) {
                JsonNode before = mapper.readTree(mockMvc.perform(post(base + "/check").with(asUser(Permissions.EXAM_MODIFY)))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
                List<JsonNode> missing = before.findValues("issues").stream().flatMap(JsonNode::valueStream)
                        .filter(issue -> "EXAM_DURATION_REQUIRED".equals(issue.path("code").asText())).toList();
                if (!missing.isEmpty()) {
                    assertThat(missing).as("%s without part minutes", code).allSatisfy(issue -> {
                        assertThat(issue.path("group").asText()).isEqualTo("STRUCTURE");
                        assertThat(issue.path("severity").asText()).isEqualTo("ERROR");
                        assertThat(issue.path("field").asText()).isEqualTo("durationMinutes");
                    });
                    withoutMinutes.add(code);
                    structure.path("parts").forEach(part -> {
                        if (!part.hasNonNull("durationMinutes")) ((ObjectNode) part).put("durationMinutes", 60);
                    });
                }
            }
            update.set("parts", structure.path("parts"));
            update.set("examQuotas", structure.path("examQuotas"));
            mockMvc.perform(put(base + "/structure").with(asUser(Permissions.EXAM_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON).content(update.toString()))
                    .andExpect(status().isOk());
            String readBack = mockMvc.perform(get(base + "/structure").with(asUser(Permissions.EXAM_VIEW)))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(readBack).as("%s has no omitted key", code).doesNotContain("\"omitted\"");
            String checked = mockMvc.perform(post(base + "/check").with(asUser(Permissions.EXAM_MODIFY)))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            JsonNode result = mapper.readTree(checked);
            for (JsonNode issueList : result.findValues("issues")) {
                for (JsonNode issue : issueList) {
                    if ("POINTS_TOTAL_MISMATCH".equals(issue.path("code").asText())
                            && !UNSPECIFIED_ESSAY_SCALE_TEMPLATES.contains(code)) {
                        failures.add(code + " points issue: " + issue);
                    }
                    // SET_SHORTAGE reports bank availability, not set configuration.
                    if ("SET_SHORTAGE".equals(issue.path("code").asText())) continue;
                    if (Set.of("STRUCTURE", "QUESTION_SET").contains(issue.path("group").asText())
                            && "ERROR".equals(issue.path("severity").asText())) {
                        failures.add(code + " configuration issue: " + issue);
                    }
                }
            }
    }

}
