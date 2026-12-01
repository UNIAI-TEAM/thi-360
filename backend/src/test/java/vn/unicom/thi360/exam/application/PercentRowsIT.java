package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.application.structure.KindCheckRules;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindProfile;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MapidComparator;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaBasis;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.solver.PathResult;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SolvePath;
import vn.unicom.thi360.exam.domain.solver.SolveStatus;
import vn.unicom.thi360.exam.infrastructure.ExamKindProfileRepository;
import vn.unicom.thi360.exam.infrastructure.ExamRepository;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** AC-1: PUT thật bài TSA có dòng tỷ lệ, kiểm GET positionRange và ExamCheckRules trên bản đã lưu. */
@Transactional
class PercentRowsIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalog;
    @Autowired private ExamRepository examRepository;
    @Autowired private ExamKindProfileRepository profileRepository;
    @Autowired private KindCheckRules kindCheckRules;
    @Autowired private EntityManager entityManager;

    @Test
    void percentRowsResolvePositionRangesRowDifficultyAndMatrixFromOrderAfterRealPut() throws Exception {
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("9"));

        BlockMatrix subjectMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(new MatrixDimensionValue("NB", BigDecimal.valueOf(5)),
                        new MatrixDimensionValue("TH", BigDecimal.valueOf(4))),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        BlockMatrix nbAll = percentDifficultyMatrix("NB");
        BlockMatrix thAll = percentDifficultyMatrix("TH");

        QuestionBlock r1 = TsaStructureFixtures.percentBlock("r1", "Một lựa chọn",
                QuestionType.SINGLE_CHOICE, new BigDecimal("50"), nbAll, null);
        QuestionBlock r2 = TsaStructureFixtures.percentBlock("r2", "Trả lời ngắn",
                QuestionType.SHORT_ANSWER, new BigDecimal("50"), thAll, null);

        ExamSection firstOrder = TsaStructureFixtures.mathSection("sec-toan", 9, subjectMatrix, null,
                null, List.of(), SectionLayout.CUSTOM, List.of(r1, r2));
        ExamPart partFirst = TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60, firstOrder);

        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                structure(examId).path("revision").asLong(), List.of(partFirst)).andExpect(status().isOk());

        JsonNode savedFirst = structure(examId);
        JsonNode blocksFirst = savedFirst.path("parts").get(0).path("sections").get(0).path("blocks");
        assertPositionRange(blocksFirst.get(0), "r1", 1, 5);
        assertPositionRange(blocksFirst.get(1), "r2", 6, 9);

        ExamCheckRules rulesFirst = rulesOnStoredDocument(examId);
        assertThat(rulesFirst.unrepresentable()).noneMatch(i -> "MAPID_RULE_CONFLICT".equals(i.path("code").asText()));
        List<ObjectNode> pathFirst = rulesFirst.path(pathResult("sec-toan", 9));
        assertThat(pathFirst).extracting(i -> i.path("code").asText())
                .doesNotContain("SECTION_TOTAL_MISMATCH", "MATRIX_TOTAL_MISMATCH",
                        SectionRowDifficulty.CODE);

        ExamSection swappedOrder = TsaStructureFixtures.mathSection("sec-toan", 9, subjectMatrix, null,
                null, List.of(), SectionLayout.CUSTOM, List.of(r2, r1));
        ExamPart partSwapped = TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60, swappedOrder);

        long revisionBeforeSwap = savedFirst.path("revision").asLong();
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        revisionBeforeSwap, List.of(partSwapped))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fieldErrors[0].code").value("SECTION_ROW_DIFFICULTY_MISMATCH"));
        assertThat(structure(examId).path("revision").asLong()).isEqualTo(revisionBeforeSwap);

        ExamStructureCodec codec = new ExamStructureCodec(mapper);
        ExamStructureDocument swappedDoc = new ExamStructureDocument(List.of(partSwapped));
        jdbc.update("UPDATE exam.exam_structure SET parts = ?::jsonb, exam_quotas = ?::jsonb WHERE exam_id = ?",
                codec.writeParts(swappedDoc).toString(), codec.writeQuotas(swappedDoc.examQuotas()).toString(), examId);
        entityManager.clear();

        JsonNode savedSwapped = structure(examId);
        JsonNode blocksSwapped = savedSwapped.path("parts").get(0).path("sections").get(0).path("blocks");
        assertPositionRange(blocksSwapped.get(0), "r2", 1, 5);
        assertPositionRange(blocksSwapped.get(1), "r1", 6, 9);

        List<ObjectNode> pathSwapped = rulesOnStoredDocument(examId).path(pathResult("sec-toan", 9));
        List<ObjectNode> rowDifficultyIssues = pathSwapped.stream()
                .filter(i -> SectionRowDifficulty.CODE.equals(i.path("code").asText())).toList();
        assertThat(rowDifficultyIssues).hasSize(2);
        assertThat(rowDifficultyIssues).anySatisfy(i -> {
            assertThat(i.path("difficultyCode").asText()).isEqualTo("NB");
            assertThat(i.path("required").asInt()).isEqualTo(5);
            assertThat(i.path("available").asInt()).isEqualTo(4);
        });
        assertThat(rowDifficultyIssues).anySatisfy(i -> {
            assertThat(i.path("difficultyCode").asText()).isEqualTo("TH");
            assertThat(i.path("required").asInt()).isEqualTo(4);
            assertThat(i.path("available").asInt()).isEqualTo(5);
        });
    }

    @Test
    void percentRowsFeedRowMatrixDenominatorAndMapidBudgetFromSavedStructure() throws Exception {
        List<CatalogItemView> knowledge = catalog.listActiveGroupItems("KNOWLEDGE");
        assertThat(knowledge).isNotEmpty();
        UUID nodeId = knowledge.getFirst().id();

        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("9"));
        BlockMatrix countFive = countDifficultyMatrix("NB", 5);
        BlockMatrix countFour = countDifficultyMatrix("TH", 4);
        QuestionBlock r1 = TsaStructureFixtures.percentBlock("r1", "Dòng 1",
                QuestionType.SINGLE_CHOICE, new BigDecimal("50"), countFive, null);
        QuestionBlock r2 = TsaStructureFixtures.percentBlock("r2", "Dòng 2",
                QuestionType.SHORT_ANSWER, new BigDecimal("50"), countFour, null);
        MapidRule exactFiveOnR2 = new MapidRule("cap-r2", MapidRuleType.COUNT, "r2", List.of(nodeId),
                MapidComparator.EXACT, 5, null);

        ExamSection firstOrder = TsaStructureFixtures.mathSection("sec-toan", 9, null, null,
                MapidMode.MATRIX, List.of(exactFiveOnR2), SectionLayout.CUSTOM, List.of(r1, r2));
        ExamPart partFirst = TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60, firstOrder);

        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                structure(examId).path("revision").asLong(), List.of(partFirst)).andExpect(status().isOk());

        ExamCheckRules rulesFirst = rulesOnStoredDocument(examId);
        List<ObjectNode> mapidConflicts = rulesFirst.unrepresentable().stream()
                .filter(i -> "MAPID_RULE_CONFLICT".equals(i.path("code").asText())).toList();
        assertThat(mapidConflicts).singleElement().satisfies(issue -> {
            assertThat(issue.path("conflictKind").asText()).isEqualTo("GROUP_MINIMUM_ABOVE_GROUP_UNITS");
            assertThat(issue.path("blockId").asText()).isEqualTo("r2");
            assertThat(issue.path("required").asInt()).isEqualTo(5);
            assertThat(issue.path("available").asInt()).isEqualTo(4);
        });
        assertThat(rulesFirst.path(pathResult("sec-toan", 9))).extracting(i -> i.path("code").asText())
                .doesNotContain("SECTION_TOTAL_MISMATCH", "MATRIX_TOTAL_MISMATCH");

        ExamSection swappedOrder = TsaStructureFixtures.mathSection("sec-toan", 9, null, null,
                MapidMode.MATRIX, List.of(exactFiveOnR2), SectionLayout.CUSTOM, List.of(r2, r1));
        ExamPart partSwapped = TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60, swappedOrder);

        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                structure(examId).path("revision").asLong(), List.of(partSwapped)).andExpect(status().isOk());

        ExamCheckRules rulesSwapped = rulesOnStoredDocument(examId);
        assertThat(rulesSwapped.unrepresentable()).noneMatch(i -> "MAPID_RULE_CONFLICT".equals(i.path("code").asText()));
        List<ObjectNode> pathSwapped = rulesSwapped.path(pathResult("sec-toan", 9));
        assertThat(pathSwapped).extracting(i -> i.path("code").asText()).doesNotContain("SECTION_TOTAL_MISMATCH");
        List<ObjectNode> matrixMismatches = pathSwapped.stream()
                .filter(i -> "MATRIX_TOTAL_MISMATCH".equals(i.path("code").asText())).toList();
        assertThat(matrixMismatches).hasSize(2);
        assertThat(matrixMismatches).anySatisfy(i -> {
            assertThat(i.path("blockId").asText()).isEqualTo("r2");
            assertThat(i.path("required").asInt()).isEqualTo(5);
            assertThat(i.path("available").asInt()).isEqualTo(4);
        });
        assertThat(matrixMismatches).anySatisfy(i -> {
            assertThat(i.path("blockId").asText()).isEqualTo("r1");
            assertThat(i.path("required").asInt()).isEqualTo(4);
            assertThat(i.path("available").asInt()).isEqualTo(5);
        });
    }

    private ExamCheckRules rulesOnStoredDocument(UUID examId) {
        String partsJson = jdbc.queryForObject(
                "SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?", String.class, examId);
        ExamStructureDocument doc = new ExamStructureCodec(mapper).read(partsJson);
        Exam exam = examRepository.findById(examId).orElseThrow();
        ExamKindStructureRules rules = profileRepository.findById(exam.getKindItemId())
                .map(ExamKindProfile::getStructureRules).orElse(null);
        ExamCheckRules.KindHook hook = new ExamCheckRules.KindHook(kindCheckRules,
                ExamContext.of(exam, "TSA", "TOAN"), rules);
        return new ExamCheckRules(mapper, exam, doc, Map.of(), Map.of(),
                ExamCheckRules.TemplateFacts.NONE, "TSA", hook);
    }

    private JsonNode structure(UUID examId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private static PathResult pathResult(String sectionId, int count) {
        return new PathResult(SolvePath.of(0, List.of(new SectionOnPath("TOAN", sectionId, count, null, List.of()))),
                SolveStatus.VALID, null, null, null, List.of(), List.of(), null);
    }

    private static BlockMatrix percentDifficultyMatrix(String code) {
        return new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(), List.of(),
                List.of(new MatrixDimensionValue(code, BigDecimal.valueOf(100))),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
    }

    private static BlockMatrix countDifficultyMatrix(String code, int count) {
        return new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(new MatrixDimensionValue(code, BigDecimal.valueOf(count))),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
    }

    private static void assertPositionRange(JsonNode block, String expectedId, int from, int to) {
        assertThat(block.path("id").asText()).isEqualTo(expectedId);
        assertThat(block.path("positionRange").path("from").asInt()).isEqualTo(from);
        assertThat(block.path("positionRange").path("to").asInt()).isEqualTo(to);
    }
}
