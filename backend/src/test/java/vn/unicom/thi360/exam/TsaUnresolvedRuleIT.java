package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.UnresolvedNode;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;

@Transactional
class TsaUnresolvedRuleIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalog;

    @Test
    void tsaCreatesReadsPutsAndReloadsSourceRuleWithOnlyUnresolved() throws Exception {
        MapidRule templateRule = new MapidRule("src-unres", MapidRuleType.SOURCE, null, List.of(),
                null, null, null, List.of(new UnresolvedNode("2D1", "Hàm số")));
        List<ExamPart> templateParts = List.of(TsaStructureFixtures.partOf("p-unr", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("sec-unr", 40, null, null, MapidMode.MATRIX,
                        List.of(templateRule), SectionLayout.CUSTOM, TsaStructureFixtures.mathSection().blocks())));

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String templateCode = "TSA_UNR_" + suffix;
        jdbc.update("""
                UPDATE exam.exam_template SET is_default = false
                WHERE kind_code = 'TSA' AND scope = 'SUBJECT' AND subject_code = 'TOAN' AND build_mode = 'STANDARD'
                """);
        TsaStructureFixtures.insertTemplate(jdbc, templateCode, "TSA", "SUBJECT", null, "TOAN",
                "PER_PART", 60, new BigDecimal("40"), true,
                new ExamStructureCodec(mapper).writeString(new ExamStructureDocument(templateParts)));

        String createBody = mapper.createObjectNode()
                .put("kind", "TSA")
                .put("scope", "SUBJECT")
                .put("subjectCode", "TOAN")
                .put("code", "TSA-UNR-" + suffix)
                .put("name", "TSA unresolved rule")
                .toString();
        String createdJson = mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode created = mapper.readTree(createdJson);
        assertThat(created.path("templateCode").asText()).isEqualTo(templateCode);
        UUID examId = UUID.fromString(created.path("id").asText());

        JsonNode initialRead = structure(examId);
        JsonNode initialRule = initialRead.path("parts").get(0).path("sections").get(0).path("mapidRules").get(0);
        assertThat(initialRule.path("nodeIds")).isEmpty();
        assertThat(initialRule.path("unresolved")).hasSize(1);
        assertThat(initialRule.path("unresolved").get(0).path("code").asText()).isEqualTo("2D1");
        assertThat(initialRule.path("unresolved").get(0).path("name").asText()).isEqualTo("Hàm số");

        MapidRule updatedRule = new MapidRule("src-unres", MapidRuleType.SOURCE, null, List.of(), null, null, null,
                List.of(new UnresolvedNode("2D1", "Hàm số"), new UnresolvedNode("2H5", "Khối đa diện")));
        List<ExamPart> updatedParts = List.of(TsaStructureFixtures.partOf("p-unr", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("sec-unr", 40, null, null, MapidMode.MATRIX,
                        List.of(updatedRule), SectionLayout.CUSTOM, TsaStructureFixtures.mathSection().blocks())));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                initialRead.path("revision").asLong(), updatedParts).andExpect(status().isOk());

        JsonNode afterPut = structure(examId);
        JsonNode putRule = afterPut.path("parts").get(0).path("sections").get(0).path("mapidRules").get(0);
        assertThat(putRule.path("nodeIds")).isEmpty();
        assertThat(putRule.path("unresolved")).extracting(node -> node.path("code").asText())
                .containsExactly("2D1", "2H5");

        List<ExamPart> clearedParts = List.of(TsaStructureFixtures.partOf("p-unr", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("sec-unr", 40, null, null, MapidMode.ALL,
                        List.of(), SectionLayout.CUSTOM, TsaStructureFixtures.mathSection().blocks())));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                afterPut.path("revision").asLong(), clearedParts).andExpect(status().isOk());

        long revBeforeReload = structure(examId).path("revision").asLong();
        String reloadBody = mapper.createObjectNode()
                .put("templateCode", templateCode)
                .put("confirmReplace", true)
                .put("overviewPolicy", "USE_TEMPLATE")
                .put("expectedRevision", revBeforeReload)
                .toString();
        mockMvc.perform(post("/api/v1/admin/exams/{id}/structure/template", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reloadBody))
                .andExpect(status().isOk());

        JsonNode reloadedSection = structure(examId).path("parts").get(0).path("sections").get(0);
        assertThat(reloadedSection.path("mapidMode").asText()).isEqualTo("MATRIX");
        JsonNode reloadedRule = reloadedSection.path("mapidRules").get(0);
        assertThat(reloadedRule.path("nodeIds")).isEmpty();
        assertThat(reloadedRule.path("unresolved")).hasSize(1);
        assertThat(reloadedRule.path("unresolved").get(0).path("code").asText()).isEqualTo("2D1");
        assertThat(reloadedRule.path("unresolved").get(0).path("name").asText()).isEqualTo("Hàm số");
    }

    @Test
    void tsaRejectsRuleWithNeitherNodeIdsNorUnresolved() throws Exception {
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40"));
        List<ExamPart> baseParts = List.of(TsaStructureFixtures.partOf("p-base", 1, "Toán", 60,
                TsaStructureFixtures.mathSection()));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                structure(examId).path("revision").asLong(), baseParts).andExpect(status().isOk());

        long revBefore = revisionOf(examId);
        String hashBefore = hashOf(examId);

        MapidRule emptyRule = new MapidRule("empty-src", MapidRuleType.SOURCE, null, List.of(),
                null, null, null, List.of());
        List<ExamPart> invalidParts = List.of(TsaStructureFixtures.partOf("p-base", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("sec-toan", 40, null, null, MapidMode.MATRIX,
                        List.of(emptyRule), SectionLayout.CUSTOM, TsaStructureFixtures.mathSection().blocks())));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        revBefore, invalidParts)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("STRUCTURE_FIELD_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("sections.mapidRules"));

        assertThat(revisionOf(examId)).isEqualTo(revBefore);
        assertThat(hashOf(examId)).isEqualTo(hashBefore);
    }

    @Test
    void nonTsaKindRejectsUnresolvedAndStillRejectsRuleWithoutNodeIds() throws Exception {
        UUID activeNode = catalog.listActiveGroupItems("KNOWLEDGE").getFirst().id();
        UUID examId = TsaStructureFixtures.insertExam(jdbc, "bca", "SUBJECT", null, "TOAN",
                "SHARED", 60, new BigDecimal("40"));
        ExamSection baseSection = TsaStructureFixtures.mathSection("sec-bca", 40, null, null,
                MapidMode.ALL, List.of(), null, TsaStructureFixtures.mathSection().blocks());
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        structure(examId).path("revision").asLong(),
                        List.of(TsaStructureFixtures.partOf("p-bca", 1, "Toán", 60, baseSection)))
                .andExpect(status().isOk());

        long revBefore = revisionOf(examId);
        String hashBefore = hashOf(examId);

        List<MapidRule> rejectedRules = List.of(
                new MapidRule("only-unres", MapidRuleType.SOURCE, null, List.of(), null, null, null,
                        List.of(new UnresolvedNode("2D1", "Hàm số"))),
                new MapidRule("both", MapidRuleType.SOURCE, null, List.of(activeNode), null, null, null,
                        List.of(new UnresolvedNode("2D1", "Hàm số"))),
                new MapidRule("neither", MapidRuleType.SOURCE, null, List.of(), null, null, null, List.of())
        );

        for (MapidRule rule : rejectedRules) {
            ExamSection badSection = TsaStructureFixtures.mathSection("sec-bca", 40, null, null,
                    MapidMode.MATRIX, List.of(rule), null, TsaStructureFixtures.mathSection().blocks());
            TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                            revBefore, List.of(TsaStructureFixtures.partOf("p-bca", 1, "Toán", 60, badSection)))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value("STRUCTURE_FIELD_INVALID"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("sections.mapidRules"));
            assertThat(revisionOf(examId)).as(rule.id() + " revision").isEqualTo(revBefore);
            assertThat(hashOf(examId)).as(rule.id() + " structure_hash").isEqualTo(hashBefore);
        }
    }

    private JsonNode structure(UUID examId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private long revisionOf(UUID examId) {
        return jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
    }

    private String hashOf(UUID examId) {
        return jdbc.queryForObject("SELECT structure_hash FROM exam.exam_structure WHERE exam_id = ?",
                String.class, examId);
    }
}
