package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** T11 AC-6, spec mục 9: the whole-exam check of a TSA FULL exam on the full test source finishes under 15 seconds. */
@Tag("perf")
@Transactional
class TsaCheckPerfIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;

    @Test
    void tsaFullChecksUnderFifteenSeconds() throws Exception {
        var fixture = new TsaSourceFixture(jdbc, mapper, "CHECKPERF");
        var seeded = fixture.seedFullTsaSource(5, 6, 2);
        Map<String, UUID> nodes = seeded.knowledgeByCode();
        JsonNode appendixA = readJson("tsa/appendix-a.json");
        JsonNode appendixB = readJson("tsa/appendix-b.json");

        List<QuestionBlock> positions = new ArrayList<>();
        List<MapidRule> rules = new ArrayList<>();
        for (JsonNode position : appendixA.path("positions")) {
            String id = "pos-" + position.path("position").asInt();
            BlockMatrix matrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                    List.of(new MatrixDimensionValue("G" + position.path("grade").asInt(), BigDecimal.ONE)),
                    List.of(new MatrixDimensionValue(position.path("difficulty").asText(), BigDecimal.ONE)), List.of());
            positions.add(new QuestionBlock(id, position.path("content").asText(),
                    QuestionType.valueOf(position.path("answerType").asText()), 1, null, null, null, matrix,
                    null, null, null, BigDecimal.ONE, null, null, null, null, null, null,
                    null, null, null, null, null, null, null, null, Boolean.TRUE, position.path("topic").asText()));
            List<UUID> sources = new ArrayList<>();
            position.path("mapid").forEach(code -> sources.add(nodes.get(code.asText())));
            rules.add(new MapidRule("src-" + id, MapidRuleType.SOURCE, id, sources, null, null, null));
        }
        ExamSection math = TsaStructureFixtures.mathSection("tsa-toan", 40, null, null, MapidMode.MATRIX, rules,
                SectionLayout.POSITION, positions);
        ExamSection reading = TsaStructureFixtures.readingSection("tsa-van", 20, MapidMode.MATRIX,
                List.of(new MapidRule("src-van", MapidRuleType.SOURCE, null,
                        List.of(nodes.get(appendixB.path("readingSource").asText())), null, null, null)),
                List.of(TsaStructureFixtures.readingSetBlock("tsa-van-set", "Đọc hiểu", 2, 10)));
        UUID examId = TsaStructureFixtures.insertFullExam(jdbc, 150, BigDecimal.valueOf(100));
        TsaCheckSupport.store(jdbc, mapper, entityManager, examId, List.of(
                TsaStructureFixtures.partOf("tsa-p1", 1, "Tư duy Toán học", 60, math),
                TsaStructureFixtures.partOf("tsa-p2", 2, "Tư duy Đọc hiểu", 30, reading),
                TsaStructureFixtures.partOf("tsa-p3", 3, "Tư duy Khoa học", 60, science("LY", 14, appendixB, nodes),
                        science("HOA", 13, appendixB, nodes), science("SINH", 13, appendixB, nodes))));

        long started = System.nanoTime();
        JsonNode result = TsaCheckSupport.check(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId);
        long ms = (System.nanoTime() - started) / 1_000_000;
        System.out.println("PERF tsa-check ms=" + ms + " status=" + result.path("status").asText());
        assertThat(result.path("status").asText()).as(TsaCheckSupport.errors(result).toString()).isEqualTo("VALID");
        assertThat(ms).isLessThan(15_000L);
    }

    private static ExamSection science(String subject, int count, JsonNode appendixB, Map<String, UUID> nodes) {
        List<TopicMatrixRow> rows = new ArrayList<>();
        int index = 1;
        for (JsonNode row : appendixB.path("rows")) {
            if (!subject.equals(row.path("subject").asText())) continue;
            List<UUID> rowNodes = new ArrayList<>();
            row.path("mapid").forEach(code -> rowNodes.add(nodes.get(code.asText())));
            List<TopicMatrixRow.Cell> cells = new ArrayList<>();
            for (String level : List.of("NB", "TH", "VD")) {
                if (row.path(level).asInt(0) > 0) cells.add(new TopicMatrixRow.Cell(level, row.path(level).asInt()));
            }
            rows.add(new TopicMatrixRow("tm-" + subject + "-" + index++, row.path("topic").asText(),
                    "G" + row.path("grade").asInt(), rowNodes, List.of(), cells, QuotaEnforcement.REQUIRED));
        }
        return TsaStructureFixtures.scienceSection("tsa-" + subject.toLowerCase(java.util.Locale.ROOT), subject, count,
                TsaStructureFixtures.scienceDefaultAnswerQuotas(), null, List.of(), rows);
    }

    private JsonNode readJson(String location) throws Exception {
        try (InputStream in = new ClassPathResource(location).getInputStream()) {
            return mapper.readTree(in);
        }
    }
}
