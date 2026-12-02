package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.errors;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.issues;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.ExamListingFixture;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.NumberedQuestion;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.support.PublishedExamSetSupport;

/**
 * T18 AC-8: TSA AC 83 and 103 end-to-end on SUBJECT HOA (13 questions), verifying dev source format diversity,
 * check validity, real publish, {@code config.resolvedQuotas}, 20-seed generation, and undeclared-type remainder fill.
 */
class TsaMixedQuotaGenerationIT extends AbstractIntegrationTest {
    private static final String NUMERIC_KEY = "SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}";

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
    void devHoaSourceIncludesTextAndUnformattedShortAnswersAlongsideNumeric() {
        assertDevHoaSourceHasTextAndUnformattedShortAnswers();
    }

    @Test
    void mixedPercent50ExactAnd10AtLeastResolvesTo7And2AndHoldsAcross20Seeds() throws Exception {
        assertDevHoaSourceHasTextAndUnformattedShortAnswers();

        List<UUID> createdExams = new ArrayList<>();
        List<String> idempotencyKeys = new ArrayList<>();
        try {
            AnswerQuotas quotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                    new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50)),
                    new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN,
                            AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)));

            PublishedHoa hoa = createPublishAndReadResolvedQuotas(quotas, createdExams, idempotencyKeys);
            assertThat(hoa.resolvedQuotas()).hasSize(2);
            assertExactQuota(hoa.resolvedQuotas().get(0), QuestionType.SINGLE_CHOICE, 7);
            assertAtLeastNumericQuota(hoa.resolvedQuotas().get(1), 2);

            for (long seed : TsaPaperReader.loadSeeds()) {
                GeneratedPaper paper = solver.generate(hoa.examId(), 1, List.of(hoa.partId()), List.of(), seed, Set.of());
                List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
                assertThat(units).as("seed %d HOA 50/10 question count", seed).hasSize(13);
                assertValidUnitSequence(units);
                assertThat(countType(units, QuestionType.SINGLE_CHOICE)).as("seed %d SC count", seed).isEqualTo(7);
                assertThat(TsaPaperReader.countNumericShortAnswers(units))
                        .as("seed %d numeric short-answer count", seed)
                        .isGreaterThanOrEqualTo(2);
            }
        } finally {
            createdExams.forEach(id -> TsaPaperReader.deleteExam(jdbc, id));
            TsaPaperReader.deleteIdempotencyKeys(jdbc, idempotencyKeys);
        }
    }

    @Test
    void mixedPercent35And35And10AtLeastResolves542AndFlipsTo452WhenReordered() throws Exception {
        assertDevHoaSourceHasTextAndUnformattedShortAnswers();

        List<UUID> createdExams = new ArrayList<>();
        List<String> idempotencyKeys = new ArrayList<>();
        try {
            AnswerQuotas scFirst = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                    new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(35)),
                    new AnswerQuota(QuestionType.TRUE_FALSE, BigDecimal.valueOf(35)),
                    new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN,
                            AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)));

            PublishedHoa examScFirst = createPublishAndReadResolvedQuotas(scFirst, createdExams, idempotencyKeys);
            assertThat(examScFirst.resolvedQuotas()).hasSize(3);
            assertExactQuota(examScFirst.resolvedQuotas().get(0), QuestionType.SINGLE_CHOICE, 5);
            assertExactQuota(examScFirst.resolvedQuotas().get(1), QuestionType.TRUE_FALSE, 4);
            assertAtLeastNumericQuota(examScFirst.resolvedQuotas().get(2), 2);

            for (long seed : TsaPaperReader.loadSeeds()) {
                GeneratedPaper paper = solver.generate(
                        examScFirst.examId(), 1, List.of(examScFirst.partId()), List.of(), seed, Set.of());
                List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
                assertThat(units).as("seed %d HOA 35/35/10 SC-first count", seed).hasSize(13);
                assertValidUnitSequence(units);
                assertThat(countType(units, QuestionType.SINGLE_CHOICE)).isEqualTo(5);
                assertThat(countType(units, QuestionType.TRUE_FALSE)).isEqualTo(4);
                assertThat(TsaPaperReader.countNumericShortAnswers(units)).isGreaterThanOrEqualTo(2);
            }

            AnswerQuotas tfFirst = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                    new AnswerQuota(QuestionType.TRUE_FALSE, BigDecimal.valueOf(35)),
                    new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(35)),
                    new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN,
                            AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)));

            PublishedHoa examTfFirst = createPublishAndReadResolvedQuotas(tfFirst, createdExams, idempotencyKeys);
            assertThat(examTfFirst.resolvedQuotas()).hasSize(3);
            assertExactQuota(examTfFirst.resolvedQuotas().get(0), QuestionType.TRUE_FALSE, 5);
            assertExactQuota(examTfFirst.resolvedQuotas().get(1), QuestionType.SINGLE_CHOICE, 4);
            assertAtLeastNumericQuota(examTfFirst.resolvedQuotas().get(2), 2);

            for (long seed : TsaPaperReader.loadSeeds()) {
                GeneratedPaper paper = solver.generate(
                        examTfFirst.examId(), 1, List.of(examTfFirst.partId()), List.of(), seed, Set.of());
                List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
                assertThat(units).as("seed %d HOA 35/35/10 TF-first count", seed).hasSize(13);
                assertValidUnitSequence(units);
                assertThat(countType(units, QuestionType.TRUE_FALSE)).isEqualTo(5);
                assertThat(countType(units, QuestionType.SINGLE_CHOICE)).isEqualTo(4);
                assertThat(TsaPaperReader.countNumericShortAnswers(units)).isGreaterThanOrEqualTo(2);
            }
        } finally {
            createdExams.forEach(id -> TsaPaperReader.deleteExam(jdbc, id));
            TsaPaperReader.deleteIdempotencyKeys(jdbc, idempotencyKeys);
        }
    }

    @Test
    void mixedCount10ExactAnd1AtLeastResolvesTo10And1AndHoldsAcross20Seeds() throws Exception {
        assertDevHoaSourceHasTextAndUnformattedShortAnswers();

        List<UUID> createdExams = new ArrayList<>();
        List<String> idempotencyKeys = new ArrayList<>();
        try {
            AnswerQuotas quotas = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                    new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.TEN),
                    new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                            AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)));

            PublishedHoa hoa = createPublishAndReadResolvedQuotas(quotas, createdExams, idempotencyKeys);
            assertThat(hoa.resolvedQuotas()).hasSize(2);
            assertExactQuota(hoa.resolvedQuotas().get(0), QuestionType.SINGLE_CHOICE, 10);
            assertAtLeastNumericQuota(hoa.resolvedQuotas().get(1), 1);

            for (long seed : TsaPaperReader.loadSeeds()) {
                GeneratedPaper paper = solver.generate(hoa.examId(), 1, List.of(hoa.partId()), List.of(), seed, Set.of());
                List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
                assertThat(units).as("seed %d HOA COUNT 10/1 question count", seed).hasSize(13);
                assertValidUnitSequence(units);
                assertThat(countType(units, QuestionType.SINGLE_CHOICE)).isEqualTo(10);
                assertThat(TsaPaperReader.countNumericShortAnswers(units)).isGreaterThanOrEqualTo(1);
            }
        } finally {
            createdExams.forEach(id -> TsaPaperReader.deleteExam(jdbc, id));
            TsaPaperReader.deleteIdempotencyKeys(jdbc, idempotencyKeys);
        }
    }

    @Test
    void mixedQuotaGeneratesWhenOnlyUndeclaredTypeFillsRemainderAndExcludesTextAndUnformattedFromNumericCount()
            throws Exception {
        List<UUID> createdExams = new ArrayList<>();
        List<UUID> createdQuestions = new ArrayList<>();
        List<UUID> createdNodes = new ArrayList<>();
        List<String> idempotencyKeys = new ArrayList<>();
        var fixture = new TsaSourceFixture(jdbc, mapper, "AC8UND_" + UUID.randomUUID().toString().substring(0, 6));

        try {
            UUID isolatedNode = fixture.knowledgeRoot("HOA_AC8_UNDECLARED", "Hóa AC-8 không khai");
            createdNodes.add(isolatedNode);

            // 5 + 4 + 4 = 13 units: 5 SC, 1 DECIMAL, 1 TEXT, 1 unformatted SA, and 5 undeclared TRUE_FALSE.
            createdQuestions.add(fixture.set("HOA").grade("G12").level("TH").knowledge(isolatedNode)
                    .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("TH").knowledge(isolatedNode))
                    .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("TH").knowledge(isolatedNode))
                    .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("TH").knowledge(isolatedNode))
                    .addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL).grade("G12").level("TH").knowledge(isolatedNode))
                    .addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.TEXT).grade("G12").level("TH").knowledge(isolatedNode))
                    .insert().id());
            createdQuestions.add(fixture.set("HOA").grade("G12").level("TH").knowledge(isolatedNode)
                    .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("TH").knowledge(isolatedNode))
                    .addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4).grade("G12").level("TH").knowledge(isolatedNode))
                    .addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(null).grade("G12").level("TH").knowledge(isolatedNode))
                    .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).grade("G12").level("TH").knowledge(isolatedNode))
                    .insert().id());
            createdQuestions.add(fixture.set("HOA").grade("G12").level("TH").knowledge(isolatedNode)
                    .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).grade("G12").level("TH").knowledge(isolatedNode))
                    .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).grade("G12").level("TH").knowledge(isolatedNode))
                    .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).grade("G12").level("TH").knowledge(isolatedNode))
                    .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).grade("G12").level("TH").knowledge(isolatedNode))
                    .insert().id());

            UUID examId = TsaPaperReader.createExamViaApi(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                    "SUBJECT", null, "HOA", "TSA-AC8-UND", 20, BigDecimal.valueOf(13), idempotencyKeys);
            createdExams.add(examId);

            JsonNode current = TsaPaperReader.getStructure(mockMvc, mapper, asUser(Permissions.EXAM_VIEW), examId);
            long rev = current.path("revision").asLong();
            ArrayNode parts = (ArrayNode) current.path("parts").deepCopy();
            ObjectNode partNode = (ObjectNode) parts.get(0);
            String partId = partNode.path("id").asText();
            partNode.put("durationMinutes", 20);
            partNode.put("maxPoints", 13);

            ObjectNode sectionNode = (ObjectNode) partNode.path("sections").get(0);
            sectionNode.remove("matrix");
            sectionNode.putArray("topicMatrix");
            sectionNode.put("mapidMode", "MATRIX");
            ArrayNode rules = sectionNode.putArray("mapidRules");
            ObjectNode srcRule = rules.addObject()
                    .put("id", "src-hoa-ac8")
                    .put("type", "SOURCE");
            srcRule.putArray("nodeIds").add(isolatedNode.toString());

            AnswerQuotas quotas = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                    new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(5)),
                    new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                            AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)));
            sectionNode.set("answerQuotas", mapper.valueToTree(quotas));

            TsaStructureFixtures.putStructureJson(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, rev, parts)
                    .andExpect(status().isOk());

            JsonNode checkResult = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(checkResult.path("status").asText()).as(checkResult.toPrettyString()).isEqualTo("VALID");
            assertThat(errors(checkResult)).isEmpty();
            JsonNode numericRow = findNumericCheckRow(checkResult);
            assertThat(numericRow.path("achieved").asInt())
                    .as("only DECIMAL counts toward numeric SHORT_ANSWER, never TEXT or unformatted")
                    .isEqualTo(1);

            ExamListingFixture.fill(jdbc, examId);
            TsaPaperReader.publish(mockMvc, mapper, asUser(Permissions.EXAM_PUBLISH), jdbc, examId, idempotencyKeys)
                    .andExpect(status().isOk());

            for (long seed : TsaPaperReader.loadSeeds()) {
                GeneratedPaper paper = solver.generate(examId, 1, List.of(partId), List.of(), seed, Set.of());
                List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
                assertThat(units).as("seed %d undeclared filler count", seed).hasSize(13);
                assertValidUnitSequence(units);
                assertThat(countType(units, QuestionType.SINGLE_CHOICE)).isEqualTo(5);
                assertThat(TsaPaperReader.countNumericShortAnswers(units)).isEqualTo(1);
                assertThat(countType(units, QuestionType.SHORT_ANSWER)).isEqualTo(3);
                assertThat(countType(units, QuestionType.TRUE_FALSE)).isEqualTo(5);
            }
        } finally {
            createdExams.forEach(id -> TsaPaperReader.deleteExam(jdbc, id));
            TsaPaperReader.deleteQuestions(jdbc, createdQuestions);
            TsaPaperReader.deleteKnowledgeNodes(jdbc, createdNodes);
            TsaPaperReader.deleteIdempotencyKeys(jdbc, idempotencyKeys);
            TsaPaperReader.bumpSourceRevision(jdbc, "HOA");
        }
    }

    private PublishedHoa createPublishAndReadResolvedQuotas(
            AnswerQuotas quotas, List<UUID> createdExams, List<String> idempotencyKeys) throws Exception {
        UUID examId = TsaPaperReader.createExamViaApi(
                mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                "SUBJECT", null, "HOA", "TSA-AC8", 20, BigDecimal.valueOf(13), idempotencyKeys);
        createdExams.add(examId);

        JsonNode current = TsaPaperReader.getStructure(mockMvc, mapper, asUser(Permissions.EXAM_VIEW), examId);
        long rev = current.path("revision").asLong();
        ArrayNode parts = (ArrayNode) current.path("parts").deepCopy();
        ObjectNode partNode = (ObjectNode) parts.get(0);
        String partId = partNode.path("id").asText();
        partNode.put("durationMinutes", 20);
        partNode.put("maxPoints", 13);

        ObjectNode sectionNode = (ObjectNode) partNode.path("sections").get(0);
        String sectionId = sectionNode.path("id").asText();
        sectionNode.set("answerQuotas", mapper.valueToTree(quotas));

        TsaStructureFixtures.putStructureJson(
                mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, rev, parts)
                .andExpect(status().isOk());

        JsonNode checkResult = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
        assertThat(checkResult.path("status").asText()).as(checkResult.toPrettyString()).isEqualTo("VALID");
        assertThat(errors(checkResult)).isEmpty();
        assertThat(issues(checkResult, "PERCENT_TOTAL_INVALID")).isEmpty();
        assertThat(issues(checkResult, "ANSWER_QUOTA_TOTAL_MISMATCH")).isEmpty();

        ExamListingFixture.fill(jdbc, examId);
        TsaPaperReader.publish(mockMvc, mapper, asUser(Permissions.EXAM_PUBLISH), jdbc, examId, idempotencyKeys)
                .andExpect(status().isOk());

        JsonNode versionConfig = TsaPaperReader.readVersionConfig(jdbc, mapper, examId, 1);
        JsonNode resolved = versionConfig.path("resolvedQuotas").path(sectionId).path("13").path("answerQuotas");
        assertThat(resolved.isArray() && !resolved.isEmpty())
                .as("resolvedQuotas for section %s on version 1", sectionId)
                .isTrue();
        return new PublishedHoa(examId, partId, sectionId, resolved);
    }

    private void assertDevHoaSourceHasTextAndUnformattedShortAnswers() {
        TsaPaperReader.DevTsaContract contract = TsaPaperReader.loadDevTsaContract(mapper);
        List<String> formats = jdbc.queryForList("""
                SELECT CASE WHEN u.type = 'SHORT_ANSWER' THEN uv.snapshot #>> '{body,answerFormat}' END
                FROM questionbank.question u
                JOIN questionbank.question r ON r.id = COALESCE(u.parent_id, u.id)
                JOIN catalog.catalog_item s ON s.id = r.subject_item_id AND s.code = 'HOA'
                JOIN questionbank.question_version uv ON uv.question_id = u.id AND uv.version_no = r.current_version_no
                WHERE r.parent_id IS NULL
                  AND r.deleted_at IS NULL
                  AND r.status = 'READY'
                  AND r.source_code LIKE ?
                  AND u.deleted_at IS NULL
                  AND u.type = 'SHORT_ANSWER'
                """, String.class, contract.questionPrefix() + "%");
        assertThat(formats).as("READY TSA HOA SHORT_ANSWER units in dev source").isNotEmpty();

        int textCount = 0;
        int unformattedCount = 0;
        int numericCount = 0;
        for (String fmt : formats) {
            if (fmt == null || fmt.isBlank()) {
                unformattedCount++;
            } else if (AnswerFormat.TEXT.name().equals(fmt)) {
                textCount++;
            } else if (TsaPaperReader.NUMERIC_FORMAT_CODES.contains(fmt)) {
                numericCount++;
            }
        }
        assertThat(textCount).as("HOA dev TEXT short-answer count").isGreaterThanOrEqualTo(1);
        assertThat(unformattedCount).as("HOA dev unformatted short-answer count").isGreaterThanOrEqualTo(1);
        assertThat(numericCount).as("HOA dev numeric short-answer count").isGreaterThanOrEqualTo(1);
        assertThat(formats.size()).as("type count differs from numeric-format count (P9-2)")
                .isGreaterThan(numericCount);
    }

    private static void assertValidUnitSequence(List<NumberedQuestion> units) {
        Set<UUID> seenIds = new LinkedHashSet<>();
        for (int i = 0; i < units.size(); i++) {
            NumberedQuestion unit = units.get(i);
            assertThat(unit.number()).isEqualTo(i + 1);
            assertThat(seenIds.add(unit.questionId())).isTrue();
            unit.assertValidTsaShape();
        }
    }

    private static void assertExactQuota(JsonNode row, QuestionType type, int value) {
        assertThat(row.path("answerType").asText()).isEqualTo(type.name());
        assertThat(row.path("value").asInt()).isEqualTo(value);
        assertThat(row.has("operator") && "AT_LEAST".equals(row.path("operator").asText())).isFalse();
    }

    private static void assertAtLeastNumericQuota(JsonNode row, int value) {
        assertThat(row.path("answerType").asText()).isEqualTo(QuestionType.SHORT_ANSWER.name());
        assertThat(row.path("value").asInt()).isEqualTo(value);
        assertThat(row.path("operator").asText()).isEqualTo(AnswerQuotaOperator.AT_LEAST.name());
        List<String> formats = new ArrayList<>();
        row.path("answerFormats").forEach(f -> formats.add(f.asText()));
        assertThat(formats).containsExactlyInAnyOrder("INTEGER", "DECIMAL", "FRACTION");
    }

    private static JsonNode findNumericCheckRow(JsonNode checkResult) {
        JsonNode quotas = checkResult.path("paths").path(0).path("subjects").path(0).path("answerQuotas");
        assertThat(quotas.isArray() && !quotas.isEmpty()).isTrue();
        for (JsonNode row : quotas) {
            if (NUMERIC_KEY.equals(row.path("key").asText())) {
                return row;
            }
        }
        throw new AssertionError("No numeric quota row " + NUMERIC_KEY + " in " + quotas);
    }

    private static int countType(List<NumberedQuestion> units, QuestionType type) {
        int count = 0;
        for (NumberedQuestion unit : units) {
            if (unit.type() == type) {
                count++;
            }
        }
        return count;
    }

    private record PublishedHoa(UUID examId, String partId, String sectionId, JsonNode resolvedQuotas) {
    }
}
