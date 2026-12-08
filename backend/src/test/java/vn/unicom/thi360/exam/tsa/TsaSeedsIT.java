package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.unicom.thi360.exam.tsa.TsaCheckSupport.errors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.spi.PaperGenerationException;
import vn.unicom.thi360.exam.spi.PaperGenerationException.Reason;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.DevTsaContract;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.NumberedQuestion;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.support.PublishedExamSetSupport;

/**
 * T18 AC-2: DB-backed fixed-seed verification for TSA AC 10, 19, 20 and 105.
 */
class TsaSeedsIT extends AbstractIntegrationTest {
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

    /** UNI-1764 (08/12): Math is a matrix like HSA Math without default MAPID restriction. */
    @Test
    void tsaAc10MathMatrixHoldsStaysDeterministicAndVariesAtQuestion1() {
        DevTsaContract contract = TsaPaperReader.loadDevTsaContract(mapper);
        UUID fullExamId = TsaPaperReader.lookupExamId(jdbc, contract.fullExam());
        ServingExam serving = publishedExams.findServing(fullExamId).orElseThrow();
        String mathPartId = serving.version().parts().getFirst().id();
        PublishedExamPort.PublishedScoring frozenScoring = publishedExams
                .loadScoring(fullExamId, serving.version().versionNo())
                .orElseThrow();

        List<Long> seeds = TsaPaperReader.loadSeeds();
        Set<UUID> pos1Picks = new LinkedHashSet<>();

        for (int i = 0; i < seeds.size(); i++) {
            long seed = seeds.get(i);
            GeneratedPaper paper = solver.generate(
                    fullExamId, serving.version().versionNo(), List.of(mathPartId), List.of(), seed, Set.of());
            List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
            TsaPaperReader.assertMathMatrix(units, seed);
            TsaPaperReader.assertScoringOnePointPerQuestion(frozenScoring, units, seed);

            Set<UUID> seen = new LinkedHashSet<>();
            for (int p = 0; p < units.size(); p++) {
                NumberedQuestion unit = units.get(p);
                assertThat(unit.number()).isEqualTo(p + 1);
                assertThat(seen.add(unit.questionId())).as("seed %d duplicate question %d", seed, p + 1).isTrue();
                unit.assertValidTsaShape();
            }
            pos1Picks.add(units.getFirst().questionId());

            if (i < 5) {
                GeneratedPaper repeated = solver.generate(
                        fullExamId, serving.version().versionNo(), List.of(mathPartId), List.of(), seed, Set.of());
                assertThat(repeated).as("deterministic replay for seed %d", seed).isEqualTo(paper);
            }
        }
        assertThat(pos1Picks).as("at least 2 distinct questions chosen at question 1 across 20 seeds")
                .hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    void tsaAc19ReadingGeneratesTwoDistinctPassagesWithTenChildrenInAuthoredOrder() {
        DevTsaContract contract = TsaPaperReader.loadDevTsaContract(mapper);
        UUID readingExamId = TsaPaperReader.lookupExamId(jdbc, contract.readingExam());
        ServingExam serving = publishedExams.findServing(readingExamId).orElseThrow();
        assertThat(serving.version().parts()).hasSize(1);
        String partId = serving.version().parts().getFirst().id();
        PublishedExamPort.PublishedScoring frozenScoring = publishedExams
                .loadScoring(readingExamId, serving.version().versionNo())
                .orElseThrow();

        List<Long> seeds = TsaPaperReader.loadSeeds();
        for (int i = 0; i < seeds.size(); i++) {
            long seed = seeds.get(i);
            GeneratedPaper paper = solver.generate(
                    readingExamId, serving.version().versionNo(), List.of(partId), List.of(), seed, Set.of());
            List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
            assertThat(units).as("seed %d reading units", seed).hasSize(20);
            TsaPaperReader.assertScoringOnePointPerQuestion(frozenScoring, units, seed);

            Map<UUID, List<NumberedQuestion>> byRoot = new LinkedHashMap<>();
            Map<String, Integer> levels = new LinkedHashMap<>();
            for (int qIdx = 0; qIdx < units.size(); qIdx++) {
                NumberedQuestion unit = units.get(qIdx);
                assertThat(unit.number()).isEqualTo(qIdx + 1);
                assertThat(unit.rootType()).isEqualTo(QuestionType.QUESTION_SET);
                unit.assertValidTsaShape();
                byRoot.computeIfAbsent(unit.rootQuestionId(), ignored -> new ArrayList<>()).add(unit);
                levels.merge(unit.effectiveLevelCode(), 1, Integer::sum);
            }
            assertThat(byRoot).as("seed %d distinct reading passages", seed).hasSize(2);
            assertThat(levels).as("seed %d reading difficulty matrix", seed).isEqualTo(Map.of("NB", 4, "TH", 8, "VD", 8));

            List<List<NumberedQuestion>> sets = new ArrayList<>(byRoot.values());
            assertThat(units.subList(0, 10)).containsExactlyElementsOf(sets.get(0));
            assertThat(units.subList(10, 20)).containsExactlyElementsOf(sets.get(1));

            for (var entry : byRoot.entrySet()) {
                UUID rootId = entry.getKey();
                List<NumberedQuestion> children = entry.getValue();
                assertThat(children).hasSize(10);
                List<UUID> authoredChildIds = jdbc.queryForList("""
                        SELECT id FROM questionbank.question
                        WHERE parent_id = ? AND deleted_at IS NULL
                        ORDER BY position ASC NULLS LAST, id ASC
                        """, UUID.class, rootId);
                assertThat(authoredChildIds).hasSize(10);
                assertThat(children.stream().map(NumberedQuestion::questionId).toList())
                        .as("seed %d set %s authored child order", seed, rootId)
                        .containsExactlyElementsOf(authoredChildIds);
            }

            if (i < 3) {
                GeneratedPaper repeated = solver.generate(
                        readingExamId, serving.version().versionNo(), List.of(partId), List.of(), seed, Set.of());
                assertThat(repeated).isEqualTo(paper);
            }
        }
    }

    @Test
    void tsaAc20CustomReadingWithRangedSetsGeneratesTwoSetsTotallingTwelveQuestions() throws Exception {
        List<UUID> createdExams = new ArrayList<>();
        List<UUID> createdQuestions = new ArrayList<>();
        List<UUID> createdNodes = new ArrayList<>();
        List<String> idempotencyKeys = new ArrayList<>();
        var fixture = new TsaSourceFixture(jdbc, mapper, "AC20_" + UUID.randomUUID().toString().substring(0, 6));

        try {
            UUID vanNode = fixture.knowledgeRoot("VAN_AC20", "Đọc hiểu AC20");
            createdNodes.add(vanNode);

            for (int size : List.of(5, 5, 6, 6, 7, 7)) {
                var builder = fixture.set("VAN").grade("G12").level("TH").knowledge(vanNode);
                for (int c = 0; c < size; c++) {
                    builder.addChild(ch -> ch.type(QuestionType.SINGLE_CHOICE).options(4)
                            .grade("G12").level("TH").knowledge(vanNode));
                }
                createdQuestions.add(builder.insert().id());
            }

            UUID examId = TsaPaperReader.createExamViaApi(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                    "PART", "READING", null, "TSA-AC20", 30, BigDecimal.valueOf(12), idempotencyKeys);
            createdExams.add(examId);

            JsonNode current = TsaPaperReader.getStructure(mockMvc, mapper, asUser(Permissions.EXAM_VIEW), examId);
            String partId = current.path("parts").get(0).path("id").asText();
            long revision = current.path("revision").asLong();

            QuestionBlock rangedSet = new QuestionBlock(
                    "van-ranged-2x5-7", "Bài đọc tùy chỉnh", QuestionType.QUESTION_SET, 12, null, null,
                    null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                    List.of(), null, null, null, null, null, null,
                    new CountRange(2, 2), new CountRange(5, 7), null, null);
            ExamSection section = TsaStructureFixtures.readingSection(
                    "tsa-van-ac20", 12, MapidMode.MATRIX,
                    List.of(new MapidRule("src-van-ac20", MapidRuleType.SOURCE, null, List.of(vanNode), null, null, null)),
                    List.of(rangedSet));
            ExamPart part = TsaStructureFixtures.partOf(partId, 1, "Tư duy Đọc hiểu", 30, section);

            TsaStructureFixtures.putStructure(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, revision, List.of(part))
                    .andExpect(status().isOk());
            TsaPaperReader.confirmScoringReview(
                    mockMvc, mapper, asUser(Permissions.EXAM_VIEW, Permissions.EXAM_MODIFY), examId);

            JsonNode checkResult = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(checkResult.path("status").asText()).as(checkResult.toPrettyString()).isEqualTo("VALID");

            ExamListingFixture.fill(jdbc, examId);
            TsaPaperReader.publish(mockMvc, mapper, asUser(Permissions.EXAM_PUBLISH), jdbc, examId, idempotencyKeys)
                    .andExpect(status().isOk());

            for (long seed : TsaPaperReader.loadSeeds()) {
                GeneratedPaper paper = solver.generate(examId, 1, List.of(partId), List.of(), seed, Set.of());
                List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
                assertThat(units).as("seed %d AC-20 question count", seed).hasSize(12);

                Map<UUID, List<NumberedQuestion>> byRoot = new LinkedHashMap<>();
                for (int qIdx = 0; qIdx < units.size(); qIdx++) {
                    NumberedQuestion unit = units.get(qIdx);
                    assertThat(unit.number()).isEqualTo(qIdx + 1);
                    assertThat(unit.rootType()).isEqualTo(QuestionType.QUESTION_SET);
                    unit.assertValidTsaShape();
                    byRoot.computeIfAbsent(unit.rootQuestionId(), ignored -> new ArrayList<>()).add(unit);
                }
                assertThat(byRoot).as("seed %d distinct reading sets", seed).hasSize(2);
                int firstSize = byRoot.values().iterator().next().size();
                assertThat(units.subList(0, firstSize)).containsExactlyElementsOf(new ArrayList<>(byRoot.values()).get(0));
                assertThat(units.subList(firstSize, 12)).containsExactlyElementsOf(new ArrayList<>(byRoot.values()).get(1));

                for (var entry : byRoot.entrySet()) {
                    assertThat(entry.getValue().size()).isBetween(5, 7);
                    List<UUID> authored = jdbc.queryForList("""
                            SELECT id FROM questionbank.question
                            WHERE parent_id = ? AND deleted_at IS NULL
                            ORDER BY position ASC NULLS LAST, id ASC
                            """, UUID.class, entry.getKey());
                    assertThat(entry.getValue().stream().map(NumberedQuestion::questionId).toList())
                            .containsExactlyElementsOf(authored);
                }
            }
        } finally {
            createdExams.forEach(id -> TsaPaperReader.deleteExam(jdbc, id));
            TsaPaperReader.deleteQuestions(jdbc, createdQuestions);
            TsaPaperReader.deleteKnowledgeNodes(jdbc, createdNodes);
            TsaPaperReader.deleteIdempotencyKeys(jdbc, idempotencyKeys);
            TsaPaperReader.bumpSourceRevision(jdbc, "VAN");
        }
    }

    @Test
    void tsaAc105PhysicsRespectsCrossRowThreeSetLimitAcross20SeedsAndBlocksWhenOnlyFourSetComboRemains()
            throws Exception {
        List<UUID> createdExams = new ArrayList<>();
        List<UUID> createdQuestions = new ArrayList<>();
        List<UUID> createdNodes = new ArrayList<>();
        List<String> idempotencyKeys = new ArrayList<>();
        var fixture = new TsaSourceFixture(jdbc, mapper, "AC105_" + UUID.randomUUID().toString().substring(0, 6));

        try {
            UUID rootNode = fixture.knowledgeRoot("LY_AC105_ROOT", "Vật lí AC105");
            UUID nodeA = fixture.knowledgeChild(rootNode, "LY_AC105_A", "Nhánh A");
            UUID nodeB = fixture.knowledgeChild(rootNode, "LY_AC105_B", "Nhánh B");
            createdNodes.addAll(List.of(rootNode, nodeA, nodeB));

            List<UUID> pair45Ids = new ArrayList<>();
            for (int size : List.of(4, 5)) {
                UUID id = insertScienceSet(fixture, nodeA, size);
                createdQuestions.add(id);
                pair45Ids.add(id);
            }
            for (int i = 0; i < 3; i++) {
                createdQuestions.add(insertScienceSet(fixture, nodeA, 3));
            }
            for (int i = 0; i < 2; i++) {
                createdQuestions.add(insertScienceSet(fixture, nodeB, 5));
            }

            UUID examId = TsaPaperReader.createExamViaApi(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                    "SUBJECT", null, "LY", "TSA-AC105", 30, BigDecimal.valueOf(14), idempotencyKeys);
            createdExams.add(examId);

            JsonNode current = TsaPaperReader.getStructure(mockMvc, mapper, asUser(Permissions.EXAM_VIEW), examId);
            String partId = current.path("parts").get(0).path("id").asText();
            long revision = current.path("revision").asLong();

            QuestionBlock rowA = new QuestionBlock(
                    "ly-a", "Chùm A", QuestionType.QUESTION_SET, 9, null, null,
                    null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                    null, null, null, null, null, null, null,
                    new CountRange(2, 3), new CountRange(3, 5), null, null);
            QuestionBlock rowB = new QuestionBlock(
                    "ly-b", "Chùm B", QuestionType.QUESTION_SET, null, 1, 5,
                    null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                    null, null, null, null, null, null, null,
                    null, null, null, null);

            List<MapidRule> rules = List.of(
                    new MapidRule("src-ly-all", MapidRuleType.SOURCE, null, List.of(rootNode), null, null, null),
                    new MapidRule("src-ly-a", MapidRuleType.SOURCE, "ly-a", List.of(nodeA), null, null, null),
                    new MapidRule("src-ly-b", MapidRuleType.SOURCE, "ly-b", List.of(nodeB), null, null, null));
            ExamSection section = new ExamSection(
                    "tsa-ly-ac105", "LY", 14, null, TsaStructureFixtures.scienceDefaultAnswerQuotas(),
                    null, null, List.of(rowA, rowB), List.of(), null,
                    MapidMode.MATRIX, rules, null, null, List.of());
            ExamPart part = TsaStructureFixtures.partOf(partId, 1, "Vật lí", 30, section);

            TsaStructureFixtures.putStructure(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, revision, List.of(part))
                    .andExpect(status().isOk());

            JsonNode validCheck = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(validCheck.path("status").asText()).as(validCheck.toPrettyString()).isEqualTo("VALID");

            ExamListingFixture.fill(jdbc, examId);
            TsaPaperReader.publish(mockMvc, mapper, asUser(Permissions.EXAM_PUBLISH), jdbc, examId, idempotencyKeys)
                    .andExpect(status().isOk());

            for (long seed : TsaPaperReader.loadSeeds()) {
                GeneratedPaper paper = solver.generate(examId, 1, List.of(partId), List.of(), seed, Set.of());
                List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
                assertThat(units).as("seed %d LY AC-105 total", seed).hasSize(14);

                Set<UUID> allSetRoots = new LinkedHashSet<>();
                Map<UUID, Integer> rowASizes = new LinkedHashMap<>();
                Map<UUID, Integer> rowBSizes = new LinkedHashMap<>();
                for (NumberedQuestion unit : units) {
                    assertThat(unit.rootType()).isEqualTo(QuestionType.QUESTION_SET);
                    unit.assertValidTsaShape();
                    allSetRoots.add(unit.rootQuestionId());
                    if ("ly-a".equals(unit.groupId())) {
                        rowASizes.merge(unit.rootQuestionId(), 1, Integer::sum);
                    } else if ("ly-b".equals(unit.groupId())) {
                        rowBSizes.merge(unit.rootQuestionId(), 1, Integer::sum);
                    }
                }
                assertThat(allSetRoots).as("seed %d total sets across rows (3 or 4)", seed).hasSizeBetween(3, 4);
                List<Integer> sortedA = new ArrayList<>(rowASizes.values());
                Collections.sort(sortedA);
                assertThat(sortedA.stream().mapToInt(Integer::intValue).sum()).as("seed %d row A total", seed).isEqualTo(9);
                assertThat(rowBSizes.values()).as("seed %d row B set must be 5", seed).containsExactly(5);
            }

            // UNI-1769: retiring the 4+5 pair leaves 3+3+3 + 5 (4 sets total, 14 questions). Without kind-level
            // set-total locking, check stays VALID, publish succeeds, and generation produces a 4-set 14-question paper.
            fixture.retireQuestions(pair45Ids);
            long revAfterPublish = jdbc.queryForObject(
                    "SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
            TsaStructureFixtures.putStructure(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, revAfterPublish, List.of(part))
                    .andExpect(status().isOk());

            JsonNode fourSetCheck = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
            assertThat(fourSetCheck.path("status").asText()).as(fourSetCheck.toPrettyString()).isEqualTo("VALID");
            assertThat(errors(fourSetCheck)).isEmpty();

            GeneratedPaper fourSetPaper = solver.generate(examId, 1, List.of(partId), List.of(), 101L, Set.of());
            List<NumberedQuestion> fourSetUnits = TsaPaperReader.readPaper(jdbc, mapper, fourSetPaper);
            assertThat(fourSetUnits).hasSize(14);
            Set<UUID> fourSetRoots = new LinkedHashSet<>();
            fourSetUnits.forEach(unit -> fourSetRoots.add(unit.rootQuestionId()));
            assertThat(fourSetRoots).as("generated paper uses 3+3+3 + 5 = 4 sets without template lock").hasSize(4);

            // Subject LY exam target can be changed to 10 while set and numeric-answer rules still apply.
            UUID ly10Id = TsaPaperReader.createExamViaApi(
                    mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                    "SUBJECT", null, "LY", "TSA-LY10", 20, BigDecimal.valueOf(10), idempotencyKeys);
            createdExams.add(ly10Id);
            JsonNode ly10Struct = TsaPaperReader.getStructure(mockMvc, mapper, asUser(Permissions.EXAM_VIEW), ly10Id);
            String ly10PartId = ly10Struct.path("parts").get(0).path("id").asText();
            long ly10Rev = ly10Struct.path("revision").asLong();

            QuestionBlock validTwoByFive = new QuestionBlock(
                    "ly10-sets", "Chùm 10", QuestionType.QUESTION_SET, 10, null, null,
                    null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                    null, null, null, null, null, null, null,
                    new CountRange(2, 2), new CountRange(5, 5), null, null);
            ExamSection validLy10 = new ExamSection(
                    "tsa-ly-10", "LY", 10, null, TsaStructureFixtures.scienceDefaultAnswerQuotas(),
                    null, null, List.of(validTwoByFive), List.of(), null,
                    MapidMode.ALL, List.of(), null, null, List.of());
            TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), ly10Id, ly10Rev,
                    List.of(TsaStructureFixtures.partOf(ly10PartId, 1, "Vật lí", 20, validLy10)))
                    .andExpect(status().isOk());

            // UNI-1769: subject LY exam target, set counts, and answer quotas can diverge from template defaults,
            // while real structural constraints (unsplittable set ranges) still reject save with 422.
            long ly10RevNext = jdbc.queryForObject(
                    "SELECT revision FROM exam.exam WHERE id = ?", Long.class, ly10Id);
            QuestionBlock oneSetOfTen = new QuestionBlock(
                    "ly10-one", "1 chùm", QuestionType.QUESTION_SET, 10, null, null,
                    null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                    null, null, null, null, null, null, null,
                    new CountRange(1, 1), new CountRange(10, 10), null, null);
            ExamSection oneSetLy10 = new ExamSection(
                    "tsa-ly-10", "LY", 10, null, TsaStructureFixtures.scienceDefaultAnswerQuotas(),
                    null, null, List.of(oneSetOfTen), List.of(), null,
                    MapidMode.ALL, List.of(), null, null, List.of());
            TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), ly10Id, ly10RevNext,
                    List.of(TsaStructureFixtures.partOf(ly10PartId, 1, "Vật lí", 20, oneSetLy10)))
                    .andExpect(status().isOk());

            long ly10RevAfterOneSet = jdbc.queryForObject(
                    "SELECT revision FROM exam.exam WHERE id = ?", Long.class, ly10Id);
            ExamSection withoutNumericLy10 = new ExamSection(
                    "tsa-ly-10", "LY", 10, null, new AnswerQuotas(MatrixUnit.COUNT, List.of()),
                    null, null, List.of(validTwoByFive), List.of(), null,
                    MapidMode.ALL, List.of(), null, null, List.of());
            TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), ly10Id, ly10RevAfterOneSet,
                    List.of(TsaStructureFixtures.partOf(ly10PartId, 1, "Vật lí", 20, withoutNumericLy10)))
                    .andExpect(status().isOk());

            long ly10RevAfterNoQuota = jdbc.queryForObject(
                    "SELECT revision FROM exam.exam WHERE id = ?", Long.class, ly10Id);
            QuestionBlock unsplittable = new QuestionBlock(
                    "ly10-unsplittable", "Không chia được", QuestionType.QUESTION_SET, 10, null, null,
                    null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                    null, null, null, null, null, null, null,
                    new CountRange(2, 2), new CountRange(3, 4), null, null);
            ExamSection badRangeLy10 = new ExamSection(
                    "tsa-ly-10", "LY", 10, null, new AnswerQuotas(MatrixUnit.COUNT, List.of()),
                    null, null, List.of(unsplittable), List.of(), null,
                    MapidMode.ALL, List.of(), null, null, List.of());
            TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), ly10Id, ly10RevAfterNoQuota,
                    List.of(TsaStructureFixtures.partOf(ly10PartId, 1, "Vật lí", 20, badRangeLy10)))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"));
        } finally {
            createdExams.forEach(id -> TsaPaperReader.deleteExam(jdbc, id));
            TsaPaperReader.deleteQuestions(jdbc, createdQuestions);
            TsaPaperReader.deleteKnowledgeNodes(jdbc, createdNodes);
            TsaPaperReader.deleteIdempotencyKeys(jdbc, idempotencyKeys);
            TsaPaperReader.bumpSourceRevision(jdbc, "LY");
        }
    }

    private static UUID insertScienceSet(TsaSourceFixture fixture, UUID nodeId, int size) {
        var builder = fixture.set("LY").grade("G12").level("TH").knowledge(nodeId);
        builder.addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                .grade("G12").level("TH").knowledge(nodeId));
        for (int i = 1; i < size; i++) {
            if (i % 2 == 1) {
                builder.addChild(c -> c.type(QuestionType.SINGLE_CHOICE).options(4)
                        .grade("G12").level("TH").knowledge(nodeId));
            } else {
                builder.addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4)
                        .grade("G12").level("TH").knowledge(nodeId));
            }
        }
        return builder.insert().id();
    }
}
