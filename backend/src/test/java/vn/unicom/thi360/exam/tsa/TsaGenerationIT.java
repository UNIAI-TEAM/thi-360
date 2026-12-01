package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedGroup;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class TsaGenerationIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private PaperSolverPort port;

    @Test
    void partMathPositionRowsSatisfyAllFourConditionsStayDeterministicAndVaryAtPosition1() throws Exception {
        String suffix = "GEN_" + UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        var fixture = new TsaSourceFixture(jdbc, mapper, suffix);
        JsonNode appendixA;
        try (InputStream in = new ClassPathResource("tsa/appendix-a.json").getInputStream()) {
            appendixA = mapper.readTree(in);
        }

        Map<String, UUID> knowledgeByCode = new LinkedHashMap<>();
        List<QuestionBlock> blocks = new ArrayList<>();
        List<MapidRule> rules = new ArrayList<>();
        Map<String, PositionExpectation> expectedByBlockId = new LinkedHashMap<>();

        for (JsonNode pos : appendixA.path("positions")) {
            int position = pos.path("position").asInt();
            String topic = pos.path("topic").asText();
            QuestionType answerType = QuestionType.valueOf(pos.path("answerType").asText());
            String grade = "G" + pos.path("grade").asInt();
            String difficulty = pos.path("difficulty").asText();

            List<UUID> nodeIds = new ArrayList<>();
            for (JsonNode codeNode : pos.path("mapid")) {
                String code = codeNode.asText();
                nodeIds.add(knowledgeByCode.computeIfAbsent(code, k -> fixture.knowledgeRoot(k, topic)));
            }

            for (int copy = 0; copy < 2; copy++) {
                var builder = fixture.single("TOAN")
                        .type(answerType)
                        .grade(grade)
                        .level(difficulty)
                        .points(BigDecimal.ONE)
                        .knowledge(nodeIds.getFirst());
                configureTsaShape(builder, answerType, copy);
                builder.insert();
            }

            String blockId = "pos-" + position;
            var matrix = new BlockMatrix(
                    MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                    List.of(new MatrixDimensionValue(grade, BigDecimal.ONE)),
                    List.of(new MatrixDimensionValue(difficulty, BigDecimal.ONE)),
                    List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
            blocks.add(new QuestionBlock(
                    blockId, "Vị trí " + position, answerType, 1, null, null, null, matrix,
                    null, null, null, BigDecimal.ONE, null, null, null, null, null, null,
                    null, null, null, null, null, null, null, null, Boolean.TRUE, topic));
            rules.add(new MapidRule("src-" + blockId, MapidRuleType.SOURCE, blockId, nodeIds, null, null, null));
            expectedByBlockId.put(blockId, new PositionExpectation(answerType, grade, difficulty, Set.copyOf(nodeIds)));
        }

        UUID examId = TsaStructureFixtures.insertPartExam(jdbc, "MATH", 60, BigDecimal.valueOf(40));
        ExamSection mathSection = TsaStructureFixtures.mathSection(
                "sec-toan", 40, null, null, MapidMode.MATRIX, rules, SectionLayout.POSITION, blocks);
        ExamPart mathPart = TsaStructureFixtures.partOf("p-math", 1, "Tư duy Toán học", 60, mathSection);
        // ExamStructureValidator trên 70267e1d vẫn chặn cứng > 30 nhóm (nâng lên 60 thuộc T6 chưa merge),
        // nên bài 40 vị trí ghi thẳng vào exam_structure qua codec trước khi tạo hàng phiên bản.
        String partsJson = new ExamStructureCodec(mapper)
                .writeParts(new ExamStructureDocument(List.of(mathPart))).toString();
        jdbc.update("UPDATE exam.exam_structure SET parts = ?::jsonb, structure_hash = ? WHERE exam_id = ?",
                partsJson, "tsa-part-math-40", examId);
        fixture.insertPublishedVersionFromWorkingCopy(examId, 1, "default");

        List<Long> seeds = loadSeeds();
        Set<UUID> pos1Picks = new LinkedHashSet<>();

        for (int i = 0; i < seeds.size(); i++) {
            long seed = seeds.get(i);
            GeneratedPaper paper = port.generate(examId, 1, List.of("p-math"), List.of(), seed, Set.of());
            assertThat(paper.parts()).hasSize(1);
            List<GeneratedGroup> groups = paper.parts().getFirst().sections().getFirst().groups();
            assertThat(groups).hasSize(40);

            Set<UUID> seenInPaper = new LinkedHashSet<>();
            for (int idx = 0; idx < 40; idx++) {
                String expectedId = "pos-" + (idx + 1);
                GeneratedGroup group = groups.get(idx);
                assertThat(group.groupId()).isEqualTo(expectedId);
                assertThat(group.questions()).hasSize(1);
                UUID qid = group.questions().getFirst().questionId();
                assertThat(seenInPaper.add(qid)).as("duplicate question at %s", expectedId).isTrue();
                assertMatchesDatabaseAttributes(qid, expectedByBlockId.get(expectedId), expectedId);
                if (idx == 0) {
                    pos1Picks.add(qid);
                }
            }

            if (i < 3) {
                GeneratedPaper repeated = port.generate(examId, 1, List.of("p-math"), List.of(), seed, Set.of());
                assertThat(repeated).isEqualTo(paper);
            }
        }

        assertThat(pos1Picks).hasSizeGreaterThanOrEqualTo(2);
    }

    private void assertMatchesDatabaseAttributes(UUID questionId, PositionExpectation expected, String blockId) {
        var row = jdbc.queryForMap("""
                SELECT q.type, g.code AS grade_code, l.code AS level_code
                FROM questionbank.question q
                LEFT JOIN catalog.catalog_item g ON g.id = q.grade_item_id
                LEFT JOIN catalog.catalog_item l ON l.id = q.level_item_id
                WHERE q.id = ?
                """, questionId);
        assertThat(QuestionType.valueOf((String) row.get("type"))).as("type of %s", blockId).isEqualTo(expected.type());
        assertThat((String) row.get("grade_code")).as("grade of %s", blockId).isEqualTo(expected.gradeCode());
        assertThat((String) row.get("level_code")).as("difficulty of %s", blockId).isEqualTo(expected.difficultyCode());

        List<UUID> attachedNodes = jdbc.queryForList(
                "SELECT knowledge_item_id FROM questionbank.question_knowledge WHERE question_id = ?",
                UUID.class, questionId);
        assertThat(attachedNodes).as("mapid of %s", blockId).anyMatch(expected.nodeIds()::contains);
    }

    private static void configureTsaShape(TsaSourceFixture.SingleBuilder builder, QuestionType type, int copy) {
        switch (type) {
            case SINGLE_CHOICE -> builder.options(4);
            case TRUE_FALSE -> builder.statements(copy % 2 == 0 ? 4 : 3);
            case SHORT_ANSWER -> builder.answerFormat(AnswerFormat.DECIMAL);
            case MATCHING -> builder.matching(3, 3);
            default -> { }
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

    private record PositionExpectation(QuestionType type, String gradeCode, String difficultyCode, Set<UUID> nodeIds) {
    }
}
