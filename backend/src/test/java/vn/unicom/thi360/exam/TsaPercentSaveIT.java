package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaBasis;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class TsaPercentSaveIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;

    @Test
    void tsaMathSavesAndReadsBackOneDecimalPercentsInMatrixRowPercentAndAnswerQuotas() throws Exception {
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40"));

        BlockMatrix sectionMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                List.of(
                        new MatrixDimensionValue("G10", new BigDecimal("15")),
                        new MatrixDimensionValue("G11", new BigDecimal("37.5")),
                        new MatrixDimensionValue("G12", new BigDecimal("47.5"))
                ),
                List.of(
                        new MatrixDimensionValue("NB", new BigDecimal("10")),
                        new MatrixDimensionValue("TH", new BigDecimal("42.5")),
                        new MatrixDimensionValue("VD", new BigDecimal("35")),
                        new MatrixDimensionValue("VDC", new BigDecimal("12.5"))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);

        BlockMatrix rowMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                List.of(),
                List.of(
                        new MatrixDimensionValue("TH", new BigDecimal("33.3")),
                        new MatrixDimensionValue("VD", new BigDecimal("66.7"))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);

        QuestionBlock row1 = TsaStructureFixtures.percentBlock("row-1", "Một lựa chọn",
                QuestionType.SINGLE_CHOICE, new BigDecimal("33.3"), rowMatrix, null);
        QuestionBlock row2 = TsaStructureFixtures.percentBlock("row-2", "Trả lời ngắn",
                QuestionType.SHORT_ANSWER, new BigDecimal("66.7"), null, null);

        AnswerQuotas answerQuotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("27.5")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("17.5")),
                new AnswerQuota(QuestionType.MATCHING, new BigDecimal("5"))
        ));

        ExamSection section = TsaStructureFixtures.mathSection("sec-toan", 40, sectionMatrix, answerQuotas,
                null, List.of(), SectionLayout.CUSTOM, List.of(row1, row2));
        ExamPart part = TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60, section);

        long initialRev = structure(examId).path("revision").asLong();
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                initialRev, List.of(part)).andExpect(status().isOk());

        JsonNode savedSection = structure(examId).path("parts").get(0).path("sections").get(0);
        assertDimensionValues(savedSection.path("matrix").path("byGrade"), "15", "37.5", "47.5");
        assertDimensionValues(savedSection.path("matrix").path("byDifficulty"), "10", "42.5", "35", "12.5");

        JsonNode blocks = savedSection.path("blocks");
        assertThat(blocks.get(0).path("questionPercent").decimalValue()).isEqualByComparingTo("33.3");
        assertThat(blocks.get(1).path("questionPercent").decimalValue()).isEqualByComparingTo("66.7");
        assertDimensionValues(blocks.get(0).path("matrix").path("byDifficulty"), "33.3", "66.7");

        JsonNode quotaItems = savedSection.path("answerQuotas").path("items");
        assertQuotaValues(quotaItems, "50", "27.5", "17.5", "5");
        for (JsonNode item : quotaItems) {
            assertThat(item.has("operator")).isFalse();
            assertThat(item.has("answerFormats")).isFalse();
        }

        JsonNode storedQuotaItems = mapper.readTree(storedParts(examId))
                .path("parts").get(0).path("sections").get(0).path("answerQuotas").path("items");
        for (JsonNode item : storedQuotaItems) {
            assertThat(item.has("operator")).isFalse();
            assertThat(item.has("answerFormats")).isFalse();
        }
    }

    @Test
    void tsaChemistrySavesMixedPercentAnswerQuotasWithOperatorAndFormats() throws Exception {
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 60, new BigDecimal("13"));
        AnswerQuotas quotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("37.5")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN,
                        AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)
        ));
        ExamSection chemistry = TsaStructureFixtures.scienceSection("sec-hoa", "HOA", 13, quotas,
                null, List.of(), List.of());
        ExamPart part = TsaStructureFixtures.partOf("p-hoa", 1, "Hóa học", 60, chemistry);

        long initialRev = structure(examId).path("revision").asLong();
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                initialRev, List.of(part)).andExpect(status().isOk());

        JsonNode items = structure(examId).path("parts").get(0).path("sections").get(0)
                .path("answerQuotas").path("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("answerType").asText()).isEqualTo("SINGLE_CHOICE");
        assertThat(items.get(0).path("value").decimalValue()).isEqualByComparingTo("37.5");
        assertThat(items.get(0).has("operator")).isFalse();
        assertThat(items.get(0).has("answerFormats")).isFalse();

        assertThat(items.get(1).path("answerType").asText()).isEqualTo("SHORT_ANSWER");
        assertThat(items.get(1).path("value").decimalValue()).isEqualByComparingTo("10");
        assertThat(items.get(1).path("operator").asText()).isEqualTo("AT_LEAST");
        assertThat(texts(items.get(1).path("answerFormats")))
                .containsExactlyInAnyOrder("INTEGER", "DECIMAL", "FRACTION");
    }

    @Test
    void tsaRejectsInvalidPercentCountAndPointsMatrixCasesWithoutChangingRevisionOrHash() throws Exception {
        UUID mathExamId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40"));
        ExamPart mathBasePart = TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60,
                TsaStructureFixtures.mathSection());
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), mathExamId,
                structure(mathExamId).path("revision").asLong(), List.of(mathBasePart)).andExpect(status().isOk());

        BlockMatrix decimalCountMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                List.of(), List.of(new MatrixDimensionValue("NB", new BigDecimal("4.5"))), List.of(),
                QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        expectFieldInvalidUnchanged(mathExamId, partsWithMath(decimalCountMatrix, null, null),
                "sections.matrix.byDifficulty");

        BlockMatrix twoDecimalPercentGrade = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                List.of(new MatrixDimensionValue("G10", new BigDecimal("37.55"))), List.of(), List.of(),
                QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        expectFieldInvalidUnchanged(mathExamId, partsWithMath(twoDecimalPercentGrade, null, null),
                "sections.matrix.byGrade");

        AnswerQuotas twoDecimalQuota = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("37.55"))
        ));
        expectFieldInvalidUnchanged(mathExamId, partsWithMath(null, twoDecimalQuota, null),
                "sections.answerQuotas");

        QuestionBlock twoDecimalRowPercent = TsaStructureFixtures.percentBlock("row-bad", "Tỷ lệ 2 lẻ",
                QuestionType.SINGLE_CHOICE, new BigDecimal("37.55"), null, null);
        expectFieldInvalidUnchanged(mathExamId, partsWithMath(null, null, List.of(twoDecimalRowPercent)),
                "blocks.questionPercent");

        AnswerQuotas overHundredQuota = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("101"))
        ));
        expectFieldInvalidUnchanged(mathExamId, partsWithMath(null, overHundredQuota, null),
                "sections.answerQuotas");

        AnswerQuotas zeroCountQuota = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.ZERO)
        ));
        expectFieldInvalidUnchanged(mathExamId, partsWithMath(null, zeroCountQuota, null),
                "sections.answerQuotas");

        BlockMatrix pointsPercentMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                List.of(),
                List.of(
                        new MatrixDimensionValue("NB", new BigDecimal("37.5")),
                        new MatrixDimensionValue("TH", new BigDecimal("62.5"))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REFERENCE, QuotaBasis.POINTS);
        expectFieldInvalidUnchanged(mathExamId, partsWithMath(pointsPercentMatrix, null, null),
                "sections.matrix.byDifficulty");
    }

    @Test
    void bcaRejectsDecimalPercentAndNewQuotaTermsAndPreservesLegacySaveAndExactNormalization() throws Exception {
        UUID bcaId = TsaStructureFixtures.insertExam(jdbc, "bca", "SUBJECT", null, "TOAN",
                "SHARED", 60, new BigDecimal("40"));
        ExamPart bcaBasePart = TsaStructureFixtures.partOf("p-bca", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("sec-bca", 40, null, null, null, List.of(), null,
                        TsaStructureFixtures.mathSection().blocks()));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), bcaId,
                structure(bcaId).path("revision").asLong(), List.of(bcaBasePart)).andExpect(status().isOk());

        BlockMatrix decimalDifficulty = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                List.of(),
                List.of(
                        new MatrixDimensionValue("NB", new BigDecimal("10")),
                        new MatrixDimensionValue("TH", new BigDecimal("42.5")),
                        new MatrixDimensionValue("VD", new BigDecimal("35")),
                        new MatrixDimensionValue("VDC", new BigDecimal("12.5"))
                ),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        expectFieldInvalidUnchanged(bcaId, partsWithBca(decimalDifficulty, null, null),
                "sections.matrix.byDifficulty");

        QuestionBlock percentRow = TsaStructureFixtures.percentBlock("b-pct", "Dòng tỷ lệ",
                QuestionType.SINGLE_CHOICE, new BigDecimal("100"), null, null);
        expectFieldInvalidUnchanged(bcaId, partsWithBca(null, null, List.of(percentRow)),
                "blocks.questionPercent");

        AnswerQuotas bcaAtLeast = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.TEN, AnswerQuotaOperator.AT_LEAST, null)
        ));
        expectFieldInvalidUnchanged(bcaId, partsWithBca(null, bcaAtLeast, null), "sections.answerQuotas");

        AnswerQuotas bcaFormats = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN,
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.INTEGER))
        ));
        expectFieldInvalidUnchanged(bcaId, partsWithBca(null, bcaFormats, null), "sections.answerQuotas");

        for (AnswerQuotas legacyAllowed : List.of(
                new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("60")),
                        new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("40"))
                )),
                new AnswerQuotas(MatrixUnit.COUNT, List.of(
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.ZERO)
                )),
                new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                        new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("105"))
                ))
        )) {
            TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), bcaId,
                    revisionOf(bcaId), partsWithBca(null, legacyAllowed, null)).andExpect(status().isOk());
        }

        UUID bcaPlain = TsaStructureFixtures.insertExam(jdbc, "bca", "SUBJECT", null, "TOAN",
                "SHARED", 60, new BigDecimal("40"));
        UUID bcaExplicit = TsaStructureFixtures.insertExam(jdbc, "bca", "SUBJECT", null, "TOAN",
                "SHARED", 60, new BigDecimal("40"));
        AnswerQuotas plainQuotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("100"))
        ));
        ArrayNode plainParts = (ArrayNode) partsWithBca(null, plainQuotas, null);
        ArrayNode explicitParts = plainParts.deepCopy();
        ((ObjectNode) explicitParts.get(0).path("sections").get(0).path("answerQuotas").path("items").get(0))
                .put("operator", "EXACT");

        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), bcaPlain,
                revisionOf(bcaPlain), plainParts).andExpect(status().isOk());
        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), bcaExplicit,
                revisionOf(bcaExplicit), explicitParts).andExpect(status().isOk());

        String plainStored = storedParts(bcaPlain);
        String explicitStored = storedParts(bcaExplicit);
        JsonNode explicitStoredItem = mapper.readTree(explicitStored)
                .path("parts").get(0).path("sections").get(0).path("answerQuotas").path("items").get(0);
        assertThat(explicitStoredItem.has("operator")).isFalse();
        assertThat(explicitStoredItem.has("answerFormats")).isFalse();
        assertThat(explicitStored).isEqualTo(plainStored);
        assertThat(hashOf(bcaExplicit)).isEqualTo(hashOf(bcaPlain));
    }

    private JsonNode partsWithMath(BlockMatrix matrix, AnswerQuotas quotas, List<QuestionBlock> blocks) {
        List<QuestionBlock> resolvedBlocks = blocks != null ? blocks : TsaStructureFixtures.mathSection().blocks();
        ExamPart part = TsaStructureFixtures.partOf("p-toan", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("sec-toan", 40, matrix, quotas, null, List.of(),
                        SectionLayout.CUSTOM, resolvedBlocks));
        return toPartsJson(part);
    }

    private JsonNode partsWithBca(BlockMatrix matrix, AnswerQuotas quotas, List<QuestionBlock> blocks) {
        List<QuestionBlock> resolvedBlocks = blocks != null ? blocks : TsaStructureFixtures.mathSection().blocks();
        ExamPart part = TsaStructureFixtures.partOf("p-bca", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("sec-bca", 40, matrix, quotas, null, List.of(),
                        null, resolvedBlocks));
        return toPartsJson(part);
    }

    private JsonNode toPartsJson(ExamPart part) {
        return new ExamStructureCodec(mapper).writeParts(new ExamStructureDocument(List.of(part))).path("parts");
    }

    private void expectFieldInvalidUnchanged(UUID examId, JsonNode parts, String expectedField) throws Exception {
        long revBefore = revisionOf(examId);
        String hashBefore = hashOf(examId);
        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        revBefore, parts)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("STRUCTURE_FIELD_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value(expectedField));
        assertThat(revisionOf(examId)).as("revision unchanged after %s", expectedField).isEqualTo(revBefore);
        assertThat(hashOf(examId)).as("hash unchanged after %s", expectedField).isEqualTo(hashBefore);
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

    private String storedParts(UUID examId) {
        return jdbc.queryForObject("SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?",
                String.class, examId);
    }

    private static void assertDimensionValues(JsonNode array, String... expected) {
        assertThat(array).hasSize(expected.length);
        for (int i = 0; i < expected.length; i++) {
            assertThat(array.get(i).path("value").decimalValue()).isEqualByComparingTo(expected[i]);
        }
    }

    private static void assertQuotaValues(JsonNode array, String... expected) {
        assertThat(array).hasSize(expected.length);
        for (int i = 0; i < expected.length; i++) {
            assertThat(array.get(i).path("value").decimalValue()).isEqualByComparingTo(expected[i]);
        }
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asText()));
        return values;
    }
}
