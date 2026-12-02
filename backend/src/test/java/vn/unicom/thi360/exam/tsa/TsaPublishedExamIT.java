package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.errors;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.issues;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.DevTsaContract;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.MathPosition;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.NumberedQuestion;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.Pick;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.ReadingPosition;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.ScienceTopicRow;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.support.PublishedExamSetSupport;

/**
 * T18 AC-1: DS-TSA-FULL check, serving version, Science witness numeric counts, 20-seed verification,
 * performance bounds, and position source-shortage check.
 */
class TsaPublishedExamIT extends AbstractIntegrationTest {
    private static final Logger log = LoggerFactory.getLogger(TsaPublishedExamIT.class);
    private static final String NUMERIC_KEY = "SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}";
    private static final List<String> SCIENCE_SUBJECTS = List.of("LY", "HOA", "SINH");
    private static final Map<String, Integer> SCIENCE_TOTALS = Map.of("LY", 14, "HOA", 13, "SINH", 13);
    private static final Map<String, Map<String, Integer>> SCIENCE_GRADES = Map.of(
            "LY", Map.of("G10", 5, "G11", 5, "G12", 4),
            "HOA", Map.of("G10", 3, "G11", 5, "G12", 5),
            "SINH", Map.of("G10", 3, "G11", 3, "G12", 7));
    private static final Map<String, Map<String, Integer>> SCIENCE_LEVELS = Map.of(
            "LY", Map.of("NB", 3, "TH", 5, "VD", 6),
            "HOA", Map.of("NB", 3, "TH", 6, "VD", 4),
            "SINH", Map.of("NB", 3, "TH", 6, "VD", 4));

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.useDatabase(registry, POSTGRES);
    }

    @Autowired private ApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private PublishedExamPort publishedExams;
    @Autowired private PaperSolverPort solver;

    @BeforeEach
    void build() {
        PublishedExamSetSupport.ensureBuilt(context);
    }

    @Test
    void dsTsaFullChecksValidPublishesAndSatisfiesTemplateAcross20Seeds() throws Exception {
        DevTsaContract contract = TsaPaperReader.loadDevTsaContract(mapper);
        UUID examId = TsaPaperReader.lookupExamId(jdbc, contract.fullExam());

        ServingExam serving = publishedExams.findServing(examId)
                .orElseThrow(() -> new AssertionError(contract.fullExam() + " must have a SERVING version"));
        assertThat(serving.status()).isEqualTo("PUBLISHED");
        assertThat(serving.version().state()).isEqualTo("SERVING");
        assertThat(serving.version().parts()).hasSize(3);
        assertThat(serving.servingPaths()).isNotEmpty();
        var defaultPath = serving.servingPaths().getFirst();
        assertThat(defaultPath.questionCount()).isEqualTo(100);
        assertThat(defaultPath.durationMinutes()).isEqualTo(150);
        assertThat(defaultPath.maxPoints()).isEqualByComparingTo("100");

        JsonNode storedCheck = mapper.readTree(jdbc.queryForObject(
                "SELECT result::text FROM exam.exam_check_run WHERE exam_id = ?", String.class, examId));
        assertThat(storedCheck.path("status").asText()).isEqualTo("VALID");
        UUID servingCheckRunId = jdbc.queryForObject(
                "SELECT check_run_id FROM exam.exam_version WHERE exam_id = ? AND state = 'SERVING' ORDER BY version_no DESC LIMIT 1",
                UUID.class, examId);

        JsonNode freshCheck;
        long checkMs;
        try {
            long checkStart = System.nanoTime();
            freshCheck = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            checkMs = (System.nanoTime() - checkStart) / 1_000_000;
            log.info("PERF TsaPublishedExamIT check {} ms={}", contract.fullExam(), checkMs);

            assertThat(freshCheck.path("status").asText()).as(freshCheck.toPrettyString()).isEqualTo("VALID");
            assertThat(errors(freshCheck)).isEmpty();
            assertThat(issues(freshCheck, "ANSWER_QUOTA_TOTAL_MISMATCH")).isEmpty();
            assertThat(issues(freshCheck, "ANSWER_QUOTA_DUPLICATE")).isEmpty();
            assertThat(checkMs).isLessThan(15_000L);

            verifyScienceAnswerQuotasInStructure(examId);
            verifyScienceCheckAchievedMatchesWitness(examId, freshCheck);
        } finally {
            // Preserve PublishedExamSetIT's join between exam_version.check_run_id and exam_check_run.id.
            jdbc.update("UPDATE exam.exam_check_run SET id = ? WHERE exam_id = ?", servingCheckRunId, examId);
        }

        List<MathPosition> appendixA = TsaPaperReader.loadAppendixA(mapper);
        List<ReadingPosition> readingPositions = TsaPaperReader.loadReadingPositions(mapper);
        String readingRootCode = TsaPaperReader.readingSourceRootCode(mapper);
        Map<String, List<ScienceTopicRow>> appendixBBySubject = new HashMap<>();
        for (String subject : SCIENCE_SUBJECTS) {
            appendixBBySubject.put(subject, TsaPaperReader.loadAppendixBForSubject(mapper, subject));
        }

        List<String> partIds = serving.version().parts().stream().map(PublishedExamPort.Part::id).toList();
        List<Long> seeds = TsaPaperReader.loadSeeds();
        long[] genMs = new long[seeds.size()];
        long maxGenMs = 0;

        for (int i = 0; i < seeds.size(); i++) {
            long seed = seeds.get(i);
            long genStart = System.nanoTime();
            GeneratedPaper paper = solver.generate(
                    examId, serving.version().versionNo(), partIds, List.of(), seed, Set.of());
            long elapsed = (System.nanoTime() - genStart) / 1_000_000;
            genMs[i] = elapsed;
            maxGenMs = Math.max(maxGenMs, elapsed);

            List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
            assertThat(units).as("seed %d total numbered questions", seed).hasSize(100);
            for (int qIdx = 0; qIdx < units.size(); qIdx++) {
                NumberedQuestion unit = units.get(qIdx);
                assertThat(unit.number()).isEqualTo(qIdx + 1);
                unit.assertValidTsaShape();
            }
            Set<UUID> uniqueQuestionIds = new HashSet<>();
            units.forEach(u -> uniqueQuestionIds.add(u.questionId()));
            assertThat(uniqueQuestionIds).as("seed %d distinct question IDs", seed).hasSize(100);

            assertMathUnits(units.subList(0, 40), appendixA, seed);
            assertReadingUnits(units.subList(40, 60), readingPositions, readingRootCode, seed);
            assertScienceUnits(units.subList(60, 100), appendixBBySubject, seed);
        }

        long[] sorted = Arrays.copyOf(genMs, genMs.length);
        Arrays.sort(sorted);
        long medianGenMs = (sorted[sorted.length / 2 - 1] + sorted[sorted.length / 2]) / 2;
        log.info("PERF TsaPublishedExamIT generate20 {} max={}ms median={}ms", contract.fullExam(), maxGenMs, medianGenMs);
        assertThat(maxGenMs).isLessThan(10_000L);
    }

    @Test
    void retiringAllQuestionsOfOneMathPositionReportsShortageAtThatExactPosition() throws Exception {
        DevTsaContract contract = TsaPaperReader.loadDevTsaContract(mapper);
        UUID examId = TsaPaperReader.lookupExamId(jdbc, contract.fullExam());
        UUID servingCheckRunId = jdbc.queryForObject(
                "SELECT check_run_id FROM exam.exam_version WHERE exam_id = ? AND state = 'SERVING' ORDER BY version_no DESC LIMIT 1",
                UUID.class, examId);

        JsonNode structureParts = mapper.readTree(jdbc.queryForObject(
                "SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?", String.class, examId)).path("parts");
        JsonNode mathSection = findSectionBySubject(structureParts, "TOAN");
        assertThat(mathSection.path("blocks")).hasSize(40);
        JsonNode pos26Block = mathSection.path("blocks").get(25);
        String pos26BlockId = pos26Block.path("id").asText();
        assertThat(pos26Block.path("questionType").asText()).isEqualTo(QuestionType.MATCHING.name());

        List<UUID> ruleNodeIds = new ArrayList<>();
        for (JsonNode rule : mathSection.path("mapidRules")) {
            if ("SOURCE".equals(rule.path("type").asText())
                    && pos26BlockId.equals(rule.path("groupId").asText())) {
                rule.path("nodeIds").forEach(id -> ruleNodeIds.add(UUID.fromString(id.asText())));
            }
        }
        assertThat(ruleNodeIds).as("position 26 SOURCE nodeIds").isNotEmpty();

        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(jdbc);
        List<String> nodePaths = named.queryForList(
                "SELECT path FROM catalog.catalog_item WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", ruleNodeIds), String.class);
        assertThat(nodePaths).isNotEmpty();

        List<UUID> toRetire = findMatchingPositionQuestions(named, "TOAN", QuestionType.MATCHING, "G12", "TH", nodePaths);
        assertThat(toRetire).as("READY questions matching Math position 26").isNotEmpty();

        try {
            named.update("UPDATE questionbank.question SET status = 'RETIRED' WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", toRetire));
            TsaPaperReader.bumpSourceRevision(jdbc, "TOAN");

            JsonNode invalidCheck = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(invalidCheck.path("status").asText()).as(invalidCheck.toPrettyString()).isEqualTo("INVALID");

            List<JsonNode> errorList = errors(invalidCheck);
            assertThat(errorList).as("errors after retiring position 26").isNotEmpty();
            assertThat(errorList).anySatisfy(err -> {
                assertThat(err.path("code").asText()).isEqualTo("ROW_SHORTAGE");
                assertThat(err.path("subjectCode").asText()).isEqualTo("TOAN");
                assertThat(err.path("target").path("blockId").asText()).isEqualTo(pos26BlockId);
            });
            assertThat(errorList).allSatisfy(err -> {
                assertThat(err.path("subjectCode").asText()).isEqualTo("TOAN");
                assertThat(err.path("target").path("blockId").asText()).isEqualTo(pos26BlockId);
            });
        } finally {
            named.update("UPDATE questionbank.question SET status = 'READY' WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", toRetire));
            TsaPaperReader.bumpSourceRevision(jdbc, "TOAN");
            JsonNode restored = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(restored.path("status").asText()).as("restored DS-TSA-FULL check").isEqualTo("VALID");
            jdbc.update("UPDATE exam.exam_check_run SET id = ? WHERE exam_id = ?", servingCheckRunId, examId);
        }
    }

    private void verifyScienceAnswerQuotasInStructure(UUID examId) throws Exception {
        JsonNode parts = mapper.readTree(jdbc.queryForObject(
                "SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?", String.class, examId)).path("parts");
        for (String subject : SCIENCE_SUBJECTS) {
            JsonNode section = findSectionBySubject(parts, subject);
            JsonNode quotas = section.path("answerQuotas");
            assertThat(quotas.path("unit").asText()).as("%s answerQuotas unit", subject).isEqualTo("COUNT");
            JsonNode items = quotas.path("items");
            assertThat(items).as("%s answerQuotas items", subject).hasSize(1);
            JsonNode item = items.get(0);
            assertThat(item.path("answerType").asText()).isEqualTo(QuestionType.SHORT_ANSWER.name());
            assertThat(item.path("value").asInt()).isEqualTo(1);
            assertThat(item.path("operator").asText()).isEqualTo("AT_LEAST");
            List<String> formats = new ArrayList<>();
            item.path("answerFormats").forEach(f -> formats.add(f.asText()));
            assertThat(formats).containsExactlyInAnyOrder("INTEGER", "DECIMAL", "FRACTION");
        }
    }

    private void verifyScienceCheckAchievedMatchesWitness(UUID examId, JsonNode checkResult) throws Exception {
        JsonNode witnessArray = mapper.readTree(jdbc.queryForObject(
                "SELECT witness::text FROM exam.exam_check_run WHERE exam_id = ?", String.class, examId));
        JsonNode subjects = checkResult.path("paths").path(0).path("subjects");
        assertThat(subjects.isArray() && !subjects.isEmpty()).isTrue();

        for (String subjectCode : SCIENCE_SUBJECTS) {
            List<Pick> picks = TsaPaperReader.extractWitnessPicksForSubject(witnessArray, "default", subjectCode);
            assertThat(picks).as("witness picks for %s", subjectCode).isNotEmpty();
            List<NumberedQuestion> units = TsaPaperReader.readPicks(jdbc, mapper, picks);
            assertThat(units).isNotEmpty();
            int expectedNumeric = TsaPaperReader.countNumericShortAnswers(units);
            assertThat(expectedNumeric).as("independent numeric count on witness for %s", subjectCode)
                    .isGreaterThanOrEqualTo(1);

            JsonNode quotaRow = findAnswerQuotaRow(subjects, subjectCode, NUMERIC_KEY);
            assertThat(quotaRow.path("required").asInt()).isEqualTo(1);
            assertThat(quotaRow.path("operator").asText()).isEqualTo("AT_LEAST");
            List<String> formats = new ArrayList<>();
            quotaRow.path("answerFormats").forEach(f -> formats.add(f.asText()));
            assertThat(formats).containsExactlyInAnyOrder("DECIMAL", "FRACTION", "INTEGER");
            assertThat(quotaRow.path("achieved").asInt())
                    .as("%s check achieved numeric count must equal independent witness count", subjectCode)
                    .isEqualTo(expectedNumeric);
        }
    }

    private static void assertMathUnits(
            List<NumberedQuestion> mathUnits, List<MathPosition> appendixA, long seed) {
        assertThat(mathUnits).hasSize(40);
        assertThat(appendixA).hasSize(40);
        for (int i = 0; i < 40; i++) {
            NumberedQuestion actual = mathUnits.get(i);
            MathPosition expected = appendixA.get(i);
            assertThat(actual.subjectCode()).isEqualTo("TOAN");
            assertThat(actual.rootType()).isNotEqualTo(QuestionType.QUESTION_SET);
            assertThat(actual.type()).as("seed %d pos %d type", seed, expected.position())
                    .isEqualTo(expected.answerType());
            assertThat(actual.ownGradeCode()).as("seed %d pos %d grade", seed, expected.position())
                    .isEqualTo(expected.gradeCode());
            assertThat(actual.ownLevelCode()).as("seed %d pos %d difficulty", seed, expected.position())
                    .isEqualTo(expected.difficultyCode());
            assertThat(actual.matchesAnyKnowledgeCode(expected.mapidCodes()))
                    .as("seed %d pos %d MAPID %s vs %s", seed, expected.position(),
                            actual.ancestorNodeCodes(), expected.mapidCodes())
                    .isTrue();
        }
    }

    private static void assertReadingUnits(
            List<NumberedQuestion> readingUnits,
            List<ReadingPosition> readingPositions,
            String readingRootCode,
            long seed) {
        assertThat(readingUnits).hasSize(20);
        assertThat(readingPositions).hasSize(10);
        Map<UUID, List<NumberedQuestion>> setsByRoot = new LinkedHashMap<>();
        for (NumberedQuestion unit : readingUnits) {
            assertThat(unit.subjectCode()).isEqualTo("VAN");
            assertThat(unit.rootType()).isEqualTo(QuestionType.QUESTION_SET);
            setsByRoot.computeIfAbsent(unit.rootQuestionId(), ignored -> new ArrayList<>()).add(unit);
        }
        assertThat(setsByRoot).as("seed %d reading distinct sets", seed).hasSize(2);
        List<List<NumberedQuestion>> sets = new ArrayList<>(setsByRoot.values());
        assertThat(readingUnits.subList(0, 10)).as("seed %d reading passage 1 contiguous", seed)
                .containsExactlyElementsOf(sets.get(0));
        assertThat(readingUnits.subList(10, 20)).as("seed %d reading passage 2 contiguous", seed)
                .containsExactlyElementsOf(sets.get(1));
        for (var entry : setsByRoot.entrySet()) {
            List<NumberedQuestion> children = entry.getValue();
            assertThat(children).as("seed %d reading set %s children", seed, entry.getKey()).hasSize(10);
            for (int i = 0; i < 10; i++) {
                NumberedQuestion child = children.get(i);
                ReadingPosition expected = readingPositions.get(i);
                assertThat(child.type()).as("seed %d reading pos %d type", seed, expected.position())
                        .isEqualTo(expected.answerType());
                assertThat(child.ownLevelCode()).as("seed %d reading pos %d difficulty", seed, expected.position())
                        .isEqualTo(expected.difficultyCode());
                assertThat(child.matchesAnyKnowledgeCode(Set.of(readingRootCode)))
                        .as("seed %d reading pos %d branch %s", seed, expected.position(), child.ancestorNodeCodes())
                        .isTrue();
            }
        }
    }

    private static void assertScienceUnits(
            List<NumberedQuestion> scienceUnits,
            Map<String, List<ScienceTopicRow>> appendixBBySubject,
            long seed) {
        assertThat(scienceUnits).hasSize(40);
        Map<String, List<NumberedQuestion>> bySubject = new LinkedHashMap<>();
        for (NumberedQuestion unit : scienceUnits) {
            bySubject.computeIfAbsent(unit.subjectCode(), ignored -> new ArrayList<>()).add(unit);
        }
        assertThat(bySubject.keySet()).containsExactlyElementsOf(SCIENCE_SUBJECTS);

        for (String subject : SCIENCE_SUBJECTS) {
            List<NumberedQuestion> units = bySubject.get(subject);
            assertThat(units).as("seed %d %s total", seed, subject).hasSize(SCIENCE_TOTALS.get(subject));

            Map<UUID, List<NumberedQuestion>> sets = new LinkedHashMap<>();
            Map<String, Integer> gradeCounts = new HashMap<>();
            Map<String, Integer> levelCounts = new HashMap<>();
            for (NumberedQuestion unit : units) {
                assertThat(unit.rootType())
                        .as("seed %d %s question %d must come from a QUESTION_SET (R-5)", seed, subject, unit.number())
                        .isEqualTo(QuestionType.QUESTION_SET);
                sets.computeIfAbsent(unit.rootQuestionId(), ignored -> new ArrayList<>()).add(unit);
                gradeCounts.merge(unit.effectiveGradeCode(), 1, Integer::sum);
                levelCounts.merge(unit.effectiveLevelCode(), 1, Integer::sum);
            }
            assertThat(sets).as("seed %d %s distinct set count", seed, subject).hasSize(3);
            for (var setEntry : sets.entrySet()) {
                assertThat(setEntry.getValue().size())
                        .as("seed %d %s set %s size", seed, subject, setEntry.getKey())
                        .isBetween(4, 5);
            }
            assertThat(gradeCounts).as("seed %d %s grades", seed, subject).isEqualTo(SCIENCE_GRADES.get(subject));
            assertThat(levelCounts).as("seed %d %s difficulties", seed, subject).isEqualTo(SCIENCE_LEVELS.get(subject));
            assertThat(TsaPaperReader.countNumericShortAnswers(units))
                    .as("seed %d %s numeric short answer count", seed, subject)
                    .isGreaterThanOrEqualTo(1);
            TsaPaperReader.assertTopicMatrixSatisfied(subject, appendixBBySubject.get(subject), units);
        }
    }

    private static JsonNode findSectionBySubject(JsonNode parts, String subjectCode) {
        assertThat(parts.isArray() && !parts.isEmpty()).isTrue();
        for (JsonNode part : parts) {
            for (JsonNode section : part.path("sections")) {
                if (subjectCode.equals(section.path("subjectCode").asText())) {
                    return section;
                }
            }
        }
        throw new AssertionError("No section found for subject " + subjectCode);
    }

    private static JsonNode findAnswerQuotaRow(JsonNode subjects, String subjectCode, String key) {
        for (JsonNode subject : subjects) {
            if (!subjectCode.equals(subject.path("subjectCode").asText())) {
                continue;
            }
            for (JsonNode row : subject.path("answerQuotas")) {
                if (key.equals(row.path("key").asText())) {
                    return row;
                }
            }
        }
        throw new AssertionError("No answerQuota row " + key + " for subject " + subjectCode);
    }

    private static List<UUID> findMatchingPositionQuestions(
            NamedParameterJdbcTemplate named,
            String subjectCode,
            QuestionType type,
            String gradeCode,
            String levelCode,
            List<String> nodePaths) {
        List<String> likeClauses = new ArrayList<>();
        var params = new MapSqlParameterSource()
                .addValue("subjectCode", subjectCode)
                .addValue("type", type.name())
                .addValue("gradeCode", gradeCode)
                .addValue("levelCode", levelCode);
        for (int i = 0; i < nodePaths.size(); i++) {
            String key = "pathPrefix" + i;
            params.addValue(key, nodePaths.get(i) + "%");
            likeClauses.add("ci.path LIKE :" + key);
        }
        return named.queryForList("""
                SELECT DISTINCT q.id
                FROM questionbank.question q
                JOIN catalog.catalog_item s ON s.id = q.subject_item_id AND s.code = :subjectCode
                JOIN catalog.catalog_item g ON g.id = q.grade_item_id AND g.code = :gradeCode
                JOIN catalog.catalog_item l ON l.id = q.level_item_id AND l.code = :levelCode
                JOIN questionbank.question_knowledge qk ON qk.question_id = q.id
                JOIN catalog.catalog_item ci ON ci.id = qk.knowledge_item_id
                WHERE q.parent_id IS NULL
                  AND q.deleted_at IS NULL
                  AND q.status = 'READY'
                  AND q.type = :type
                  AND (""" + String.join(" OR ", likeClauses) + ")",
                params, UUID.class);
    }
}
