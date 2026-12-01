package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.application.ContentReferenceService;
import vn.unicom.thi360.identity.spi.Permissions;

@Transactional
class ExamKindProfileIT extends AbstractIntegrationTest {
    private static final String TSA_ID = "00000000-0000-7000-8400-000000000110";
    private static final String EXPECTED_TSA_STRUCTURE_RULES = """
            { "maxBlocksPerPart": 60, "topicMatrixMaxRows": 20, "pointsPerQuestion": 1,
              "answerTypes": ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
              "unitShapes": { "SINGLE_CHOICE": { "options": [4] }, "TRUE_FALSE": { "statements": [3, 4] } },
              "childDifficultyFullCoverage": true, "rowDifficultyGateOnSave": true,
              "positionRowSubjects": ["TOAN"], "rowPercentSubjects": ["TOAN"], "mapidUnresolvedAllowed": true,
              "sections": {
                "LY":   { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 14, "PART": 14 } },
                "HOA":  { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 13, "PART": 13 } },
                "SINH": { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 13, "PART": 13 } } } }
            """;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;
    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private CatalogLookup catalogLookup;

    @AfterEach
    void clearCache() {
        redisTemplate.delete(List.of(ContentReferenceService.CACHE_KEY, "exam:content-reference:v3"));
    }

    @Test
    void profileUpdateRequiresCatalogPermissionAndCurrentRevision() throws Exception {
        String id = "00000000-0000-7000-8200-000000000101";
        long revision = jdbc.queryForObject(
                "SELECT revision FROM exam.exam_kind_profile WHERE exam_item_id=?::uuid", Long.class, id);
        String url = "/api/v1/admin/exam-kinds/" + id + "/profile";
        String body = """
                {"scopes":["FULL","PART"],"templateBy":"KIND","timing":"PER_PART",
                 "maxScore":150,"practiceScoring":"RAW","expectedRevision":%d}
                """.formatted(revision);
        mockMvc.perform(put(url).header("Origin", "http://localhost:3001")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put(url).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(put(url).with(asUser(Permissions.CATALOG_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mockMvc.perform(put(url).with(asUser(Permissions.CATALOG_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("EXAM_REVISION_CONFLICT"));
    }

    @Test
    void listExamKindsAndContentReferenceReturnTenKindsWithStructureRulesOnlyOnTsa() throws Exception {
        redisTemplate.delete(ContentReferenceService.CACHE_KEY);
        redisTemplate.opsForValue().set("exam:content-reference:v3", """
                {"catalogRevision":%d,"subjects":[],"grades":[],"difficulties":[],"tags":[],"examKinds":[],
                 "combinations":[],"competencies":[],"knowledgeTree":[],"taskTypes":[],"questionTypes":[]}
                """.formatted(catalogLookup.revision()));

        JsonNode expectedRules = mapper.readTree(EXPECTED_TSA_STRUCTURE_RULES);

        JsonNode kinds = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exam-kinds")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertExamKindsPayload(kinds, expectedRules);

        for (int attempt = 0; attempt < 2; attempt++) {
            JsonNode ref = mapper.readTree(mockMvc.perform(get("/api/v1/admin/content-reference")
                            .with(asUser(Permissions.EXAM_VIEW)))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertExamKindsPayload(ref.path("examKinds"), expectedRules);
        }
    }

    @Test
    void putTsaProfileNeverChangesOrClearsStructureRulesAndForbiddenReturns403() throws Exception {
        String url = "/api/v1/admin/exam-kinds/" + TSA_ID + "/profile";
        long rev0 = readProfileRevision(TSA_ID);
        JsonNode beforeRules = mapper.readTree(readStructureRulesJson(TSA_ID));

        String forbiddenBody = """
                {"scopes":["FULL","PART","SUBJECT"],"templateBy":"KIND","timing":"PER_PART",
                 "maxScore":150,"practiceScoring":"RAW","expectedRevision":%d,
                 "structureRules":{"maxBlocksPerPart":99}}
                """.formatted(rev0);
        mockMvc.perform(put(url).with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(forbiddenBody))
                .andExpect(status().isForbidden());
        assertThat(readProfileRevision(TSA_ID)).isEqualTo(rev0);
        assertThat(mapper.readTree(readStructureRulesJson(TSA_ID))).isEqualTo(beforeRules);

        String withExtraRules = """
                {"scopes":["FULL","PART","SUBJECT"],"templateBy":"KIND","timing":"PER_PART",
                 "maxScore":120,"practiceScoring":"RAW","expectedRevision":%d,
                 "structureRules":{"maxBlocksPerPart":1}}
                """.formatted(rev0);
        JsonNode updatedWithExtra = mapper.readTree(mockMvc.perform(put(url).with(asUser(Permissions.CATALOG_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(withExtraRules))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(updatedWithExtra.path("structureRules")).isEqualTo(beforeRules);
        entityManager.flush();
        entityManager.clear();
        assertThat(mapper.readTree(readStructureRulesJson(TSA_ID))).isEqualTo(beforeRules);

        long rev1 = readProfileRevision(TSA_ID);
        String withNullRules = """
                {"scopes":["FULL","PART","SUBJECT"],"templateBy":"KIND","timing":"PER_PART",
                 "maxScore":100,"practiceScoring":"RAW","expectedRevision":%d,
                 "structureRules":null}
                """.formatted(rev1);
        mockMvc.perform(put(url).with(asUser(Permissions.CATALOG_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(withNullRules))
                .andExpect(status().isOk());
        entityManager.flush();
        entityManager.clear();
        assertThat(mapper.readTree(readStructureRulesJson(TSA_ID))).isEqualTo(beforeRules);

        long rev2 = readProfileRevision(TSA_ID);
        String withoutRulesField = """
                {"scopes":["FULL","PART","SUBJECT"],"templateBy":"KIND","timing":"PER_PART",
                 "maxScore":100,"practiceScoring":"RAW","expectedRevision":%d}
                """.formatted(rev2);
        mockMvc.perform(put(url).with(asUser(Permissions.CATALOG_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON).content(withoutRulesField))
                .andExpect(status().isOk());
        entityManager.flush();
        entityManager.clear();
        assertThat(mapper.readTree(readStructureRulesJson(TSA_ID))).isEqualTo(beforeRules);

        JsonNode kindsAfter = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exam-kinds")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertExamKindsPayload(kindsAfter, beforeRules);
    }

    private void assertExamKindsPayload(JsonNode kinds, JsonNode expectedTsaRules) {
        assertThat(kinds).hasSize(10);
        List<String> codes = new ArrayList<>();
        Map<String, JsonNode> byCode = new LinkedHashMap<>();
        for (JsonNode kind : kinds) {
            String code = kind.path("code").asText();
            codes.add(code);
            byCode.put(code, kind);
        }
        assertThat(codes).containsExactly(
                "HSA", "QDA", "BCA", "VACT", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT", "TSA");

        for (String code : List.of("HSA", "QDA", "BCA", "VACT", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT")) {
            assertThat(byCode.get(code).has("structureRules")).as("%s omits structureRules", code).isFalse();
        }
        JsonNode tsa = byCode.get("TSA");
        assertThat(tsa.has("structureRules")).isTrue();
        assertThat(tsa.path("structureRules")).isEqualTo(expectedTsaRules);
        assertThat(tsa.path("templateBy").asText()).isEqualTo("KIND");
        assertThat(tsa.path("timing").asText()).isEqualTo("PER_PART");
        assertThat(tsa.path("maxScore").decimalValue()).isEqualByComparingTo(new BigDecimal("100"));
        assertThat(tsa.path("practiceScoring").asText()).isEqualTo("RAW");
        assertThat(tsa.path("profileSet").asBoolean()).isTrue();
        List<String> scopes = new ArrayList<>();
        tsa.path("scopes").forEach(s -> scopes.add(s.asText()));
        assertThat(scopes).containsExactly("FULL", "PART", "SUBJECT");
    }

    private long readProfileRevision(String examItemId) {
        return jdbc.queryForObject(
                "SELECT revision FROM exam.exam_kind_profile WHERE exam_item_id = ?::uuid",
                Long.class, examItemId);
    }

    private String readStructureRulesJson(String examItemId) {
        return jdbc.queryForObject(
                "SELECT structure_rules::text FROM exam.exam_kind_profile WHERE exam_item_id = ?::uuid",
                String.class, examItemId);
    }
}
