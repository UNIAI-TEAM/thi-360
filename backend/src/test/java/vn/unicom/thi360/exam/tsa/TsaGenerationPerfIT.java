package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.BlockMatrix;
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
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Tag("perf")
@Transactional
class TsaGenerationPerfIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private PaperSolverPort port;
    @Autowired private QuestionSourcePort source;

    @Test
    void tsaFullGenerates20SeedsUnderTenSeconds() throws Exception {
        var fixture = new TsaSourceFixture(jdbc, mapper, "PERF");
        var seeded = fixture.seedFullTsaSource(5, 6, 2);

        JsonNode appendixA = readJson("tsa/appendix-a.json");
        JsonNode appendixB = readJson("tsa/appendix-b.json");

        List<QuestionBlock> mathBlocks = new ArrayList<>();
        List<MapidRule> mathRules = new ArrayList<>();
        for (JsonNode pos : appendixA.path("positions")) {
            int position = pos.path("position").asInt();
            String topic = pos.path("topic").asText();
            QuestionType answerType = QuestionType.valueOf(pos.path("answerType").asText());
            String grade = "G" + pos.path("grade").asInt();
            String difficulty = pos.path("difficulty").asText();
            List<UUID> nodeIds = new ArrayList<>();
            for (JsonNode code : pos.path("mapid")) {
                nodeIds.add(seeded.knowledgeByCode().get(code.asText()));
            }
            String blockId = "pos-" + position;
            var matrix = new BlockMatrix(
                    MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                    List.of(new MatrixDimensionValue(grade, BigDecimal.ONE)),
                    List.of(new MatrixDimensionValue(difficulty, BigDecimal.ONE)),
                    List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
            mathBlocks.add(new QuestionBlock(
                    blockId, "Vị trí " + position, answerType, 1, null, null, null, matrix,
                    null, null, null, BigDecimal.ONE, null, null, null, null, null, null,
                    null, null, null, null, null, null, null, null, Boolean.TRUE, topic));
            mathRules.add(new MapidRule("src-" + blockId, MapidRuleType.SOURCE, blockId, nodeIds, null, null, null));
        }

        ExamSection mathSection = TsaStructureFixtures.mathSection(
                "tsa-toan", 40, null, null, MapidMode.MATRIX, mathRules, SectionLayout.POSITION, mathBlocks);
        UUID readingRootNode = seeded.knowledgeByCode().get(appendixB.path("readingSource").asText());
        ExamSection readingSection = TsaStructureFixtures.readingSection(
                "tsa-van", 20, MapidMode.MATRIX,
                List.of(new MapidRule("src-van", MapidRuleType.SOURCE, null, List.of(readingRootNode), null, null, null)),
                List.of(TsaStructureFixtures.readingSetBlock("tsa-van-set", "Đọc hiểu", 2, 10)));

        ExamSection physicsSection = buildScienceSection("LY", 14, appendixB, seeded.knowledgeByCode());
        ExamSection chemistrySection = buildScienceSection("HOA", 13, appendixB, seeded.knowledgeByCode());
        ExamSection biologySection = buildScienceSection("SINH", 13, appendixB, seeded.knowledgeByCode());

        List<ExamPart> parts = List.of(
                TsaStructureFixtures.partOf("tsa-p1", 1, "Tư duy Toán học", 60, mathSection),
                TsaStructureFixtures.partOf("tsa-p2", 2, "Tư duy Đọc hiểu", 30, readingSection),
                TsaStructureFixtures.partOf("tsa-p3", 3, "Tư duy Khoa học", 60,
                        physicsSection, chemistrySection, biologySection));
        List<String> partIds = List.of("tsa-p1", "tsa-p2", "tsa-p3");

        UUID examId = TsaStructureFixtures.insertFullExam(jdbc, 150, BigDecimal.valueOf(100));
        String partsJson = new ExamStructureCodec(mapper).writeParts(new ExamStructureDocument(parts)).toString();
        jdbc.update("UPDATE exam.exam_structure SET parts = ?::jsonb, structure_hash = ? WHERE exam_id = ?",
                partsJson, "tsa-full-perf", examId);
        fixture.insertPublishedVersionFromWorkingCopy(examId, 1, "default");

        List<Long> seeds = loadSeeds();
        long[] elapsedMs = new long[seeds.size()];
        long maxMs = 0;

        for (int i = 0; i < seeds.size(); i++) {
            long start = System.nanoTime();
            GeneratedPaper paper = port.generate(examId, 1, partIds, List.of(), seeds.get(i), Set.of());
            long ms = (System.nanoTime() - start) / 1_000_000;
            elapsedMs[i] = ms;
            maxMs = Math.max(maxMs, ms);
            assertThat(paper.parts()).hasSize(3);
            assertThat(paper.parts().stream().flatMap(p -> p.sections().stream())
                    .mapToInt(PaperSolverPort.GeneratedSection::questionCount).sum()).isEqualTo(100);
        }

        long[] sorted = Arrays.copyOf(elapsedMs, elapsedMs.length);
        Arrays.sort(sorted);
        long medianMs = sorted.length % 2 == 0
                ? (sorted[sorted.length / 2 - 1] + sorted[sorted.length / 2]) / 2
                : sorted[sorted.length / 2];
        System.out.println("PERF tsa-full max=" + maxMs + " median=" + medianMs);
        assertThat(maxMs).isLessThan(10_000L);
    }

    @Test
    void candidateQueryUnderTsaFilterUsesIndexOverFiftyThousandQuestions() throws Exception {
        var fixture = new TsaSourceFixture(jdbc, mapper, "EXPLAIN");
        var seeded = fixture.seedFullTsaSource(5, 6, 2);

        int existing = jdbc.queryForObject("SELECT count(*) FROM questionbank.question", Integer.class);
        int needed = Math.max(0, 50_000 - existing);
        if (needed > 0) {
            int sourceSize = seeded.mathRootIds().size();
            int copies = (needed + sourceSize - 1) / sourceSize;
            fixture.cloneQuestions(seeded.mathRootIds(), copies);
        }
        Integer totalQuestions = jdbc.queryForObject("SELECT count(*) FROM questionbank.question", Integer.class);
        assertThat(totalQuestions).isGreaterThanOrEqualTo(50_000);

        jdbc.execute("ANALYZE questionbank.question");
        jdbc.execute("ANALYZE questionbank.question_version");

        UUID vanSubjectId = fixture.subjectId("VAN");
        UUID thLevelId = fixture.levelId("TH");
        String explainJson = jdbc.queryForObject("""
                EXPLAIN (FORMAT JSON)
                SELECT q.id
                FROM questionbank.question q
                JOIN questionbank.question_version v
                  ON v.question_id = q.id AND v.version_no = q.current_version_no
                WHERE q.parent_id IS NULL
                  AND q.deleted_at IS NULL
                  AND q.status = 'READY'
                  AND q.subject_item_id = ?
                  AND q.type = 'QUESTION_SET'
                  AND NOT EXISTS (
                      SELECT 1 FROM questionbank.question c
                      WHERE c.parent_id = q.id AND c.deleted_at IS NULL AND c.points <> 1
                  )
                  AND NOT EXISTS (
                      SELECT 1
                      FROM questionbank.question c
                      JOIN questionbank.question_version cv
                        ON cv.question_id = c.id AND cv.version_no = q.current_version_no
                      WHERE c.parent_id = q.id
                        AND c.deleted_at IS NULL
                        AND NOT (
                            c.type IN ('SINGLE_CHOICE', 'TRUE_FALSE', 'SHORT_ANSWER', 'MATCHING')
                            AND (c.type <> 'SINGLE_CHOICE'
                                 OR coalesce(jsonb_array_length(cv.snapshot #> '{body,options}'), 0) = 4)
                            AND (c.type <> 'TRUE_FALSE'
                                 OR coalesce(jsonb_array_length(cv.snapshot #> '{body,statements}'), 0) IN (3, 4))
                        )
                  )
                  AND EXISTS (
                      SELECT 1 FROM questionbank.question c
                      WHERE c.parent_id = q.id
                        AND c.deleted_at IS NULL
                        AND c.position BETWEEN 0 AND 0
                        AND c.type = 'SINGLE_CHOICE'
                        AND c.level_item_id = ?
                  )
                ORDER BY q.id
                LIMIT 20001
                """, String.class, vanSubjectId, thLevelId);

        JsonNode planRoot = mapper.readTree(explainJson).get(0).path("Plan");
        List<JsonNode> questionScans = new ArrayList<>();
        collectQuestionScans(planRoot, questionScans);
        assertThat(questionScans).isNotEmpty();
        assertThat(questionScans).noneSatisfy(node ->
                assertThat(node.path("Node Type").asText()).isEqualTo("Seq Scan"));

        var filter = new QuestionSourcePort.Filter(
                vanSubjectId, List.of(), List.of(), QuestionType.QUESTION_SET, null, null,
                List.of(), List.of(), BigDecimal.ONE, null, List.of(),
                List.of(new QuestionSourcePort.ChildCondition(
                        1, 1, List.of(), QuestionType.SINGLE_CHOICE,
                        new QuestionSourcePort.ItemShape(null, null, null, null, null, List.of(4)), "TH")),
                List.of(), List.of(), List.of(), null, List.of(),
                QuestionSourcePort.AudioRequirement.ANY, List.of(), null, List.of(), null,
                new QuestionSourcePort.UnitRules(
                        List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE,
                                QuestionType.SHORT_ANSWER, QuestionType.MATCHING),
                        List.of(4), List.of(3, 4)));
        assertThat(source.findCandidates(filter, 20001)).hasSizeGreaterThanOrEqualTo(6);
    }

    private static ExamSection buildScienceSection(String subjectCode, int count, JsonNode appendixB,
            Map<String, UUID> knowledgeByCode) {
        List<TopicMatrixRow> topicMatrix = new ArrayList<>();
        int rowIndex = 1;
        for (JsonNode row : appendixB.path("rows")) {
            if (!subjectCode.equals(row.path("subject").asText())) {
                continue;
            }
            List<UUID> nodeIds = new ArrayList<>();
            for (JsonNode code : row.path("mapid")) {
                nodeIds.add(knowledgeByCode.get(code.asText()));
            }
            List<TopicMatrixRow.Cell> cells = new ArrayList<>();
            for (String level : List.of("NB", "TH", "VD")) {
                int c = row.path(level).asInt(0);
                if (c > 0) {
                    cells.add(new TopicMatrixRow.Cell(level, c));
                }
            }
            topicMatrix.add(new TopicMatrixRow(
                    "tm-" + subjectCode.toLowerCase(java.util.Locale.ROOT) + "-" + rowIndex++,
                    row.path("topic").asText(),
                    "G" + row.path("grade").asInt(),
                    nodeIds, List.of(), cells, QuotaEnforcement.REQUIRED));
        }
        return TsaStructureFixtures.scienceSection(
                "tsa-" + subjectCode.toLowerCase(java.util.Locale.ROOT),
                subjectCode, count, TsaStructureFixtures.scienceDefaultAnswerQuotas(),
                null, List.of(), topicMatrix);
    }

    private static void collectQuestionScans(JsonNode node, List<JsonNode> scans) {
        if ("question".equals(node.path("Relation Name").asText())) {
            scans.add(node);
        }
        for (JsonNode child : node.path("Plans")) {
            collectQuestionScans(child, scans);
        }
    }

    private JsonNode readJson(String classpathLocation) throws Exception {
        try (InputStream in = new ClassPathResource(classpathLocation).getInputStream()) {
            return mapper.readTree(in);
        }
    }

    private static List<Long> loadSeeds() throws Exception {
        try (InputStream in = new ClassPathResource("exam/tsa/generation-seeds.txt").getInputStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return text.lines()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .map(Long::parseLong)
                    .toList();
        }
    }
}
