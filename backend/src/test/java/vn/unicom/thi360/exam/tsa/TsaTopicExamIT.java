package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.errors;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.issues;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.ExamListingFixture;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ItemShape;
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
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.DevTsaContract;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.NumberedQuestion;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.support.PublishedExamSetSupport;

/**
 * T18 AC-7: TSA AC 13 (count and decimal percent variants), resolvedQuotas snapshot,
 * 20-seed generation inside the Function branch with external trap questions present,
 * and R-16 P10-8 sensitivity at check and publish.
 */
class TsaTopicExamIT extends AbstractIntegrationTest {
    private static final Map<String, Integer> EXPECTED_GRADES = Map.of("G10", 2, "G11", 3, "G12", 5);
    private static final Map<String, Integer> EXPECTED_LEVELS = Map.of("NB", 1, "TH", 4, "VD", 4, "VDC", 1);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.useDatabase(registry, POSTGRES);
    }

    @Autowired private ApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private PaperSolverPort solver;

    @BeforeEach
    void build() {
        PublishedExamSetSupport.ensureBuilt(context);
    }

    @Test
    void tsaAc13TopicExamCountMatrixChecksPublishesAndGenerates20SeedsInsideFunctionBranchOnly() throws Exception {
        DevTsaContract contract = TsaPaperReader.loadDevTsaContract(mapper);
        UUID functionBranchId = TsaPaperReader.lookupKnowledgeId(jdbc, contract.functionBranch());
        String functionBranchPath = TsaPaperReader.lookupKnowledgePath(jdbc, functionBranchId);
        assertDevSourceHasTrapMathQuestionsOutsideBranch(functionBranchPath);

        List<UUID> createdExams = new ArrayList<>();
        List<String> idempotencyKeys = new ArrayList<>();
        try {
            UUID examId = TsaPaperReader.createExamViaApi(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                    "SUBJECT", null, "TOAN", "TSA-AC13-CNT", 30, BigDecimal.valueOf(40), idempotencyKeys);
            createdExams.add(examId);

            String detailRaw = mockMvc.perform(get("/api/v1/admin/exams/{id}", examId)
                            .with(asUser(Permissions.EXAM_VIEW)))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(mapper.readTree(detailRaw).path("templateCode").asText()).isEqualTo("TSA_SUBJECT_TOAN");

            JsonNode initial = TsaPaperReader.getStructure(mockMvc, mapper, asUser(Permissions.EXAM_VIEW), examId);
            String partId = initial.path("parts").get(0).path("id").asText();
            String sectionId = initial.path("parts").get(0).path("sections").get(0).path("id").asText();
            long rev = initial.path("revision").asLong();

            BlockMatrix staleTemplateMatrix = new BlockMatrix(
                    MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                    List.of(
                            new MatrixDimensionValue("G10", BigDecimal.valueOf(6)),
                            new MatrixDimensionValue("G11", BigDecimal.valueOf(15)),
                            new MatrixDimensionValue("G12", BigDecimal.valueOf(19))),
                    List.of(
                            new MatrixDimensionValue("NB", BigDecimal.valueOf(4)),
                            new MatrixDimensionValue("TH", BigDecimal.valueOf(17)),
                            new MatrixDimensionValue("VD", BigDecimal.valueOf(14)),
                            new MatrixDimensionValue("VDC", BigDecimal.valueOf(5))),
                    List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
            List<QuestionBlock> custom10Blocks = List.of(
                    shapedBlock("b-sc", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 6),
                    shapedBlock("b-sa", "Điền đáp án", QuestionType.SHORT_ANSWER, 3),
                    shapedBlock("b-tf", "Đúng/Sai", QuestionType.TRUE_FALSE, 1));

            ExamSection mismatched = TsaStructureFixtures.mathSection(
                    sectionId, 10, staleTemplateMatrix, null, MapidMode.ALL, List.of(),
                    SectionLayout.CUSTOM, custom10Blocks);
            TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, rev,
                    List.of(TsaStructureFixtures.partOf(partId, 1, "Toán", 30, mismatched)))
                    .andExpect(status().isOk());

            JsonNode mismatchCheck = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(mismatchCheck.path("status").asText()).isEqualTo("INVALID");
            List<JsonNode> matrixMismatches = issues(mismatchCheck, "SUBJECT_MATRIX_TOTAL_MISMATCH");
            assertThat(matrixMismatches).anySatisfy(issue -> {
                assertThat(issue.path("dimension").asText()).isEqualTo("GRADE");
                assertThat(issue.path("required").asInt()).isEqualTo(10);
                assertThat(issue.path("available").asInt()).isEqualTo(40);
            });
            assertThat(matrixMismatches).anySatisfy(issue -> {
                assertThat(issue.path("dimension").asText()).isEqualTo("DIFFICULTY");
                assertThat(issue.path("required").asInt()).isEqualTo(10);
                assertThat(issue.path("available").asInt()).isEqualTo(40);
            });

            ExamListingFixture.fill(jdbc, examId);
            TsaPaperReader.publish(mockMvc, mapper, asUser(Permissions.EXAM_PUBLISH), jdbc, examId, idempotencyKeys)
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("PATH_NOT_VALID"));

            long revBeforePatch = jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
            ObjectNode patchScore = mapper.createObjectNode()
                    .put("expectedRevision", revBeforePatch)
                    .put("maxScore", 10);
            mockMvc.perform(patch("/api/v1/admin/exams/{id}", examId)
                            .with(asUser(Permissions.EXAM_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(patchScore.toString()))
                    .andExpect(status().isOk());

            long revBeforePut = jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
            BlockMatrix countMatrix = new BlockMatrix(
                    MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                    List.of(
                            new MatrixDimensionValue("G10", BigDecimal.valueOf(2)),
                            new MatrixDimensionValue("G11", BigDecimal.valueOf(3)),
                            new MatrixDimensionValue("G12", BigDecimal.valueOf(5))),
                    List.of(
                            new MatrixDimensionValue("NB", BigDecimal.valueOf(1)),
                            new MatrixDimensionValue("TH", BigDecimal.valueOf(4)),
                            new MatrixDimensionValue("VD", BigDecimal.valueOf(4)),
                            new MatrixDimensionValue("VDC", BigDecimal.valueOf(1))),
                    List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
            MapidRule branchSource = new MapidRule(
                    "src-ham-so", MapidRuleType.SOURCE, null, List.of(functionBranchId), null, null, null);
            ExamSection fixed = TsaStructureFixtures.mathSection(
                    sectionId, 10, countMatrix, null, MapidMode.MATRIX, List.of(branchSource),
                    SectionLayout.CUSTOM, custom10Blocks);
            TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, revBeforePut,
                    List.of(TsaStructureFixtures.partOf(partId, 1, "Toán", 30, fixed)))
                    .andExpect(status().isOk());
            TsaPaperReader.confirmScoringReview(
                    mockMvc, mapper, asUser(Permissions.EXAM_VIEW, Permissions.EXAM_MODIFY), examId);

            JsonNode validCheck = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(validCheck.path("status").asText()).as(validCheck.toPrettyString()).isEqualTo("VALID");
            assertThat(errors(validCheck)).isEmpty();

            TsaPaperReader.publish(mockMvc, mapper, asUser(Permissions.EXAM_PUBLISH), jdbc, examId, idempotencyKeys)
                    .andExpect(status().isOk());
            assertThat(jdbc.queryForObject(
                    "SELECT state FROM exam.exam_version WHERE exam_id = ? AND version_no = 1",
                    String.class, examId)).isEqualTo("SERVING");

            JsonNode publishedParts = mapper.readTree(jdbc.queryForObject(
                    "SELECT parts::text FROM exam.exam_version WHERE exam_id = ? AND version_no = 1",
                    String.class, examId)).path("parts");
            for (JsonNode block : publishedParts.get(0).path("sections").get(0).path("blocks")) {
                assertThat(block.path("positionRow").asBoolean(false)).isFalse();
            }

            assertGeneratedBranchPapersAcross20Seeds(examId, partId, functionBranchId);
        } finally {
            createdExams.forEach(id -> TsaPaperReader.deleteExam(jdbc, id));
            TsaPaperReader.deleteIdempotencyKeys(jdbc, idempotencyKeys);
        }
    }

    @Test
    void tsaAc13TopicExamPercentMatrixResolvesToCountInCheckAndSnapshotAndGenerates20Seeds() throws Exception {
        DevTsaContract contract = TsaPaperReader.loadDevTsaContract(mapper);
        UUID functionBranchId = TsaPaperReader.lookupKnowledgeId(jdbc, contract.functionBranch());

        List<UUID> createdExams = new ArrayList<>();
        List<String> idempotencyKeys = new ArrayList<>();
        try {
            UUID examId = TsaPaperReader.createExamViaApi(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                    "SUBJECT", null, "TOAN", "TSA-AC13-PCT", 30, BigDecimal.valueOf(10), idempotencyKeys);
            createdExams.add(examId);

            JsonNode initial = TsaPaperReader.getStructure(mockMvc, mapper, asUser(Permissions.EXAM_VIEW), examId);
            String partId = initial.path("parts").get(0).path("id").asText();
            String sectionId = initial.path("parts").get(0).path("sections").get(0).path("id").asText();
            long rev = initial.path("revision").asLong();

            BlockMatrix percentMatrix = new BlockMatrix(
                    MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                    List.of(
                            new MatrixDimensionValue("G10", BigDecimal.valueOf(20)),
                            new MatrixDimensionValue("G11", BigDecimal.valueOf(30)),
                            new MatrixDimensionValue("G12", BigDecimal.valueOf(50))),
                    List.of(
                            new MatrixDimensionValue("NB", new BigDecimal("12.5")),
                            new MatrixDimensionValue("TH", new BigDecimal("37.5")),
                            new MatrixDimensionValue("VD", new BigDecimal("37.5")),
                            new MatrixDimensionValue("VDC", new BigDecimal("12.5"))),
                    List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
            List<QuestionBlock> blocks = List.of(
                    shapedBlock("b-sc", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 6),
                    shapedBlock("b-sa", "Điền đáp án", QuestionType.SHORT_ANSWER, 3),
                    shapedBlock("b-tf", "Đúng/Sai", QuestionType.TRUE_FALSE, 1));
            MapidRule branchSource = new MapidRule(
                    "src-ham-so", MapidRuleType.SOURCE, null, List.of(functionBranchId), null, null, null);
            ExamSection section = TsaStructureFixtures.mathSection(
                    sectionId, 10, percentMatrix, null, MapidMode.MATRIX, List.of(branchSource),
                    SectionLayout.CUSTOM, blocks);

            TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, rev,
                    List.of(TsaStructureFixtures.partOf(partId, 1, "Toán", 30, section)))
                    .andExpect(status().isOk());
            TsaPaperReader.confirmScoringReview(
                    mockMvc, mapper, asUser(Permissions.EXAM_VIEW, Permissions.EXAM_MODIFY), examId);

            JsonNode checkResult = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(checkResult.path("status").asText()).as(checkResult.toPrettyString()).isEqualTo("VALID");
            assertThat(errors(checkResult)).isEmpty();
            assertThat(issues(checkResult, "MATRIX_NON_INTEGER")).isEmpty();

            JsonNode checkedSubject = checkResult.path("paths").path(0).path("subjects").path(0);
            assertThat(dimensionRequiredMap(checkedSubject.path("byGrade"))).isEqualTo(EXPECTED_GRADES);
            assertThat(dimensionRequiredMap(checkedSubject.path("byDifficulty"))).isEqualTo(EXPECTED_LEVELS);

            ExamListingFixture.fill(jdbc, examId);
            TsaPaperReader.publish(mockMvc, mapper, asUser(Permissions.EXAM_PUBLISH), jdbc, examId, idempotencyKeys)
                    .andExpect(status().isOk());

            JsonNode versionConfig = TsaPaperReader.readVersionConfig(jdbc, mapper, examId, 1);
            JsonNode resolvedMatrix = versionConfig.path("resolvedQuotas").path(sectionId).path("10").path("matrix");
            assertThat(snapshotDimensionValueMap(resolvedMatrix.path("byGrade"))).isEqualTo(EXPECTED_GRADES);
            assertThat(snapshotDimensionValueMap(resolvedMatrix.path("byDifficulty"))).isEqualTo(EXPECTED_LEVELS);

            assertGeneratedBranchPapersAcross20Seeds(examId, partId, functionBranchId);
        } finally {
            createdExams.forEach(id -> TsaPaperReader.deleteExam(jdbc, id));
            TsaPaperReader.deleteIdempotencyKeys(jdbc, idempotencyKeys);
        }
    }

    @Test
    void r16SensitiveDecimalDifficultySeventeenPointFivePassesAtSevenAndBlocksAtEightViaJdbc() throws Exception {
        List<UUID> createdExams = new ArrayList<>();
        List<UUID> createdQuestions = new ArrayList<>();
        List<UUID> createdNodes = new ArrayList<>();
        List<String> idempotencyKeys = new ArrayList<>();
        var fixture = new TsaSourceFixture(jdbc, mapper, "R16P108_" + UUID.randomUUID().toString().substring(0, 6));

        try {
            UUID isolatedNode = fixture.knowledgeRoot("R16_P10_8", "R16 P10-8");
            createdNodes.add(isolatedNode);
            for (var entry : Map.of("NB", 5, "TH", 9, "VD", 25, "VDC", 6).entrySet()) {
                for (int i = 0; i < entry.getValue(); i++) {
                    createdQuestions.add(fixture.single("TOAN")
                            .type(QuestionType.SINGLE_CHOICE)
                            .options(4)
                            .grade("G12")
                            .level(entry.getKey())
                            .knowledge(isolatedNode)
                            .insert().id());
                }
            }

            UUID examId = TsaPaperReader.createExamViaApi(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                    "SUBJECT", null, "TOAN", "TSA-R16-P108", 60, BigDecimal.valueOf(40), idempotencyKeys);
            createdExams.add(examId);

            JsonNode initial = TsaPaperReader.getStructure(mockMvc, mapper, asUser(Permissions.EXAM_VIEW), examId);
            String partId = initial.path("parts").get(0).path("id").asText();
            String sectionId = initial.path("parts").get(0).path("sections").get(0).path("id").asText();
            long rev = initial.path("revision").asLong();

            BlockMatrix subjectMatrix = new BlockMatrix(
                    MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(), List.of(),
                    List.of(
                            new MatrixDimensionValue("NB", BigDecimal.TEN),
                            new MatrixDimensionValue("TH", new BigDecimal("17.5")),
                            new MatrixDimensionValue("VD", BigDecimal.valueOf(60)),
                            new MatrixDimensionValue("VDC", new BigDecimal("12.5"))),
                    List.of(), QuotaEnforcement.REFERENCE, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
            BlockMatrix rowTh7Matrix = new BlockMatrix(
                    MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                    List.of(new MatrixDimensionValue("TH", BigDecimal.valueOf(7))),
                    List.of(), QuotaEnforcement.REFERENCE, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
            QuestionBlock rowTh7 = new QuestionBlock(
                    "row-th", "Thông hiểu", QuestionType.SINGLE_CHOICE, 7, null, null, null, rowTh7Matrix,
                    null, null, null, BigDecimal.ONE, null, null, null, null, null, null,
                    new ItemShape(null, null, null, null, null, List.of(4)),
                    null, null, null, null, null, null, null, null, null);
            QuestionBlock rowRest33 = shapedBlock("row-rest", "Phần còn lại", QuestionType.SINGLE_CHOICE, 33);

            MapidRule sourceRule = new MapidRule(
                    "src-r16", MapidRuleType.SOURCE, null, List.of(isolatedNode), null, null, null);
            ExamSection validSection = TsaStructureFixtures.mathSection(
                    sectionId, 40, subjectMatrix, null, MapidMode.MATRIX, List.of(sourceRule),
                    SectionLayout.CUSTOM, List.of(rowTh7, rowRest33));
            TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, rev,
                    List.of(TsaStructureFixtures.partOf(partId, 1, "Toán", 60, validSection)))
                    .andExpect(status().isOk());
            TsaPaperReader.confirmScoringReview(
                    mockMvc, mapper, asUser(Permissions.EXAM_VIEW, Permissions.EXAM_MODIFY), examId);

            JsonNode validCheck = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(validCheck.path("status").asText()).as(validCheck.toPrettyString()).isEqualTo("VALID");
            assertThat(issues(validCheck, "SECTION_ROW_DIFFICULTY_MISMATCH")).isEmpty();

            ExamListingFixture.fill(jdbc, examId);
            TsaPaperReader.publish(mockMvc, mapper, asUser(Permissions.EXAM_PUBLISH), jdbc, examId, idempotencyKeys)
                    .andExpect(status().isOk());
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM exam.exam_version WHERE exam_id = ?", Integer.class, examId)).isEqualTo(1);

            // Bypass the PUT gate by updating exam_structure directly to TH = 8 against subject cap 17.5% * 40 = 7.
            BlockMatrix rowTh8Matrix = new BlockMatrix(
                    MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                    List.of(new MatrixDimensionValue("TH", BigDecimal.valueOf(8))),
                    List.of(), QuotaEnforcement.REFERENCE, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
            QuestionBlock rowTh8 = new QuestionBlock(
                    "row-th", "Thông hiểu", QuestionType.SINGLE_CHOICE, 8, null, null, null, rowTh8Matrix,
                    null, null, null, BigDecimal.ONE, null, null, null, null, null, null,
                    new ItemShape(null, null, null, null, null, List.of(4)),
                    null, null, null, null, null, null, null, null, null);
            QuestionBlock rowRest32 = shapedBlock("row-rest", "Phần còn lại", QuestionType.SINGLE_CHOICE, 32);
            ExamSection mutatedSection = TsaStructureFixtures.mathSection(
                    sectionId, 40, subjectMatrix, null, MapidMode.MATRIX, List.of(sourceRule),
                    SectionLayout.CUSTOM, List.of(rowTh8, rowRest32));
            String mutatedJson = new ExamStructureCodec(mapper)
                    .writeParts(new ExamStructureDocument(List.of(
                            TsaStructureFixtures.partOf(partId, 1, "Toán", 60, mutatedSection))))
                    .toString();

            jdbc.update("UPDATE exam.exam_structure SET parts = ?::jsonb WHERE exam_id = ?", mutatedJson, examId);

            TsaPaperReader.publish(mockMvc, mapper, asUser(Permissions.EXAM_PUBLISH), jdbc, examId, idempotencyKeys)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CHECK_REQUIRED"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value("RULES_CHANGED"));

            jdbc.update("UPDATE exam.exam_structure SET structure_hash = ? WHERE exam_id = ?",
                    UUID.randomUUID().toString(), examId);
            JsonNode invalidCheck = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(invalidCheck.path("status").asText()).isEqualTo("INVALID");
            List<JsonNode> r16Issues = issues(invalidCheck, "SECTION_ROW_DIFFICULTY_MISMATCH");
            assertThat(r16Issues).as(invalidCheck.toPrettyString()).hasSize(1);
            assertThat(r16Issues.getFirst().path("difficultyCode").asText()).isEqualTo("TH");
            assertThat(r16Issues.getFirst().path("required").asInt()).isEqualTo(7);
            assertThat(r16Issues.getFirst().path("available").asInt()).isEqualTo(8);

            TsaPaperReader.publish(mockMvc, mapper, asUser(Permissions.EXAM_PUBLISH), jdbc, examId, idempotencyKeys)
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("PATH_NOT_VALID"));
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM exam.exam_version WHERE exam_id = ?", Integer.class, examId)).isEqualTo(1);
        } finally {
            createdExams.forEach(id -> TsaPaperReader.deleteExam(jdbc, id));
            TsaPaperReader.deleteQuestions(jdbc, createdQuestions);
            TsaPaperReader.deleteKnowledgeNodes(jdbc, createdNodes);
            TsaPaperReader.deleteIdempotencyKeys(jdbc, idempotencyKeys);
            TsaPaperReader.bumpSourceRevision(jdbc, "TOAN");
        }
    }

    private void assertGeneratedBranchPapersAcross20Seeds(
            UUID examId, String partId, UUID functionBranchId) {
        for (long seed : TsaPaperReader.loadSeeds()) {
            GeneratedPaper paper = solver.generate(examId, 1, List.of(partId), List.of(), seed, Set.of());
            List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
            assertThat(units).as("seed %d topic exam questions", seed).hasSize(10);

            Set<UUID> seenIds = new LinkedHashSet<>();
            Map<QuestionType, Integer> typeCounts = new HashMap<>();
            Map<String, Integer> gradeCounts = new HashMap<>();
            Map<String, Integer> levelCounts = new HashMap<>();

            for (int i = 0; i < 10; i++) {
                NumberedQuestion unit = units.get(i);
                assertThat(unit.number()).isEqualTo(i + 1);
                assertThat(seenIds.add(unit.questionId())).as("seed %d duplicate question", seed).isTrue();
                unit.assertValidTsaShape();
                assertThat(unit.isUnderKnowledge(functionBranchId))
                        .as("seed %d question %d must belong to Function branch", seed, unit.number())
                        .isTrue();
                typeCounts.merge(unit.type(), 1, Integer::sum);
                gradeCounts.merge(unit.effectiveGradeCode(), 1, Integer::sum);
                levelCounts.merge(unit.effectiveLevelCode(), 1, Integer::sum);
            }

            assertThat(typeCounts).as("seed %d types", seed).isEqualTo(Map.of(
                    QuestionType.SINGLE_CHOICE, 6,
                    QuestionType.SHORT_ANSWER, 3,
                    QuestionType.TRUE_FALSE, 1));
            assertThat(gradeCounts).as("seed %d grades", seed).isEqualTo(EXPECTED_GRADES);
            assertThat(levelCounts).as("seed %d difficulties", seed).isEqualTo(EXPECTED_LEVELS);
        }
    }

    private void assertDevSourceHasTrapMathQuestionsOutsideBranch(String branchPathPrefix) {
        List<Map<String, Object>> traps = jdbc.queryForList("""
                SELECT q.type, g.code AS grade_code
                FROM questionbank.question q
                JOIN catalog.catalog_item s ON s.id = q.subject_item_id AND s.code = 'TOAN'
                JOIN catalog.catalog_item g ON g.id = q.grade_item_id
                WHERE q.parent_id IS NULL
                  AND q.deleted_at IS NULL
                  AND q.status = 'READY'
                  AND q.type IN ('SINGLE_CHOICE', 'SHORT_ANSWER', 'TRUE_FALSE')
                  AND NOT EXISTS (
                      SELECT 1
                      FROM questionbank.question_knowledge qk
                      JOIN catalog.catalog_item ci ON ci.id = qk.knowledge_item_id
                      WHERE qk.question_id = q.id
                        AND ci.path LIKE ?
                  )
                """, branchPathPrefix + "%");
        assertThat(traps).as("dev TOAN questions outside Function branch").isNotEmpty();
        Set<String> trapTypes = new LinkedHashSet<>();
        Set<String> trapGrades = new LinkedHashSet<>();
        for (var row : traps) {
            trapTypes.add((String) row.get("type"));
            trapGrades.add((String) row.get("grade_code"));
        }
        assertThat(trapTypes).contains("SINGLE_CHOICE", "SHORT_ANSWER", "TRUE_FALSE");
        assertThat(trapGrades).contains("G10", "G11", "G12");
    }

    private static QuestionBlock shapedBlock(String id, String name, QuestionType type, int count) {
        ItemShape shape = switch (type) {
            case SINGLE_CHOICE -> new ItemShape(null, null, null, null, null, List.of(4));
            case TRUE_FALSE -> new ItemShape(null, null, null, null, List.of(3, 4), null);
            default -> null;
        };
        return new QuestionBlock(
                id, name, type, count, null, null, null, null, null, null, null, BigDecimal.ONE,
                null, null, null, null, null, null, shape, null, null, null, null,
                null, null, null, null, null);
    }

    private static Map<String, Integer> dimensionRequiredMap(JsonNode array) {
        assertThat(array.isArray() && !array.isEmpty()).isTrue();
        Map<String, Integer> map = new HashMap<>();
        for (JsonNode entry : array) {
            map.put(entry.path("code").asText(), entry.path("required").asInt());
        }
        return map;
    }

    private static Map<String, Integer> snapshotDimensionValueMap(JsonNode array) {
        assertThat(array.isArray() && !array.isEmpty()).isTrue();
        Map<String, Integer> map = new HashMap<>();
        for (JsonNode entry : array) {
            map.put(entry.path("code").asText(), entry.path("value").asInt());
        }
        return map;
    }
}
