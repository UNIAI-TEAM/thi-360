package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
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
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** Non-transactional so 422 rollbacks and check/publish visibility run against committed DB state. */
class TsaStructureSaveIT extends AbstractIntegrationTest {
    private static final UUID KNOWLEDGE_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000009");
    private static final UUID GRADE_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000003");
    private static final UUID LEVEL_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000004");
    private static final ObjectMapper CASE_MAPPER =
            new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalog;

    private final List<UUID> createdExams = new ArrayList<>();
    private final List<UUID> createdQuestions = new ArrayList<>();
    private final List<String> createdIdempotencyKeys = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (UUID examId : createdExams) {
            deleteExam(examId);
        }
        createdExams.clear();
        for (UUID questionId : createdQuestions) {
            jdbc.update("DELETE FROM questionbank.question_usage_ledger WHERE question_id = ?", questionId);
            jdbc.update("DELETE FROM questionbank.question_knowledge WHERE question_id = ?", questionId);
            jdbc.update("DELETE FROM questionbank.question_version WHERE question_id = ?", questionId);
            jdbc.update("DELETE FROM questionbank.question WHERE id = ?", questionId);
        }
        createdQuestions.clear();
        for (String key : createdIdempotencyKeys) {
            jdbc.update("DELETE FROM shared.idempotency_key WHERE key = ?", key);
        }
        createdIdempotencyKeys.clear();
    }

    @TestFactory
    Stream<DynamicTest> saveRulesCases() {
        return ruleCasesStream("save-rules.json");
    }

    @TestFactory
    Stream<DynamicTest> r16UnitCases() {
        return ruleCasesStream("r16-unit.json");
    }

    private Stream<DynamicTest> ruleCasesStream(String fileName) {
        JsonNode root = readCasesFile(fileName);
        JsonNode cases = root.path("cases");
        assertThat(cases.isArray() && cases.size() > 0).as("%s cases", fileName).isTrue();
        List<DynamicTest> tests = new ArrayList<>();
        cases.forEach(c -> tests.add(DynamicTest.dynamicTest(c.path("name").asText(), () -> runRuleCase(c))));
        return tests.stream();
    }

    private void runRuleCase(JsonNode c) throws Exception {
        String kind = c.path("kind").asText();
        String scope = c.path("scope").asText();
        JsonNode stored = c.get("stored");
        JsonNode sent = c.path("sent");
        JsonNode expectedResult = c.path("result");

        String subjectCode = "SUBJECT".equals(scope) ? firstSubjectCode(sent, stored) : null;
        String partCode = "PART".equals(scope) ? "PART_1" : null;
        UUID examId = TsaStructureFixtures.insertExam(jdbc, kind, scope, partCode, subjectCode,
                "PER_PART", 60, new BigDecimal("100"));
        List<UUID> localKnowledge = new ArrayList<>();
        try {
            ensureKnowledgeNodes(stored, localKnowledge);
            ensureKnowledgeNodes(sent, localKnowledge);

            if (stored != null && !stored.isNull()) {
                seedOrSaveStored(examId, stored);
            }

            long revBefore = revisionOf(examId);
            String hashBefore = hashOf(examId);
            MvcResult mvcResult = performStructurePut(examId, revBefore, sent);
            int status = mvcResult.getResponse().getStatus();

            if (expectedResult.isTextual() && "accept".equals(expectedResult.asText())) {
                assertThat(status).as("%s status", c.path("name").asText()).isEqualTo(200);
                return;
            }

            assertThat(status).as("%s status", c.path("name").asText()).isEqualTo(422);
            JsonNode response = mapper.readTree(mvcResult.getResponse().getContentAsString(StandardCharsets.UTF_8));
            String expectedCode = expectedResult.path("code").asText();
            if ("EXAM_PATH_LIMIT_EXCEEDED".equals(expectedCode)) {
                assertThat(response.path("code").asText()).isEqualTo("EXAM_PATH_LIMIT_EXCEEDED");
            } else {
                assertThat(response.path("code").asText()).isEqualTo("EXAM_STRUCTURE_INVALID");
                String expectedField = expectedFieldPath(sent, expectedResult.path("target"));
                assertThat(response.path("fieldErrors")).anySatisfy(err -> {
                    assertThat(err.path("code").asText()).isEqualTo(expectedCode);
                    if (expectedField != null && !expectedField.isBlank()) {
                        assertThat(err.path("field").asText()).isEqualTo(expectedField);
                    }
                });
            }
            assertThat(revisionOf(examId)).as("revision unchanged").isEqualTo(revBefore);
            assertThat(hashOf(examId)).as("structure_hash unchanged").isEqualTo(hashBefore);
        } finally {
            deleteExam(examId);
            for (UUID nodeId : localKnowledge) {
                jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", nodeId);
            }
        }
    }

    private void seedOrSaveStored(UUID examId, JsonNode stored) throws Exception {
        long rev = revisionOf(examId);
        MvcResult result = performStructurePut(examId, rev, stored);
        int status = result.getResponse().getStatus();
        if (status == 200) {
            return;
        }
        // Already-invalid stored documents (e.g. R-16 baseline already over cap) cannot go through PUT,
        // so fall back to JDBC seeding only when every rejection is SECTION_ROW_DIFFICULTY_MISMATCH.
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(status).as("stored PUT status, body=%s", body).isEqualTo(422);
        JsonNode response = mapper.readTree(body);
        JsonNode fieldErrors = response.path("fieldErrors");
        assertThat(fieldErrors.isArray() && !fieldErrors.isEmpty())
                .as("stored PUT rejected without fieldErrors, body=%s", body)
                .isTrue();
        assertThat(fieldErrors).as("stored PUT rejected with non-R16 error, body=%s", body)
                .allSatisfy(err -> assertThat(err.path("code").asText())
                        .as("stored PUT rejected with non-R16 error, body=%s", body)
                        .isEqualTo("SECTION_ROW_DIFFICULTY_MISMATCH"));
        ObjectNode storedDoc = mapper.createObjectNode();
        storedDoc.set("parts", stored.has("parts") ? stored.get("parts") : mapper.createArrayNode());
        if (stored.has("examQuotas") && !stored.get("examQuotas").isNull()) {
            storedDoc.set("examQuotas", stored.get("examQuotas"));
        }
        jdbc.update("UPDATE exam.exam_structure SET parts = ?::jsonb, structure_hash = ? WHERE exam_id = ?",
                storedDoc.toString(), "seeded-" + examId, examId);
    }

    private MvcResult performStructurePut(UUID examId, long expectedRevision, JsonNode doc) throws Exception {
        ObjectNode payload = mapper.createObjectNode().put("expectedRevision", expectedRevision);
        payload.set("parts", doc.has("parts") ? doc.get("parts") : mapper.createArrayNode());
        if (doc.has("examQuotas") && !doc.get("examQuotas").isNull()) {
            payload.set("examQuotas", doc.get("examQuotas"));
        }
        return mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.toString()))
                .andReturn();
    }

    @Test
    void p12_1ExactWholePercentTotalCheckedOnTsaAndSkippedOnBca() throws Exception {
        UUID tsaId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40")));
        ExamSection baseSection = TsaStructureFixtures.mathSection();
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), tsaId,
                revisionOf(tsaId), List.of(TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60, baseSection)))
                .andExpect(status().isOk());

        long revBefore = revisionOf(tsaId);
        String hashBefore = hashOf(tsaId);

        // P12-1a: both flags false (no terms, whole numbers), yet TSA save gate must still reject 50 + 49 != 100.
        AnswerQuotas sum99 = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("49"))
        ));
        ExamPart p12aPart = TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("tsa-toan", 40, null, sum99, null, List.of(),
                        SectionLayout.CUSTOM, baseSection.blocks()));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), tsaId,
                        revBefore, List.of(p12aPart))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("PERCENT_TOTAL_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("parts[0].sections[0].answerQuotas"));
        assertThat(revisionOf(tsaId)).isEqualTo(revBefore);
        assertThat(hashOf(tsaId)).isEqualTo(hashBefore);

        // P12-1b
        AnswerQuotas sum100 = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("50"))
        ));
        ExamPart p12bPart = TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("tsa-toan", 40, null, sum100, null, List.of(),
                        SectionLayout.CUSTOM, baseSection.blocks()));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), tsaId,
                revBefore, List.of(p12bPart)).andExpect(status().isOk());
        assertThat(revisionOf(tsaId)).isGreaterThan(revBefore);

        // P12-1c: legacy kinds have no TSA total gate.
        UUID bcaId = trackExam(TsaStructureFixtures.insertExam(jdbc, "bca", "SUBJECT", null, "TOAN",
                "SHARED", 60, new BigDecimal("40")));
        ExamPart p12cPart = TsaStructureFixtures.partOf("p-bca", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("bca-toan", 40, null, sum99, null, List.of(),
                        null, baseSection.blocks()));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), bcaId,
                revisionOf(bcaId), List.of(p12cPart)).andExpect(status().isOk());

        // Plan AC-1: pre-conversion total failure must report raw percent args, never a resolved question count.
        UUID hoaId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 60, new BigDecimal("13")));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), hoaId,
                        revisionOf(hoaId), List.of(TsaStructureFixtures.partOf("p-hoa", 1, "Hóa", 60,
                                TsaStructureFixtures.scienceSection("HOA"))))
                .andExpect(status().isOk());
        long hoaRev = revisionOf(hoaId);
        String hoaHash = hashOf(hoaId);
        AnswerQuotas exactOver100 = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("60")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("45")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE, AnswerQuotaOperator.AT_LEAST,
                        TsaStructureFixtures.NUMERIC_FORMATS)
        ));
        ExamPart hoaInvalidPart = TsaStructureFixtures.partOf("p-hoa", 1, "Hóa", 60,
                TsaStructureFixtures.scienceSection("tsa-hoa", "HOA", 13, exactOver100, null, List.of(), List.of()));
        String errorBody = TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        hoaId, hoaRev, List.of(hoaInvalidPart))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("PERCENT_TOTAL_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("parts[0].sections[0].answerQuotas"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String msg = mapper.readTree(errorBody).path("fieldErrors").get(0).path("message").asText();
        assertThat(msg).contains("100").contains("105");
        assertThat(msg).doesNotContain("13");
        assertThat(revisionOf(hoaId)).isEqualTo(hoaRev);
        assertThat(hashOf(hoaId)).isEqualTo(hoaHash);
    }

    @Test
    void targetCountMismatch47Of40SavesAsDraftAndBlocksCheckAndPublishWhileHardLimitRejectsPut() throws Exception {
        UUID examId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40")));
        ExamListingFixture.fill(jdbc, examId);

        List<QuestionBlock> blocks47 = List.of(
                TsaStructureFixtures.singleBlock("b-sc", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 20),
                TsaStructureFixtures.singleBlock("b-sa", "Trả lời ngắn", QuestionType.SHORT_ANSWER, 11),
                TsaStructureFixtures.singleBlock("b-tf1", "Đúng/Sai 1", QuestionType.TRUE_FALSE, 7),
                TsaStructureFixtures.singleBlock("b-tf2", "Đúng/Sai 2", QuestionType.TRUE_FALSE, 7),
                TsaStructureFixtures.singleBlock("b-mc", "Ghép đôi", QuestionType.MATCHING, 2)
        );
        ExamSection math47 = TsaStructureFixtures.mathSection("tsa-toan", 40, null, null, null, List.of(),
                SectionLayout.CUSTOM, blocks47);
        ExamPart part40 = new ExamPart("p-toan", 1, "Toán", 60, 40, 40, 40,
                null, new BigDecimal("40"), List.of(math47), List.of());

        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                revisionOf(examId), List.of(part40)).andExpect(status().isOk());

        JsonNode saved = structure(examId);
        JsonNode savedSec = saved.path("parts").get(0).path("sections").get(0);
        assertThat(savedSec.path("questionCount").asInt()).isEqualTo(40);
        int sumBlocks = 0;
        for (JsonNode b : savedSec.path("blocks")) {
            sumBlocks += b.path("questionCount").asInt();
        }
        assertThat(sumBlocks).isEqualTo(47);

        JsonNode checkRes = check(examId);
        assertThat(checkRes.path("status").asText()).isEqualTo("INVALID");
        JsonNode mismatch = findIssue(checkRes, "SECTION_TOTAL_MISMATCH");
        assertThat(mismatch.path("required").asInt()).isEqualTo(40);
        assertThat(mismatch.path("available").asInt()).isEqualTo(47);

        publish(examId, "default")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PATH_NOT_VALID"));
        assertThat(publishedVersionCount(examId)).isZero();

        // TSA AC 46 hard-limit contrast: two ranged set blocks on LY exceed max 3 sets.
        UUID lyId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "LY", 60, new BigDecimal("14")));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), lyId,
                        revisionOf(lyId), List.of(TsaStructureFixtures.partOf("p-ly", 1, "Vật lí", 60,
                                TsaStructureFixtures.scienceSection("LY"))))
                .andExpect(status().isOk());
        long lyRev = revisionOf(lyId);
        String lyHash = hashOf(lyId);
        ExamSection tooManySets = new ExamSection("tsa-ly", "LY", 14, null,
                TsaStructureFixtures.scienceDefaultAnswerQuotas(), null, null,
                List.of(
                        TsaStructureFixtures.scienceRangedSetBlock("ly-s1", "Chùm 1", 7),
                        TsaStructureFixtures.scienceRangedSetBlock("ly-s2", "Chùm 2", 7)
                ),
                List.of(), null, null, List.of(), null, null, List.of());
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), lyId,
                        lyRev, List.of(TsaStructureFixtures.partOf("p-ly", 1, "Vật lí", 60, tooManySets)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("KIND_SET_COUNT"));
        assertThat(revisionOf(lyId)).isEqualTo(lyRev);
        assertThat(hashOf(lyId)).isEqualTo(lyHash);
    }

    @Test
    void tsaAc13TargetReducedFrom40To10ReportsBothDistributionsThenPassesAfterFixing() throws Exception {
        UUID examId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", null, new BigDecimal("40")));
        ExamListingFixture.fill(jdbc, examId);

        BlockMatrix staleMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                List.of(
                        new MatrixDimensionValue("G10", new BigDecimal("6")),
                        new MatrixDimensionValue("G11", new BigDecimal("15")),
                        new MatrixDimensionValue("G12", new BigDecimal("19"))
                ),
                List.of(
                        new MatrixDimensionValue("NB", new BigDecimal("4")),
                        new MatrixDimensionValue("TH", new BigDecimal("17")),
                        new MatrixDimensionValue("VD", new BigDecimal("14")),
                        new MatrixDimensionValue("VDC", new BigDecimal("5"))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        List<QuestionBlock> blocks10 = List.of(
                TsaStructureFixtures.singleBlock("b-sc", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 6),
                TsaStructureFixtures.singleBlock("b-sa", "Điền đáp án", QuestionType.SHORT_ANSWER, 3),
                TsaStructureFixtures.singleBlock("b-tf", "Đúng/Sai", QuestionType.TRUE_FALSE, 1)
        );
        ExamSection mismatched = TsaStructureFixtures.mathSection("tsa-toan", 10, staleMatrix, null,
                null, List.of(), SectionLayout.CUSTOM, blocks10);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                revisionOf(examId), List.of(TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60, mismatched)))
                .andExpect(status().isOk());

        JsonNode checkInvalid = check(examId);
        assertThat(checkInvalid.path("status").asText()).isEqualTo("INVALID");
        List<JsonNode> matrixIssues = collectIssues(checkInvalid).stream()
                .filter(issue -> "SUBJECT_MATRIX_TOTAL_MISMATCH".equals(issue.path("code").asText()))
                .toList();
        assertThat(matrixIssues).anySatisfy(issue -> {
            assertThat(issue.path("dimension").asText()).isEqualTo("GRADE");
            assertThat(issue.path("required").asInt()).isEqualTo(10);
            assertThat(issue.path("available").asInt()).isEqualTo(40);
        });
        assertThat(matrixIssues).anySatisfy(issue -> {
            assertThat(issue.path("dimension").asText()).isEqualTo("DIFFICULTY");
            assertThat(issue.path("required").asInt()).isEqualTo(10);
            assertThat(issue.path("available").asInt()).isEqualTo(40);
        });

        publish(examId, "default")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PATH_NOT_VALID"));
        assertThat(publishedVersionCount(examId)).isZero();

        ObjectNode patchBody = mapper.createObjectNode()
                .put("expectedRevision", revisionOf(examId))
                .put("maxScore", 10);
        mockMvc.perform(patch("/api/v1/admin/exams/{id}", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(patchBody.toString()))
                .andExpect(status().isOk());

        CatalogItemView hamSoNode = findHamSoNode();
        assertThat(hamSoNode.nameVi()).contains("Hàm số");
        BlockMatrix fixedMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                List.of(
                        new MatrixDimensionValue("G10", new BigDecimal("2")),
                        new MatrixDimensionValue("G11", new BigDecimal("3")),
                        new MatrixDimensionValue("G12", new BigDecimal("5"))
                ),
                List.of(
                        new MatrixDimensionValue("NB", new BigDecimal("1")),
                        new MatrixDimensionValue("TH", new BigDecimal("4")),
                        new MatrixDimensionValue("VD", new BigDecimal("4")),
                        new MatrixDimensionValue("VDC", new BigDecimal("1"))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        MapidRule sourceRule = new MapidRule("src-ham-so", MapidRuleType.SOURCE, null,
                List.of(hamSoNode.id()), null, null, null, null);
        ExamSection fixedSection = TsaStructureFixtures.mathSection("tsa-toan", 10, fixedMatrix, null,
                MapidMode.MATRIX, List.of(sourceRule), SectionLayout.CUSTOM, blocks10);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                revisionOf(examId), List.of(TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60, fixedSection)))
                .andExpect(status().isOk());

        JsonNode fixedDoc = structure(examId);
        JsonNode savedSec = fixedDoc.path("parts").get(0).path("sections").get(0);
        assertThat(savedSec.path("layoutMode").asText()).isEqualTo("CUSTOM");
        assertThat(savedSec.path("mapidMode").asText()).isEqualTo("MATRIX");
        assertThat(savedSec.path("mapidRules")).singleElement().satisfies(rule -> {
            assertThat(rule.path("id").asText()).isEqualTo("src-ham-so");
            assertThat(rule.path("nodeIds")).extracting(JsonNode::asText).containsExactly(hamSoNode.id().toString());
        });
        assertThat(savedSec.path("blocks")).hasSize(3);
        for (JsonNode block : savedSec.path("blocks")) {
            assertThat(block.path("positionRow").asBoolean(false)).isFalse();
            assertThat(block.path("childConditions")).isEmpty();
        }

        JsonNode checkAfterFix = check(examId);
        List<String> structuralCodes = collectIssues(checkAfterFix).stream()
                .map(issue -> issue.path("code").asText())
                .toList();
        assertThat(structuralCodes).doesNotContain(
                "SUBJECT_MATRIX_TOTAL_MISMATCH",
                "SECTION_TOTAL_MISMATCH",
                "PART_TOTAL_MISMATCH",
                "PATH_TOTAL_MISMATCH",
                "POINTS_TOTAL_MISMATCH",
                "SECTION_ROW_DIFFICULTY_MISMATCH",
                "MAPID_RULE_CONFLICT"
        );
        assertThat(structuralCodes).noneMatch(code -> code.startsWith("KIND_"));
        for (String groupName : List.of("INFO", "STRUCTURE", "MATRIX", "QUESTION_SET", "OVERLAP", "POINTS", "DISPLAY")) {
            JsonNode group = findGroup(checkAfterFix, groupName);
            assertThat(group.path("status").asText()).as("group %s status", groupName).isEqualTo("PASS");
            assertThat(group.path("issues")).as("group %s issues", groupName).isEmpty();
        }
    }

    @Test
    void vactSavedSetWithSingleMapidPositionResavesUnchangedWithNoNewCheckCodes() throws Exception {
        UUID knowledgeNode = catalog.listActiveGroupItems("KNOWLEDGE").getFirst().id();
        UUID vactId = trackExam(TsaStructureFixtures.insertExam(
                jdbc, "vact", "PART", "PART_1", null, "SHARED", 60, new BigDecimal("20")));

        QuestionBlock vactSet = new QuestionBlock("b-vact", "Đọc hiểu V-ACT", QuestionType.QUESTION_SET,
                20, 2, 10, null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                List.of(new ChildCondition(2, 2, List.of(knowledgeNode))),
                null, null, null, null, null, null, null, null, null, null);
        ExamSection vactSection = new ExamSection("s-vact", "VAN", 20, null, null, null, null,
                List.of(vactSet), List.of(), null, null, List.of(), null, null, List.of());
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), vactId,
                        revisionOf(vactId),
                        List.of(TsaStructureFixtures.partOf("p-vact", 1, "Tiếng Việt", 60, vactSection)))
                .andExpect(status().isOk());

        JsonNode beforeResave = structure(vactId);
        JsonNode savedParts = beforeResave.path("parts");
        JsonNode firstConditions = savedParts.get(0).path("sections").get(0)
                .path("blocks").get(0).path("childConditions");
        assertThat(firstConditions).hasSize(1);
        JsonNode onlyCond = firstConditions.get(0);
        assertThat(onlyCond.path("from").asInt()).isEqualTo(2);
        assertThat(onlyCond.path("to").asInt()).isEqualTo(2);
        assertThat(onlyCond.path("nodeIds")).extracting(JsonNode::asText).containsExactly(knowledgeNode.toString());
        assertThat(onlyCond.path("answerType").isMissingNode() || onlyCond.path("answerType").isNull()).isTrue();
        assertThat(onlyCond.path("difficultyCode").isMissingNode() || onlyCond.path("difficultyCode").isNull()).isTrue();

        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), vactId,
                        beforeResave.path("revision").asLong(), savedParts)
                .andExpect(status().isOk());

        JsonNode afterFirstResave = structure(vactId);
        JsonNode resavedParts = afterFirstResave.path("parts");
        assertThat(resavedParts.get(0).path("sections").get(0).path("blocks").get(0).path("childConditions"))
                .isEqualTo(firstConditions);

        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), vactId,
                        afterFirstResave.path("revision").asLong(), resavedParts)
                .andExpect(status().isOk());

        JsonNode afterSecondResave = structure(vactId);
        assertThat(afterSecondResave.path("parts")).isEqualTo(resavedParts);

        List<String> checkCodes = collectIssues(check(vactId)).stream()
                .map(issue -> issue.path("code").asText())
                .toList();
        assertThat(checkCodes).doesNotContain(
                "CHILD_DIFFICULTY_COVERAGE",
                "CHILD_TYPE_COVERAGE",
                "CHILD_CONDITION_OUT_OF_SET",
                "CHILD_CONDITION_SIZE_FIXED",
                "SECTION_SET_COUNT_RANGE",
                "SHORT_ANSWER_MIN",
                "TOPIC_MATRIX_SOURCE_CONFLICT",
                "EXAM_DURATION_REQUIRED",
                "STRUCTURE_FIELD_INVALID"
        );
        assertThat(checkCodes).noneMatch(code -> code.startsWith("KIND_"));
    }

    @Test
    void topicMatrixSourceConflictAtRowEvenWhenBankHasQuestionsAndSharedNodeHasNoConflict() throws Exception {
        List<CatalogItemView> activeKnowledge = catalog.listActiveGroupItems("KNOWLEDGE");
        Map<String, CatalogItemView> byCode = activeKnowledge.stream()
                .collect(Collectors.toMap(CatalogItemView::code, item -> item, (a, b) -> a));
        Map<UUID, CatalogItemView> byId = activeKnowledge.stream()
                .collect(Collectors.toMap(CatalogItemView::id, item -> item, (a, b) -> a));
        CatalogItemView ly1 = byCode.get("LY1");
        CatalogItemView ly1Child = byCode.get("LY1-1-1");
        CatalogItemView ly2 = byCode.get("LY2");
        CatalogItemView ly2Child = byCode.get("LY2-1-1");
        assertThat(ly1).isNotNull();
        assertThat(ly1Child).isNotNull();
        assertThat(ly2).isNotNull();
        assertThat(ly2Child).isNotNull();
        assertThat(isDescendant(byId, ly1Child, ly1.id())).isTrue();
        assertThat(isDescendant(byId, ly2Child, ly2.id())).isTrue();

        seedReadySingleChoiceQuestion("LY", "G10", "TH", ly2Child.id());
        Integer readyCount = jdbc.queryForObject("""
                SELECT count(*)
                FROM questionbank.question q
                JOIN questionbank.question_knowledge qk ON qk.question_id = q.id
                WHERE qk.knowledge_item_id = ? AND q.status = 'READY' AND q.deleted_at IS NULL
                """, Integer.class, ly2Child.id());
        assertThat(readyCount).isNotNull().isGreaterThanOrEqualTo(1);

        UUID examId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "LY", null, new BigDecimal("10")));
        MapidRule sourceLy1 = new MapidRule("src-ly1", MapidRuleType.SOURCE, null,
                List.of(ly1.id()), null, null, null, null);
        TopicMatrixRow disjointRow = new TopicMatrixRow("tm-waves", "Truyền sóng", "G10",
                List.of(ly2Child.id()), List.of(), List.of(new TopicMatrixRow.Cell("TH", 1)),
                QuotaEnforcement.REQUIRED);
        ExamSection conflictSection = TsaStructureFixtures.scienceSection("sec-ly", "LY", 10,
                TsaStructureFixtures.scienceDefaultAnswerQuotas(), MapidMode.MATRIX,
                List.of(sourceLy1), List.of(disjointRow));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        revisionOf(examId),
                        List.of(TsaStructureFixtures.partOf("p-ly", 1, "Vật lí", 30, conflictSection)))
                .andExpect(status().isOk());

        JsonNode conflictCheck = check(examId);
        assertThat(conflictCheck.path("status").asText()).isEqualTo("INVALID");
        JsonNode conflictIssue = findIssue(conflictCheck, "TOPIC_MATRIX_SOURCE_CONFLICT");
        assertThat(conflictIssue.path("severity").asText()).isEqualTo("ERROR");
        assertThat(conflictIssue.path("group").asText()).isEqualTo("STRUCTURE");
        assertThat(conflictIssue.path("sectionId").asText()).isEqualTo("sec-ly");
        assertThat(conflictIssue.path("subjectCode").asText()).isEqualTo("LY");
        assertThat(conflictIssue.path("rowId").asText()).isEqualTo("tm-waves");
        assertThat(conflictIssue.path("field").asText()).isEqualTo("topicMatrix");

        TopicMatrixRow sharedRow = new TopicMatrixRow("tm-waves", "Dao động và sóng", "G10",
                List.of(ly1Child.id(), ly2Child.id()), List.of(), List.of(new TopicMatrixRow.Cell("TH", 1)),
                QuotaEnforcement.REQUIRED);
        ExamSection sharedSection = TsaStructureFixtures.scienceSection("sec-ly", "LY", 10,
                TsaStructureFixtures.scienceDefaultAnswerQuotas(), MapidMode.MATRIX,
                List.of(sourceLy1), List.of(sharedRow));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        revisionOf(examId),
                        List.of(TsaStructureFixtures.partOf("p-ly", 1, "Vật lí", 30, sharedSection)))
                .andExpect(status().isOk());

        assertThat(collectIssues(check(examId)))
                .extracting(issue -> issue.path("code").asText())
                .doesNotContain("TOPIC_MATRIX_SOURCE_CONFLICT");
    }

    @Test
    void r16FractionPercentsOnDifficultyAndOtherKindsPutAsToday() throws Exception {
        UUID tsaId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40")));
        QuestionBlock row1WithTh5 = rowWithDifficulty("b1", QuestionType.SINGLE_CHOICE, 20, "TH", 5);
        QuestionBlock row2 = TsaStructureFixtures.singleBlock("b2", "Trả lời ngắn", QuestionType.SHORT_ANSWER, 20);

        BlockMatrix cap17 = percentDifficultyMatrix("10", "42.5", "35", "12.5");
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), tsaId, revisionOf(tsaId),
                List.of(TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60,
                        TsaStructureFixtures.mathSection("tsa-toan", 40, cap17, null, null, List.of(),
                                SectionLayout.CUSTOM, List.of(row1WithTh5, row2)))))
                .andExpect(status().isOk());

        long revCap4 = revisionOf(tsaId);
        String hashCap4 = hashOf(tsaId);
        BlockMatrix cap4 = percentDifficultyMatrix("25", "10", "52.5", "12.5");
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), tsaId, revCap4,
                        List.of(TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60,
                                TsaStructureFixtures.mathSection("tsa-toan", 40, cap4, null, null, List.of(),
                                        SectionLayout.CUSTOM, List.of(row1WithTh5, row2)))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("SECTION_ROW_DIFFICULTY_MISMATCH"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("parts[0].sections[0].matrix.byDifficulty"));
        assertThat(revisionOf(tsaId)).isEqualTo(revCap4);
        assertThat(hashOf(tsaId)).isEqualTo(hashCap4);

        // Sensitive AC-2 case: 17.5% on 40 apportions to 7 TH, distinct from integer-only truncation.
        UUID sensitiveId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40")));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), sensitiveId,
                revisionOf(sensitiveId), List.of(TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60,
                        TsaStructureFixtures.mathSection())))
                .andExpect(status().isOk());
        long revSens = revisionOf(sensitiveId);
        String hashSens = hashOf(sensitiveId);
        BlockMatrix cap7 = percentDifficultyMatrix("10", "17.5", "60", "12.5");
        QuestionBlock rowTh8 = rowWithDifficulty("b1", QuestionType.SINGLE_CHOICE, 20, "TH", 8);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), sensitiveId, revSens,
                        List.of(TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60,
                                TsaStructureFixtures.mathSection("tsa-toan", 40, cap7, null, null, List.of(),
                                        SectionLayout.CUSTOM, List.of(rowTh8, row2)))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("SECTION_ROW_DIFFICULTY_MISMATCH"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("parts[0].sections[0].matrix.byDifficulty"));
        assertThat(revisionOf(sensitiveId)).isEqualTo(revSens);
        assertThat(hashOf(sensitiveId)).isEqualTo(hashSens);

        QuestionBlock rowTh7 = rowWithDifficulty("b1", QuestionType.SINGLE_CHOICE, 20, "TH", 7);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), sensitiveId, revSens,
                List.of(TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60,
                        TsaStructureFixtures.mathSection("tsa-toan", 40, cap7, null, null, List.of(),
                                SectionLayout.CUSTOM, List.of(rowTh7, row2)))))
                .andExpect(status().isOk());
        assertThat(revisionOf(sensitiveId)).isGreaterThan(revSens);

        UUID bcaId = trackExam(TsaStructureFixtures.insertExam(jdbc, "bca", "SUBJECT", null, "TOAN",
                "SHARED", 60, new BigDecimal("40")));
        BlockMatrix bcaCap17 = countDifficultyMatrix(4, 17, 14, 5);
        QuestionBlock rowTh18 = rowWithDifficulty("b1", QuestionType.SINGLE_CHOICE, 20, "TH", 18);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), bcaId, revisionOf(bcaId),
                List.of(TsaStructureFixtures.partOf("p-bca", 1, "Toán", 60,
                        TsaStructureFixtures.mathSection("bca-toan", 40, bcaCap17, null, null, List.of(),
                                null, List.of(rowTh18, row2)))))
                .andExpect(status().isOk());
        BlockMatrix bcaDroppedTh = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(
                        new MatrixDimensionValue("NB", new BigDecimal("10")),
                        new MatrixDimensionValue("VD", new BigDecimal("20")),
                        new MatrixDimensionValue("VDC", new BigDecimal("10"))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), bcaId, revisionOf(bcaId),
                List.of(TsaStructureFixtures.partOf("p-bca", 1, "Toán", 60,
                        TsaStructureFixtures.mathSection("bca-toan", 40, bcaDroppedTh, null, null, List.of(),
                                null, List.of(rowTh18, row2)))))
                .andExpect(status().isOk());
    }

    @Test
    void missingPermissionReturns403AndJunkBodiesReturn4xxNever500() throws Exception {
        UUID examId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40")));
        ExamPart basePart = TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60, TsaStructureFixtures.mathSection());
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                revisionOf(examId), List.of(basePart)).andExpect(status().isOk());

        long revBefore = revisionOf(examId);
        String hashBefore = hashOf(examId);

        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_VIEW), examId,
                revBefore, List.of(basePart)).andExpect(status().isForbidden());
        assertThat(revisionOf(examId)).isEqualTo(revBefore);
        assertThat(hashOf(examId)).isEqualTo(hashBefore);

        List<String> junkBodies = buildJunkPutBodies(revBefore);
        for (int i = 0; i < junkBodies.size(); i++) {
            String body = junkBodies.get(i);
            MvcResult res = mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", examId)
                            .with(asUser(Permissions.EXAM_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andReturn();
            int status = res.getResponse().getStatus();
            assertThat(status).as("junk body #%d status: %s", i, body).isBetween(400, 499);
            assertThat(revisionOf(examId)).as("revision unchanged after junk #%d", i).isEqualTo(revBefore);
            assertThat(hashOf(examId)).as("hash unchanged after junk #%d", i).isEqualTo(hashBefore);
        }
    }

    private List<String> buildJunkPutBodies(long expectedRevision) throws Exception {
        ObjectNode validPart = (ObjectNode) new ExamStructureCodec(mapper)
                .writeParts(new ExamStructureDocument(List.of(
                        TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60, TsaStructureFixtures.mathSection()))))
                .path("parts").get(0);

        List<String> bodies = new ArrayList<>();

        ObjectNode negCount = wrapParts(expectedRevision, validPart.deepCopy());
        ((ObjectNode) negCount.path("parts").get(0).path("sections").get(0).path("blocks").get(0))
                .put("questionCount", -5);
        bodies.add(negCount.toString());

        ObjectNode negPercent = wrapParts(expectedRevision, validPart.deepCopy());
        ObjectNode pctBlock = (ObjectNode) negPercent.path("parts").get(0).path("sections").get(0).path("blocks").get(0);
        pctBlock.remove("questionCount");
        pctBlock.put("questionPercent", -5);
        bodies.add(negPercent.toString());

        ObjectNode negMatrix = wrapParts(expectedRevision, validPart.deepCopy());
        ObjectNode matrixSec = (ObjectNode) negMatrix.path("parts").get(0).path("sections").get(0);
        matrixSec.putObject("matrix")
                .put("mode", "SEPARATE")
                .put("unit", "COUNT")
                .put("basis", "QUESTION")
                .put("difficultyEnforcement", "REQUIRED")
                .putArray("byDifficulty")
                .addObject().put("code", "NB").put("value", -1);
        bodies.add(negMatrix.toString());

        bodies.add(wrapSetRange(expectedRevision, 3, 2, 3, 5, 10));
        bodies.add(wrapSetRange(expectedRevision, 2, 3, 5, 3, 10));
        bodies.add(wrapSetRange(expectedRevision, 2, null, 3, 5, 10));

        ObjectNode reversedChildRange = wrapParts(expectedRevision, validPart.deepCopy());
        ObjectNode setBlock = ((ObjectNode) reversedChildRange.path("parts").get(0).path("sections").get(0)
                .path("blocks").get(0));
        setBlock.put("questionType", "QUESTION_SET").put("questionCount", 6).put("setCount", 1).put("setSize", 6)
                .put("childAnswerType", "SINGLE_CHOICE");
        setBlock.putArray("childConditions").addObject().put("from", 5).put("to", 2).put("difficultyCode", "NB");
        bodies.add(reversedChildRange.toString());

        bodies.add(mapper.createObjectNode().put("expectedRevision", expectedRevision).putNull("parts").toString());

        ObjectNode nullPartItem = mapper.createObjectNode().put("expectedRevision", expectedRevision);
        nullPartItem.putArray("parts").addNull();
        bodies.add(nullPartItem.toString());

        ObjectNode nullSectionItem = wrapParts(expectedRevision, validPart.deepCopy());
        ((ArrayNode) nullSectionItem.path("parts").get(0).path("sections")).addNull();
        bodies.add(nullSectionItem.toString());

        ObjectNode nullBlockItem = wrapParts(expectedRevision, validPart.deepCopy());
        ((ArrayNode) nullBlockItem.path("parts").get(0).path("sections").get(0).path("blocks")).addNull();
        bodies.add(nullBlockItem.toString());

        ObjectNode nullQuotaItem = wrapParts(expectedRevision, validPart.deepCopy());
        ((ObjectNode) nullQuotaItem.path("parts").get(0).path("sections").get(0)).putObject("answerQuotas")
                .put("unit", "COUNT").putArray("items").addNull();
        bodies.add(nullQuotaItem.toString());

        ObjectNode nullMatrixItem = wrapParts(expectedRevision, validPart.deepCopy());
        ((ObjectNode) nullMatrixItem.path("parts").get(0).path("sections").get(0)).putObject("matrix")
                .put("mode", "SEPARATE").put("unit", "COUNT").put("basis", "QUESTION")
                .putArray("byDifficulty").addNull();
        bodies.add(nullMatrixItem.toString());

        ObjectNode nullTopicMatrixRow = wrapParts(expectedRevision, validPart.deepCopy());
        ((ArrayNode) ((ObjectNode) nullTopicMatrixRow.path("parts").get(0).path("sections").get(0))
                .putArray("topicMatrix")).addNull();
        bodies.add(nullTopicMatrixRow.toString());

        ObjectNode elevenParts = mapper.createObjectNode().put("expectedRevision", expectedRevision);
        ArrayNode partsArr = elevenParts.putArray("parts");
        for (int i = 0; i < 11; i++) {
            ObjectNode p = validPart.deepCopy();
            p.put("id", "p-" + i);
            ObjectNode s = (ObjectNode) p.path("sections").get(0);
            s.put("id", "s-" + i);
            ArrayNode bs = (ArrayNode) s.path("blocks");
            for (int b = 0; b < bs.size(); b++) {
                ((ObjectNode) bs.get(b)).put("id", "b-" + i + "-" + b);
            }
            partsArr.add(p);
        }
        bodies.add(elevenParts.toString());

        ObjectNode sixtyOneBlocks = wrapParts(expectedRevision, validPart.deepCopy());
        ArrayNode sixtyOne = ((ObjectNode) sixtyOneBlocks.path("parts").get(0).path("sections").get(0))
                .putArray("blocks");
        for (int i = 0; i < 61; i++) {
            sixtyOne.addObject().put("id", "b-" + i).put("name", "B " + i)
                    .put("questionType", "SINGLE_CHOICE").put("questionCount", 1).put("requiredPointsPerQuestion", 1);
        }
        bodies.add(sixtyOneBlocks.toString());

        ObjectNode twentyOneTopicRows = wrapParts(expectedRevision, validPart.deepCopy());
        ArrayNode tm = ((ObjectNode) twentyOneTopicRows.path("parts").get(0).path("sections").get(0))
                .putArray("topicMatrix");
        for (int i = 0; i < 21; i++) {
            tm.addObject().put("id", "tm-" + i).put("name", "Row " + i).put("gradeCode", "G12")
                    .put("enforcement", "REFERENCE");
        }
        bodies.add(twentyOneTopicRows.toString());

        ObjectNode nineTopicQuotas = wrapParts(expectedRevision, validPart.deepCopy());
        ArrayNode tq = ((ObjectNode) nineTopicQuotas.path("parts").get(0).path("sections").get(0))
                .putArray("topicQuotas");
        for (int i = 0; i < 9; i++) {
            tq.addObject().put("id", "tq-" + i).put("count", 1);
        }
        bodies.add(nineTopicQuotas.toString());

        ObjectNode maxSetSize = wrapParts(expectedRevision, validPart.deepCopy());
        ObjectNode maxBlock = (ObjectNode) maxSetSize.path("parts").get(0).path("sections").get(0).path("blocks").get(0);
        maxBlock.put("questionType", "QUESTION_SET").put("questionCount", 1).put("setCount", 1)
                .put("setSize", Integer.MAX_VALUE).put("childAnswerType", "SINGLE_CHOICE");
        maxBlock.putArray("childConditions").addObject().put("from", 1).put("to", 2).put("difficultyCode", "NB");
        bodies.add(maxSetSize.toString());

        ObjectNode malformedType = wrapParts(expectedRevision, validPart.deepCopy());
        firstBlockOf(malformedType).put("questionCount", "not-a-number");
        bodies.add(malformedType.toString());

        ObjectNode nullSectionMatrixCode = wrapParts(expectedRevision, validPart.deepCopy());
        sectionOf(nullSectionMatrixCode).putObject("matrix")
                .put("mode", "SEPARATE").put("unit", "COUNT").put("basis", "QUESTION")
                .put("difficultyEnforcement", "REQUIRED")
                .putArray("byDifficulty").addObject().putNull("code").put("value", 10);
        bodies.add(nullSectionMatrixCode.toString());

        ObjectNode nullRowMatrixCode = wrapParts(expectedRevision, validPart.deepCopy());
        sectionOf(nullRowMatrixCode).putObject("matrix")
                .put("mode", "SEPARATE").put("unit", "COUNT").put("basis", "QUESTION")
                .put("difficultyEnforcement", "REQUIRED")
                .putArray("byDifficulty").addObject().put("code", "NB").put("value", 40);
        firstBlockOf(nullRowMatrixCode).putObject("matrix")
                .put("mode", "SEPARATE").put("unit", "COUNT").put("basis", "QUESTION")
                .putArray("byDifficulty").addObject().putNull("code").put("value", 10);
        bodies.add(nullRowMatrixCode.toString());

        ObjectNode emptyMatrixCode = wrapParts(expectedRevision, validPart.deepCopy());
        sectionOf(emptyMatrixCode).putObject("matrix")
                .put("mode", "SEPARATE").put("unit", "COUNT").put("basis", "QUESTION")
                .put("difficultyEnforcement", "REQUIRED")
                .putArray("byDifficulty").addObject().put("code", "").put("value", 5);
        firstBlockOf(emptyMatrixCode).putObject("matrix")
                .put("mode", "SEPARATE").put("unit", "COUNT").put("basis", "QUESTION")
                .putArray("byDifficulty").addObject().put("code", "VD").put("value", 6);
        bodies.add(emptyMatrixCode.toString());

        ObjectNode blankMatrixCode = wrapParts(expectedRevision, validPart.deepCopy());
        sectionOf(blankMatrixCode).putObject("matrix")
                .put("mode", "SEPARATE").put("unit", "COUNT").put("basis", "QUESTION")
                .put("difficultyEnforcement", "REQUIRED")
                .putArray("byDifficulty").addObject().put("code", "   ").put("value", 10);
        bodies.add(blankMatrixCode.toString());

        ObjectNode nullCellDifficultyCode = wrapParts(expectedRevision, validPart.deepCopy());
        sectionOf(nullCellDifficultyCode).putObject("matrix")
                .put("mode", "COMBINED").put("unit", "COUNT").put("basis", "QUESTION")
                .put("gradeEnforcement", "REQUIRED").put("difficultyEnforcement", "REQUIRED")
                .putArray("cells").addObject().put("gradeCode", "G12").putNull("difficultyCode").put("value", 10);
        bodies.add(nullCellDifficultyCode.toString());

        bodies.add(halfNullChildConditionBody(expectedRevision, validPart, 1, null));
        bodies.add(halfNullChildConditionBody(expectedRevision, validPart, null, 2));

        ObjectNode negTopicCellCount = wrapParts(expectedRevision, validPart.deepCopy());
        sectionOf(negTopicCellCount).putArray("topicMatrix").addObject()
                .put("id", "tm-neg").put("name", "Neg").put("gradeCode", "G12").put("enforcement", "REQUIRED")
                .putArray("cells").addObject().put("difficultyCode", "NB").put("count", -5);
        bodies.add(negTopicCellCount.toString());

        ObjectNode nullTopicCellCode = wrapParts(expectedRevision, validPart.deepCopy());
        sectionOf(nullTopicCellCode).putArray("topicMatrix").addObject()
                .put("id", "tm-null-code").put("name", "NullCode").put("gradeCode", "G12").put("enforcement", "REQUIRED")
                .putArray("cells").addObject().putNull("difficultyCode").put("count", 1);
        bodies.add(nullTopicCellCode.toString());

        ObjectNode nullTopicCellCount = wrapParts(expectedRevision, validPart.deepCopy());
        sectionOf(nullTopicCellCount).putArray("topicMatrix").addObject()
                .put("id", "tm-null-count").put("name", "NullCount").put("gradeCode", "G12")
                .put("enforcement", "REQUIRED")
                .putArray("cells").addObject().put("difficultyCode", "NB").putNull("count");
        bodies.add(nullTopicCellCount.toString());

        ObjectNode nullTopicNodeIds = wrapParts(expectedRevision, validPart.deepCopy());
        ObjectNode nullNodeRow = sectionOf(nullTopicNodeIds).putArray("topicMatrix").addObject()
                .put("id", "tm-null-node").put("name", "NullNode").put("gradeCode", "G12")
                .put("enforcement", "REQUIRED");
        nullNodeRow.putArray("nodeIds").addNull();
        nullNodeRow.putArray("cells").addObject().put("difficultyCode", "NB").put("count", 1);
        bodies.add(nullTopicNodeIds.toString());

        ObjectNode nullTopicUnresolved = wrapParts(expectedRevision, validPart.deepCopy());
        ObjectNode nullUnresRow = sectionOf(nullTopicUnresolved).putArray("topicMatrix").addObject()
                .put("id", "tm-null-unres").put("name", "NullUnres").put("gradeCode", "G12")
                .put("enforcement", "REQUIRED");
        nullUnresRow.putArray("unresolved").addNull();
        nullUnresRow.putArray("cells").addObject().put("difficultyCode", "NB").put("count", 1);
        bodies.add(nullTopicUnresolved.toString());

        ObjectNode duplicateTopicRowId = wrapParts(expectedRevision, validPart.deepCopy());
        ArrayNode dupTm = sectionOf(duplicateTopicRowId).putArray("topicMatrix");
        dupTm.addObject().put("id", "tm-dup").put("name", "Row 1").put("gradeCode", "G12")
                .put("enforcement", "REFERENCE");
        dupTm.addObject().put("id", "tm-dup").put("name", "Row 2").put("gradeCode", "G12")
                .put("enforcement", "REFERENCE");
        bodies.add(duplicateTopicRowId.toString());

        ObjectNode nullTopicGradeCode = wrapParts(expectedRevision, validPart.deepCopy());
        sectionOf(nullTopicGradeCode).putArray("topicMatrix").addObject()
                .put("id", "tm-null-grade").put("name", "NullGrade").putNull("gradeCode")
                .put("enforcement", "REQUIRED")
                .putArray("cells").addObject().put("difficultyCode", "NB").put("count", 1);
        bodies.add(nullTopicGradeCode.toString());

        ObjectNode duplicateTopicCellDifficulty = wrapParts(expectedRevision, validPart.deepCopy());
        ArrayNode dupCells = sectionOf(duplicateTopicCellDifficulty).putArray("topicMatrix").addObject()
                .put("id", "tm-dup-diff").put("name", "DupDiff").put("gradeCode", "G12").put("enforcement", "REQUIRED")
                .putArray("cells");
        dupCells.addObject().put("difficultyCode", "NB").put("count", 1);
        dupCells.addObject().put("difficultyCode", "NB").put("count", 2);
        bodies.add(duplicateTopicCellDifficulty.toString());

        ObjectNode negStatementsIn = wrapParts(expectedRevision, validPart.deepCopy());
        firstBlockOf(negStatementsIn).put("questionType", "TRUE_FALSE")
                .putObject("itemShape").putArray("statementsIn").add(-5);
        bodies.add(negStatementsIn.toString());

        return bodies;
    }

    private String halfNullChildConditionBody(long expectedRevision, ObjectNode validPart, Integer from, Integer to) {
        ObjectNode root = wrapParts(expectedRevision, validPart.deepCopy());
        ObjectNode block = firstBlockOf(root);
        block.put("questionType", "QUESTION_SET").put("questionCount", 2).put("setCount", 1).put("setSize", 2);
        ArrayNode conds = block.putArray("childConditions");
        conds.addObject().put("from", 1).put("to", 1).put("answerType", "SINGLE_CHOICE").put("difficultyCode", "NB");
        conds.addObject().put("from", 2).put("to", 2).put("answerType", "SINGLE_CHOICE").put("difficultyCode", "TH");
        ObjectNode extra = conds.addObject().put("answerType", "SINGLE_CHOICE").put("difficultyCode", "NB");
        if (from != null) extra.put("from", from); else extra.putNull("from");
        if (to != null) extra.put("to", to); else extra.putNull("to");
        return root.toString();
    }

    private static ObjectNode sectionOf(ObjectNode root) {
        return (ObjectNode) root.path("parts").get(0).path("sections").get(0);
    }

    private static ObjectNode firstBlockOf(ObjectNode root) {
        return (ObjectNode) sectionOf(root).path("blocks").get(0);
    }

    private ObjectNode wrapParts(long expectedRevision, ObjectNode part) {
        ObjectNode root = mapper.createObjectNode().put("expectedRevision", expectedRevision);
        root.putArray("parts").add(part);
        return root;
    }

    private String wrapSetRange(long expectedRevision, Integer setMin, Integer setMax,
            Integer sizeMin, Integer sizeMax, int total) {
        ObjectNode root = mapper.createObjectNode().put("expectedRevision", expectedRevision);
        ObjectNode part = root.putArray("parts").addObject();
        part.put("id", "p1").put("order", 1).put("name", "Toán").put("questionCount", total);
        ObjectNode sec = part.putArray("sections").addObject();
        sec.put("id", "s1").put("subjectCode", "TOAN").put("questionCount", total).put("layoutMode", "CUSTOM");
        ObjectNode blk = sec.putArray("blocks").addObject();
        blk.put("id", "b1").put("name", "Chùm").put("questionType", "QUESTION_SET")
                .put("questionCount", total).put("requiredPointsPerQuestion", 1);
        ObjectNode cr = blk.putObject("setCountRange");
        if (setMin != null) cr.put("min", setMin);
        if (setMax != null) cr.put("max", setMax); else cr.putNull("max");
        ObjectNode sr = blk.putObject("setSizeRange");
        if (sizeMin != null) sr.put("min", sizeMin);
        if (sizeMax != null) sr.put("max", sizeMax);
        return root.toString();
    }

    private static QuestionBlock rowWithDifficulty(String id, QuestionType type, int count, String code, int diffCount) {
        BlockMatrix rowMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(new MatrixDimensionValue(code, BigDecimal.valueOf(diffCount))), List.of(),
                QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        return new QuestionBlock(id, id, type, count, null, null, null, rowMatrix, null, null, null,
                BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null);
    }

    private static BlockMatrix percentDifficultyMatrix(String nb, String th, String vd, String vdc) {
        return new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(), List.of(),
                List.of(
                        new MatrixDimensionValue("NB", new BigDecimal(nb)),
                        new MatrixDimensionValue("TH", new BigDecimal(th)),
                        new MatrixDimensionValue("VD", new BigDecimal(vd)),
                        new MatrixDimensionValue("VDC", new BigDecimal(vdc))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
    }

    private static BlockMatrix countDifficultyMatrix(int nb, int th, int vd, int vdc) {
        return new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(
                        new MatrixDimensionValue("NB", BigDecimal.valueOf(nb)),
                        new MatrixDimensionValue("TH", BigDecimal.valueOf(th)),
                        new MatrixDimensionValue("VD", BigDecimal.valueOf(vd)),
                        new MatrixDimensionValue("VDC", BigDecimal.valueOf(vdc))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
    }

    private static String expectedFieldPath(JsonNode sent, JsonNode target) {
        String rawField = target.hasNonNull("field") ? target.path("field").asText() : null;
        if (rawField == null || rawField.isBlank() || rawField.startsWith("parts[")) {
            return rawField;
        }
        String sectionId = target.hasNonNull("sectionId") ? target.path("sectionId").asText() : null;
        if (sectionId == null) {
            return rawField;
        }
        String blockId = target.hasNonNull("blockId") ? target.path("blockId").asText() : null;
        JsonNode parts = sent.path("parts");
        for (int p = 0; p < parts.size(); p++) {
            JsonNode part = parts.get(p);
            if (part == null || part.isNull()) continue;
            String partPath = "parts[" + p + "]";
            String match = matchInSections(part.path("sections"), partPath + ".sections", sectionId, blockId, rawField);
            if (match != null) return match;
            match = matchInSections(part.path("subjectPool"), partPath + ".subjectPool", sectionId, blockId, rawField);
            if (match != null) return match;
            JsonNode options = part.path("options");
            for (int o = 0; o < options.size(); o++) {
                JsonNode option = options.get(o);
                if (option == null || option.isNull()) continue;
                String optPath = partPath + ".options[" + o + "]";
                match = matchInSections(option.path("sections"), optPath + ".sections", sectionId, blockId, rawField);
                if (match != null) return match;
                if (sectionId.equals(option.path("id").asText() + ":blocks")) {
                    return matchBlockInArray(option.path("blocks"), optPath, blockId, rawField);
                }
            }
        }
        return rawField;
    }

    private static String matchInSections(JsonNode sections, String basePath, String sectionId,
            String blockId, String rawField) {
        for (int s = 0; s < sections.size(); s++) {
            JsonNode section = sections.get(s);
            if (section == null || section.isNull()) continue;
            if (sectionId.equals(section.path("id").asText())) {
                return matchBlockInArray(section.path("blocks"), basePath + "[" + s + "]", blockId, rawField);
            }
        }
        return null;
    }

    private static String matchBlockInArray(JsonNode blocks, String sectionPath, String blockId, String rawField) {
        if (blockId != null) {
            for (int b = 0; b < blocks.size(); b++) {
                JsonNode block = blocks.get(b);
                if (block != null && !block.isNull() && blockId.equals(block.path("id").asText())) {
                    return sectionPath + ".blocks[" + b + "]." + rawField;
                }
            }
        }
        return sectionPath + "." + rawField;
    }

    private static String firstSubjectCode(JsonNode... docs) {
        for (JsonNode doc : docs) {
            if (doc == null || doc.isNull()) continue;
            for (JsonNode part : doc.path("parts")) {
                if (part == null || part.isNull()) continue;
                for (String key : List.of("sections", "subjectPool")) {
                    for (JsonNode s : part.path(key)) {
                        if (s != null && s.hasNonNull("subjectCode")) {
                            return s.path("subjectCode").asText();
                        }
                    }
                }
                for (JsonNode opt : part.path("options")) {
                    for (JsonNode s : opt.path("sections")) {
                        if (s != null && s.hasNonNull("subjectCode")) {
                            return s.path("subjectCode").asText();
                        }
                    }
                }
            }
        }
        return "TOAN";
    }

    private void ensureKnowledgeNodes(JsonNode node, List<UUID> createdLocally) {
        if (node == null || node.isNull()) return;
        Set<UUID> candidates = new LinkedHashSet<>();
        collectNodeIds(node, candidates);
        for (UUID id : candidates) {
            Integer exists = jdbc.queryForObject("SELECT count(*) FROM catalog.catalog_item WHERE id = ?",
                    Integer.class, id);
            if (exists != null && exists == 0) {
                String code = "T6N_" + id.toString().replace("-", "").substring(0, 12);
                jdbc.update("""
                        INSERT INTO catalog.catalog_item (id, group_id, code, code_normalized, value,
                            name_vi, name_en, display_order, status, is_system, depth, path)
                        VALUES (?, ?, ?, ?,
                            (SELECT COALESCE(MAX(value), 0) + 1 FROM catalog.catalog_item WHERE group_id = ?),
                            ?, ?, 0, 1, false, 1, ?)
                        """, id, KNOWLEDGE_GROUP, code, code.toLowerCase(), KNOWLEDGE_GROUP,
                        code, code, "/" + id + "/");
                createdLocally.add(id);
            }
        }
    }

    private static void collectNodeIds(JsonNode node, Set<UUID> ids) {
        if (node.isObject()) {
            JsonNode nodeIds = node.get("nodeIds");
            if (nodeIds != null && nodeIds.isArray()) {
                nodeIds.forEach(item -> {
                    if (item.isTextual()) {
                        try {
                            ids.add(UUID.fromString(item.asText()));
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                });
            }
            node.fields().forEachRemaining(entry -> collectNodeIds(entry.getValue(), ids));
        } else if (node.isArray()) {
            node.forEach(item -> collectNodeIds(item, ids));
        }
    }

    private static JsonNode readCasesFile(String fileName) {
        for (Path dir : List.of(
                Path.of("..", "contracts", "exam-structure", "cases"),
                Path.of("contracts", "exam-structure", "cases"))) {
            Path file = dir.resolve(fileName).normalize();
            if (Files.isRegularFile(file)) {
                try {
                    return CASE_MAPPER.readTree(file.toFile());
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }
        }
        throw new IllegalStateException("Could not locate contracts/exam-structure/cases/" + fileName);
    }

    private JsonNode structure(UUID examId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private JsonNode check(UUID examId) throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId)
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private org.springframework.test.web.servlet.ResultActions publish(UUID examId, String... pathIds) throws Exception {
        String key = UUID.randomUUID().toString();
        createdIdempotencyKeys.add(key);
        ObjectNode body = mapper.createObjectNode().put("expectedRevision", revisionOf(examId));
        ArrayNode paths = body.putArray("pathIds");
        for (String pathId : pathIds) {
            paths.add(pathId);
        }
        return mockMvc.perform(post("/api/v1/admin/exams/{id}/publish", examId)
                .with(asUser(Permissions.EXAM_PUBLISH))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    private static List<JsonNode> collectIssues(JsonNode checkResult) {
        List<JsonNode> all = new ArrayList<>();
        for (JsonNode group : checkResult.path("groups")) {
            group.path("issues").forEach(all::add);
        }
        return all;
    }

    private static JsonNode findIssue(JsonNode checkResult, String code) {
        return collectIssues(checkResult).stream()
                .filter(issue -> code.equals(issue.path("code").asText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing issue " + code + " in " + checkResult));
    }

    private static JsonNode findGroup(JsonNode checkResult, String groupName) {
        for (JsonNode group : checkResult.path("groups")) {
            if (groupName.equals(group.path("group").asText())) {
                return group;
            }
        }
        throw new AssertionError("Missing check group " + groupName + " in " + checkResult);
    }

    private CatalogItemView findHamSoNode() {
        List<CatalogItemView> active = catalog.listActiveGroupItems("KNOWLEDGE");
        return active.stream()
                .filter(item -> item.nameVi() != null && item.nameVi().trim().equalsIgnoreCase("Hàm số"))
                .findFirst()
                .or(() -> active.stream()
                        .filter(item -> item.nameVi() != null && item.nameVi().contains("Hàm số"))
                        .min(Comparator.comparingInt(CatalogItemView::depth)))
                .orElseThrow(() -> new AssertionError("No active KNOWLEDGE node for Hàm số in catalog"));
    }

    private static boolean isDescendant(Map<UUID, CatalogItemView> byId, CatalogItemView node, UUID ancestorId) {
        Set<UUID> visited = new LinkedHashSet<>();
        UUID current = node.parentId();
        while (current != null && visited.add(current)) {
            if (current.equals(ancestorId)) {
                return true;
            }
            CatalogItemView parent = byId.get(current);
            current = parent == null ? null : parent.parentId();
        }
        return false;
    }

    private void seedReadySingleChoiceQuestion(String subjectCode, String gradeCode, String levelCode,
            UUID knowledgeItemId) {
        UUID subjectId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code = ?",
                UUID.class, TsaStructureFixtures.SUBJECT_GROUP, subjectCode);
        UUID gradeId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code = ?",
                UUID.class, GRADE_GROUP, gradeCode);
        UUID levelId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code = ?",
                UUID.class, LEVEL_GROUP, levelCode);
        UUID questionId = UUID.randomUUID();
        createdQuestions.add(questionId);
        jdbc.update("""
                INSERT INTO questionbank.question (
                    id, code, type, status, subject_item_id, grade_item_id, level_item_id, current_version_no, points
                )
                VALUES (?, ?, 'SINGLE_CHOICE', 'READY', ?, ?, ?, 1, 1)
                """, questionId, "T6-SC-" + questionId, subjectId, gradeId, levelId);
        jdbc.update("""
                INSERT INTO questionbank.question_knowledge (question_id, knowledge_item_id, is_primary)
                VALUES (?, ?, true)
                """, questionId, knowledgeItemId);
        ObjectNode body = mapper.createObjectNode().put("type", "SINGLE_CHOICE");
        ArrayNode options = body.putArray("options");
        options.addObject().put("id", "a").put("content", "A").put("correct", true);
        options.addObject().put("id", "b").put("content", "B").put("correct", false);
        options.addObject().put("id", "c").put("content", "C").put("correct", false);
        options.addObject().put("id", "d").put("content", "D").put("correct", false);
        ObjectNode snapshot = mapper.createObjectNode()
                .put("subjectItemId", subjectId.toString())
                .put("gradeItemId", gradeId.toString())
                .put("levelItemId", levelId.toString())
                .put("points", 1)
                .put("content", "Câu hỏi kiểm tra TSA AC 106");
        snapshot.set("body", body);
        jdbc.update("""
                INSERT INTO questionbank.question_version (question_id, version_no, snapshot, ready_at)
                VALUES (?, 1, ?::jsonb, now())
                """, questionId, snapshot.toString());
    }

    private long revisionOf(UUID examId) {
        return jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
    }

    private String hashOf(UUID examId) {
        return jdbc.queryForObject("SELECT structure_hash FROM exam.exam_structure WHERE exam_id = ?",
                String.class, examId);
    }

    private long publishedVersionCount(UUID examId) {
        return jdbc.queryForObject("SELECT count(*) FROM exam.exam_version WHERE exam_id = ?", Long.class, examId);
    }

    private UUID trackExam(UUID examId) {
        createdExams.add(examId);
        return examId;
    }

    private void deleteExam(UUID examId) {
        for (String table : List.of(
                "questionbank.question_usage_ledger",
                "exam.exam_check_unit",
                "exam.exam_check_job",
                "exam.exam_block_ref",
                "exam.exam_version",
                "exam.exam_check_run",
                "exam.exam_structure",
                "exam.exam_listing")) {
            jdbc.update("DELETE FROM " + table + " WHERE exam_id = ?", examId);
        }
        jdbc.update("DELETE FROM shared.outbox_event WHERE payload->>'examId' = ? OR payload->>'targetId' = ?",
                examId.toString(), examId.toString());
        jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
    }
}
