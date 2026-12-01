package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ItemShape;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.domain.UnresolvedNode;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class TsaStructureFieldsIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalog;

    @Test
    void everyNewStructureFieldSurvivesPutGetDuplicateAndReloadAndExactQuotaOmitsNewKeys() throws Exception {
        UUID knowledgeNode = catalog.listActiveGroupItems("KNOWLEDGE").getFirst().id();
        String mathBlock1Id = "toan-p1";
        QuestionBlock mathBlock1 = TsaStructureFixtures.percentBlock(mathBlock1Id, "Câu đơn chọn một",
                QuestionType.SINGLE_CHOICE, new BigDecimal("40"), null,
                new ItemShape(null, null, null, null, null, List.of(4)));
        QuestionBlock mathBlock2 = TsaStructureFixtures.percentBlock("toan-p2", "Câu đơn đúng sai",
                QuestionType.TRUE_FALSE, new BigDecimal("60"), null,
                new ItemShape(null, null, null, null, List.of(3, 4), null));
        AnswerQuotas mathQuotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("40")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("60"))
        ));
        MapidRule mathUnresolvedRule = new MapidRule("math-src", MapidRuleType.SOURCE, mathBlock1Id,
                List.of(), null, null, null, List.of(new UnresolvedNode("2D1", "Hàm số")));
        ExamSection mathSection = TsaStructureFixtures.mathSection("sec-toan", 40, null, mathQuotas,
                MapidMode.MATRIX, List.of(mathUnresolvedRule), SectionLayout.CUSTOM, List.of(mathBlock1, mathBlock2));

        ExamSection readingSection = TsaStructureFixtures.readingSection();

        List<TopicMatrixRow> physicsTopicMatrix = List.of(
                new TopicMatrixRow("tm-ly-1", "Động học", "G10", List.of(knowledgeNode), List.of(),
                        List.of(new TopicMatrixRow.Cell("NB", 1), new TopicMatrixRow.Cell("TH", 1)),
                        QuotaEnforcement.REQUIRED),
                new TopicMatrixRow("tm-ly-2", "Vật lí nhiệt", "G12", List.of(),
                        List.of(new UnresolvedNode("LY12-851", "Khí lí tưởng")),
                        List.of(new TopicMatrixRow.Cell("VD", 1)), QuotaEnforcement.REFERENCE)
        );
        AnswerQuotas physicsQuotas = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("6")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                        AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)
        ));
        ExamSection physicsSection = TsaStructureFixtures.scienceSection("sec-ly", "LY", 14, physicsQuotas,
                null, List.of(), physicsTopicMatrix);

        List<ExamPart> parts = List.of(
                TsaStructureFixtures.partOf("p1", 1, "Tư duy Toán học", 60, mathSection),
                TsaStructureFixtures.partOf("p2", 2, "Tư duy Đọc hiểu", 30, readingSection),
                TsaStructureFixtures.partOf("p3", 3, "Tư duy Khoa học", 60,
                        physicsSection, TsaStructureFixtures.scienceSection("HOA"),
                        TsaStructureFixtures.scienceSection("SINH"))
        );

        UUID examId = TsaStructureFixtures.insertFullExam(jdbc, 150, new BigDecimal("100"));
        long initialRev = structure(examId).path("revision").asLong();
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                initialRev, parts).andExpect(status().isOk());

        JsonNode afterGet = structure(examId);
        assertFullFieldsIntact(afterGet, knowledgeNode, true);

        JsonNode storedParts = mapper.readTree(jdbc.queryForObject(
                "SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?", String.class, examId)).path("parts");
        JsonNode storedMathItems = storedParts.get(0).path("sections").get(0).path("answerQuotas").path("items");
        assertThat(storedMathItems).hasSize(2);
        for (JsonNode item : storedMathItems) {
            assertThat(item.has("operator")).isFalse();
            assertThat(item.has("answerFormats")).isFalse();
        }
        JsonNode storedPhysicsItems = storedParts.get(2).path("sections").get(0).path("answerQuotas").path("items");
        assertThat(storedPhysicsItems.get(0).has("operator")).isFalse();
        assertThat(storedPhysicsItems.get(0).has("answerFormats")).isFalse();
        assertThat(storedPhysicsItems.get(1).path("operator").asText()).isEqualTo("AT_LEAST");
        assertThat(texts(storedPhysicsItems.get(1).path("answerFormats")))
                .containsExactlyInAnyOrder("INTEGER", "DECIMAL", "FRACTION");

        UUID copyId = duplicate(examId, "TSA Copy");
        JsonNode copyStructure = structure(copyId);
        assertFullFieldsIntact(copyStructure, knowledgeNode, false);
        JsonNode copyTopicMatrix = copyStructure.path("parts").get(2).path("sections").get(0).path("topicMatrix");
        String copyRow1Id = copyTopicMatrix.get(0).path("id").asText();
        String copyRow2Id = copyTopicMatrix.get(1).path("id").asText();
        assertThat(copyRow1Id).isNotBlank().isNotEqualTo("tm-ly-1").isNotEqualTo(copyRow2Id);
        assertThat(copyRow2Id).isNotBlank().isNotEqualTo("tm-ly-2");
        String copyBlock1Id = copyStructure.path("parts").get(0).path("sections").get(0)
                .path("blocks").get(0).path("id").asText();
        assertThat(copyBlock1Id).isNotBlank().isNotEqualTo(mathBlock1Id);
        assertThat(copyStructure.path("parts").get(0).path("sections").get(0)
                .path("mapidRules").get(0).path("groupId").asText()).isEqualTo(copyBlock1Id);

        String templateCode = "TSA_FLD_" + examId.toString().substring(0, 8);
        TsaStructureFixtures.insertTemplate(jdbc, templateCode, "TSA", "FULL", null, null,
                "PER_PART", 150, new BigDecimal("100"), false,
                new ExamStructureCodec(mapper).writeString(new ExamStructureDocument(parts)));
        long beforeClearRev = afterGet.path("revision").asLong();
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                beforeClearRev, TsaStructureFixtures.fullParts()).andExpect(status().isOk());
        long beforeReloadRev = structure(examId).path("revision").asLong();
        reloadTemplate(examId, templateCode, beforeReloadRev).andExpect(status().isOk());

        assertFullFieldsIntact(structure(examId), knowledgeNode, true);
    }

    @Test
    void positionLayoutAndPositionRowFieldsSurvivePutGetDuplicateAndReload() throws Exception {
        QuestionBlock pos1 = TsaStructureFixtures.positionBlock("pos-1", "Vị trí 1",
                QuestionType.SINGLE_CHOICE, "Hàm số", new ItemShape(null, null, null, 4, null, null));
        QuestionBlock pos2 = TsaStructureFixtures.positionBlock("pos-2", "Vị trí 2",
                QuestionType.MATCHING, "Tổng hợp", null);
        ExamSection section = TsaStructureFixtures.mathSection("sec-pos", 2, null, null,
                null, List.of(), SectionLayout.POSITION, List.of(pos1, pos2));
        List<ExamPart> parts = List.of(TsaStructureFixtures.partOf("p-pos", 1, "Toán vị trí", 60, section));

        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("2"));
        long rev = structure(examId).path("revision").asLong();
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                rev, parts).andExpect(status().isOk());

        assertPositionFields(structure(examId));

        UUID copyId = duplicate(examId, "TSA Position Copy");
        assertPositionFields(structure(copyId));

        String templateCode = "TSA_POS_" + examId.toString().substring(0, 8);
        TsaStructureFixtures.insertTemplate(jdbc, templateCode, "TSA", "SUBJECT", null, "TOAN",
                "PER_PART", 60, new BigDecimal("2"), false,
                new ExamStructureCodec(mapper).writeString(new ExamStructureDocument(parts)));
        ExamSection customSection = TsaStructureFixtures.mathSection("sec-custom", 2, null, null, null, List.of(),
                SectionLayout.CUSTOM, List.of(
                        TsaStructureFixtures.singleBlock("b-custom", "Câu đơn", QuestionType.SINGLE_CHOICE, 2)));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                structure(examId).path("revision").asLong(),
                List.of(TsaStructureFixtures.partOf("p-pos", 1, "Toán vị trí", 60, customSection)))
                .andExpect(status().isOk());
        reloadTemplate(examId, templateCode, structure(examId).path("revision").asLong())
                .andExpect(status().isOk());

        assertPositionFields(structure(examId));
    }

    @Test
    void openApiDocumentsNewOptionalStructureProperties() throws Exception {
        String raw = mockMvc.perform(get("/v3/api-docs").with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode schemas = mapper.readTree(raw).path("components").path("schemas");

        JsonNode answerQuota = schemas.path("AnswerQuota");
        assertThat(answerQuota.path("properties").has("operator")).isTrue();
        assertThat(answerQuota.path("properties").has("answerFormats")).isTrue();
        assertThat(texts(answerQuota.path("required"))).doesNotContain("operator", "answerFormats");

        JsonNode questionBlock = schemas.path("QuestionBlock");
        assertThat(questionBlock.path("properties").has("questionPercent")).isTrue();
        assertThat(texts(questionBlock.path("required"))).doesNotContain("questionPercent");
    }

    private void assertFullFieldsIntact(JsonNode doc, UUID knowledgeNode, boolean checkOriginalRowIds) {
        JsonNode mathSec = doc.path("parts").get(0).path("sections").get(0);
        assertThat(mathSec.path("layoutMode").asText()).isEqualTo("CUSTOM");
        assertThat(mathSec.path("blocks").get(0).path("questionPercent").decimalValue())
                .isEqualByComparingTo("40");
        assertThat(mathSec.path("blocks").get(0).path("questionCount").isNull()).isTrue();
        assertThat(mathSec.path("blocks").get(0).path("itemShape").path("optionsIn"))
                .extracting(JsonNode::asInt).containsExactly(4);
        assertThat(mathSec.path("blocks").get(1).path("questionPercent").decimalValue())
                .isEqualByComparingTo("60");
        assertThat(mathSec.path("blocks").get(1).path("itemShape").path("statementsIn"))
                .extracting(JsonNode::asInt).containsExactly(3, 4);

        JsonNode mathRule = mathSec.path("mapidRules").get(0);
        assertThat(mathRule.path("nodeIds")).isEmpty();
        assertThat(mathRule.path("unresolved")).hasSize(1);
        assertThat(mathRule.path("unresolved").get(0).path("code").asText()).isEqualTo("2D1");
        assertThat(mathRule.path("unresolved").get(0).path("name").asText()).isEqualTo("Hàm số");

        JsonNode mathQuotas = mathSec.path("answerQuotas").path("items");
        assertThat(mathQuotas).hasSize(2);
        assertThat(mathQuotas.get(0).has("operator")).isFalse();
        assertThat(mathQuotas.get(0).has("answerFormats")).isFalse();
        assertThat(mathQuotas.get(1).has("operator")).isFalse();
        assertThat(mathQuotas.get(1).has("answerFormats")).isFalse();

        JsonNode readingBlock = doc.path("parts").get(1).path("sections").get(0).path("blocks").get(0);
        JsonNode childConditions = readingBlock.path("childConditions");
        assertThat(childConditions).hasSize(10);
        assertThat(childConditions.get(0).path("difficultyCode").asText()).isEqualTo("TH");
        assertThat(childConditions.get(0).path("label").asText()).isEqualTo("Ý chính, chủ đề của bài/đoạn");
        assertThat(childConditions.get(2).path("difficultyCode").asText()).isEqualTo("TH");
        assertThat(childConditions.get(2).path("itemShape").path("statementsIn"))
                .extracting(JsonNode::asInt).containsExactly(3, 4);
        assertThat(childConditions.get(9).path("difficultyCode").asText()).isEqualTo("VD");
        assertThat(childConditions.get(9).path("label").asText()).isEqualTo("Hoàn thành đoạn tóm tắt");

        JsonNode physicsSec = doc.path("parts").get(2).path("sections").get(0);
        JsonNode physicsBlock = physicsSec.path("blocks").get(0);
        assertThat(physicsBlock.path("setCountRange").path("min").asInt()).isEqualTo(2);
        assertThat(physicsBlock.path("setCountRange").path("max").asInt()).isEqualTo(3);
        assertThat(physicsBlock.path("setSizeRange").path("min").asInt()).isEqualTo(3);
        assertThat(physicsBlock.path("setSizeRange").path("max").asInt()).isEqualTo(5);

        JsonNode physicsQuotas = physicsSec.path("answerQuotas").path("items");
        assertThat(physicsQuotas.get(0).has("operator")).isFalse();
        assertThat(physicsQuotas.get(0).has("answerFormats")).isFalse();
        assertThat(physicsQuotas.get(1).path("operator").asText()).isEqualTo("AT_LEAST");
        assertThat(texts(physicsQuotas.get(1).path("answerFormats")))
                .containsExactlyInAnyOrder("INTEGER", "DECIMAL", "FRACTION");

        JsonNode topicMatrix = physicsSec.path("topicMatrix");
        assertThat(topicMatrix).hasSize(2);
        if (checkOriginalRowIds) {
            assertThat(topicMatrix.get(0).path("id").asText()).isEqualTo("tm-ly-1");
            assertThat(topicMatrix.get(1).path("id").asText()).isEqualTo("tm-ly-2");
        }
        assertThat(topicMatrix.get(0).path("gradeCode").asText()).isEqualTo("G10");
        assertThat(texts(topicMatrix.get(0).path("nodeIds"))).containsExactly(knowledgeNode.toString());
        assertThat(topicMatrix.get(0).path("cells")).hasSize(2);
        assertThat(topicMatrix.get(0).path("cells").get(0).path("difficultyCode").asText()).isEqualTo("NB");
        assertThat(topicMatrix.get(0).path("cells").get(0).path("count").asInt()).isEqualTo(1);
        assertThat(topicMatrix.get(0).path("enforcement").asText()).isEqualTo("REQUIRED");

        assertThat(topicMatrix.get(1).path("gradeCode").asText()).isEqualTo("G12");
        assertThat(topicMatrix.get(1).path("nodeIds")).isEmpty();
        assertThat(topicMatrix.get(1).path("unresolved").get(0).path("code").asText()).isEqualTo("LY12-851");
        assertThat(topicMatrix.get(1).path("unresolved").get(0).path("name").asText()).isEqualTo("Khí lí tưởng");
        assertThat(topicMatrix.get(1).path("cells").get(0).path("difficultyCode").asText()).isEqualTo("VD");
        assertThat(topicMatrix.get(1).path("cells").get(0).path("count").asInt()).isEqualTo(1);
        assertThat(topicMatrix.get(1).path("enforcement").asText()).isEqualTo("REFERENCE");
    }

    private void assertPositionFields(JsonNode doc) {
        JsonNode section = doc.path("parts").get(0).path("sections").get(0);
        assertThat(section.path("layoutMode").asText()).isEqualTo("POSITION");
        JsonNode blocks = section.path("blocks");
        assertThat(blocks).hasSize(2);
        assertThat(blocks.get(0).path("positionRow").asBoolean()).isTrue();
        assertThat(blocks.get(0).path("topicLabel").asText()).isEqualTo("Hàm số");
        assertThat(blocks.get(1).path("positionRow").asBoolean()).isTrue();
        assertThat(blocks.get(1).path("topicLabel").asText()).isEqualTo("Tổng hợp");
    }

    private JsonNode structure(UUID examId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private UUID duplicate(UUID examId, String name) throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/exams/{id}/duplicate", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.createObjectNode().put("name", name).toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return UUID.fromString(mapper.readTree(body).path("id").asText());
    }

    private ResultActions reloadTemplate(UUID examId, String templateCode,
            long expectedRevision) throws Exception {
        String body = mapper.createObjectNode()
                .put("templateCode", templateCode)
                .put("confirmReplace", true)
                .put("overviewPolicy", "USE_TEMPLATE")
                .put("expectedRevision", expectedRevision)
                .toString();
        return mockMvc.perform(post("/api/v1/admin/exams/{id}/structure/template", examId)
                .with(asUser(Permissions.EXAM_MODIFY))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asText()));
        return values;
    }
}
