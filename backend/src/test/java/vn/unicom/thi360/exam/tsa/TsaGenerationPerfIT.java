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
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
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
import vn.unicom.thi360.questionbank.application.QuestionSourceAdapter;
import vn.unicom.thi360.questionbank.application.QuestionSupportDao;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Tag("perf")
@Transactional
class TsaGenerationPerfIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private PaperSolverPort port;
    @Autowired private CatalogLookup catalog;
    @Autowired private QuestionSupportDao support;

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

    /**
     * AC-8: every SQL statement the source runs under a TSA filter (candidates, counts, usage match, set explanation)
     * is explained as the adapter itself issues it, over at least 50,000 questions. The bulk sits in TOAN and the
     * filters read VAN, so the subject filter is selective and must use an index, never a full scan of the table.
     */
    @Test
    void sourceQueriesUnderTsaFilterUseIndexOverFiftyThousandQuestions() throws Exception {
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
        jdbc.execute("ANALYZE questionbank.question_knowledge");

        UUID vanSubjectId = fixture.subjectId("VAN");
        var unitRules = new QuestionSourcePort.UnitRules(
                List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE, QuestionType.SHORT_ANSWER,
                        QuestionType.MATCHING), List.of(4), List.of(3, 4));
        var filter = new QuestionSourcePort.Filter(
                vanSubjectId, List.of(), List.of(), QuestionType.QUESTION_SET, null, null,
                List.of(), List.of(), BigDecimal.ONE, null, List.of(),
                List.of(new QuestionSourcePort.ChildCondition(
                                1, 1, List.of(), QuestionType.SINGLE_CHOICE,
                                new QuestionSourcePort.ItemShape(null, null, null, null, null, List.of(4)), "TH"),
                        new QuestionSourcePort.ChildCondition(
                                3, 3, List.of(), QuestionType.TRUE_FALSE,
                                new QuestionSourcePort.ItemShape(null, null, null, null, List.of(3, 4), null), "TH")),
                List.of(), List.of(), List.of(), null, List.of(),
                QuestionSourcePort.AudioRequirement.ANY, List.of(), null, List.of(), null, unitRules);
        var singles = new QuestionSourcePort.Filter(
                vanSubjectId, List.of(), List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE), null, null,
                null, List.of(), List.of(), BigDecimal.ONE,
                new QuestionSourcePort.ItemShape(null, null, null, null, List.of(3, 4), null), List.of(), List.of(),
                List.of(), List.of(), List.of(), null, List.of(),
                QuestionSourcePort.AudioRequirement.ANY, List.of(), null, List.of(), null, unitRules);

        var recording = new RecordingJdbc(jdbc);
        var adapter = new QuestionSourceAdapter(recording, catalog, support, mapper);
        assertThat(adapter.findCandidates(filter, 20001)).hasSizeGreaterThanOrEqualTo(6);
        adapter.findCandidates(singles, 20001);
        adapter.countUnion(List.of(filter, singles));
        adapter.matching(filter, seeded.readingRootIds());
        adapter.explainSets(filter, 200);
        assertThat(recording.statements).hasSizeGreaterThanOrEqualTo(5);

        for (Statement statement : recording.statements) {
            String plan = recording.plain().queryForObject("EXPLAIN (FORMAT JSON) " + statement.sql(),
                    statement.params(), String.class);
            List<JsonNode> scans = new ArrayList<>();
            collectQuestionScans(mapper.readTree(plan).get(0).path("Plan"), scans);
            assertThat(scans).as(statement.sql()).isNotEmpty();
            assertThat(scans).as(statement.sql()).noneSatisfy(node ->
                    assertThat(node.path("Node Type").asText()).isEqualTo("Seq Scan"));
        }
    }

    private record Statement(String sql, SqlParameterSource params) {}

    /** Records each statement the adapter runs, with its bound parameters, before running it. */
    private static final class RecordingJdbc extends NamedParameterJdbcTemplate {
        private final List<Statement> statements = new ArrayList<>();
        private final NamedParameterJdbcTemplate plain;

        RecordingJdbc(JdbcTemplate jdbc) {
            super(jdbc);
            this.plain = new NamedParameterJdbcTemplate(jdbc);
        }

        NamedParameterJdbcTemplate plain() {
            return plain;
        }

        @Override
        public void query(String sql, SqlParameterSource params, RowCallbackHandler handler) {
            statements.add(new Statement(sql, params));
            super.query(sql, params, handler);
        }

        @Override
        public <T> List<T> query(String sql, SqlParameterSource params, RowMapper<T> mapper) {
            statements.add(new Statement(sql, params));
            return super.query(sql, params, mapper);
        }

        @Override
        public <T> List<T> queryForList(String sql, SqlParameterSource params, Class<T> type) {
            statements.add(new Statement(sql, params));
            return super.queryForList(sql, params, type);
        }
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
