package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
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
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class TsaPercentRowGenerationIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;
    @Autowired private PaperSolverPort port;

    @Test
    void fiftyFiftyPercentRowsTieBreakByOrderAndFeedRowMatrices() throws Exception {
        var fixture = newFixture("PCT1");
        UUID scope = fixture.knowledgeRoot("PCT_TIE", "Dòng tỷ lệ 50/50");
        for (int i = 0; i < 10; i++) {
            fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4).level("NB").knowledge(scope).insert();
            fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4).level("VD").knowledge(scope).insert();
        }

        var matrixNb = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(), List.of(),
                List.of(new MatrixDimensionValue("NB", BigDecimal.valueOf(100))),
                List.of(), QuotaEnforcement.REFERENCE, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        var matrixVd = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(), List.of(),
                List.of(new MatrixDimensionValue("VD", BigDecimal.valueOf(100))),
                List.of(), QuotaEnforcement.REFERENCE, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        var rowA = TsaStructureFixtures.percentBlock("row-a", "Nhận biết",
                QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50), matrixNb, null);
        var rowB = TsaStructureFixtures.percentBlock("row-b", "Vận dụng",
                QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(50), matrixVd, null);

        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, BigDecimal.valueOf(9));
        putAndInsertVersion(fixture, examId, 9, null, List.of(rowA, rowB), scope, 1);

        List<Long> seeds = loadSeeds();
        for (long seed : seeds) {
            GeneratedPaper paper = port.generate(examId, 1, List.of("p1"), List.of(), seed, java.util.Set.of());
            List<DbUnit> units = loadUnitsFromDb(paper);
            assertThat(units).hasSize(9);
            assertThat(units.stream().filter(u -> "NB".equals(u.levelCode())).count()).isEqualTo(5);
            assertThat(units.stream().filter(u -> "VD".equals(u.levelCode())).count()).isEqualTo(4);
        }

        putAndInsertVersion(fixture, examId, 9, null, List.of(rowB, rowA), scope, 2);
        for (long seed : seeds) {
            GeneratedPaper paper = port.generate(examId, 2, List.of("p1"), List.of(), seed, java.util.Set.of());
            List<DbUnit> units = loadUnitsFromDb(paper);
            assertThat(units).hasSize(9);
            assertThat(units.stream().filter(u -> "NB".equals(u.levelCode())).count()).isEqualTo(4);
            assertThat(units.stream().filter(u -> "VD".equals(u.levelCode())).count()).isEqualTo(5);
        }
    }

    @Test
    void threePercentRows60_30_10OnTarget20Generate12_6_2() throws Exception {
        var fixture = newFixture("PCT2");
        UUID scope = fixture.knowledgeRoot("PCT_20", "Dòng 60/30/10");
        for (int i = 0; i < 15; i++) {
            fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4).knowledge(scope).insert();
        }
        for (int i = 0; i < 10; i++) {
            fixture.single("TOAN").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                    .knowledge(scope).insert();
        }
        for (int i = 0; i < 5; i++) {
            fixture.single("TOAN").type(QuestionType.TRUE_FALSE).statements(4).knowledge(scope).insert();
        }

        List<QuestionBlock> blocks = List.of(
                TsaStructureFixtures.percentBlock("r-sc", "Một lựa chọn",
                        QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(60), null, null),
                TsaStructureFixtures.percentBlock("r-sa", "Điền đáp án",
                        QuestionType.SHORT_ANSWER, BigDecimal.valueOf(30), null, null),
                TsaStructureFixtures.percentBlock("r-tf", "Đúng/Sai",
                        QuestionType.TRUE_FALSE, BigDecimal.valueOf(10), null, null));
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, BigDecimal.valueOf(20));
        putAndInsertVersion(fixture, examId, 20, null, blocks, scope, 1);

        for (long seed : loadSeeds()) {
            GeneratedPaper paper = port.generate(examId, 1, List.of("p1"), List.of(), seed, java.util.Set.of());
            List<DbUnit> units = loadUnitsFromDb(paper);
            assertThat(units).hasSize(20);
            assertThat(countType(units, QuestionType.SINGLE_CHOICE)).isEqualTo(12);
            assertThat(countType(units, QuestionType.SHORT_ANSWER)).isEqualTo(6);
            assertThat(countType(units, QuestionType.TRUE_FALSE)).isEqualTo(2);
        }
    }

    @Test
    void exactFractionalAnswerQuotasGenerate20_11_7_2() throws Exception {
        var fixture = newFixture("PCT3");
        UUID scope = fixture.knowledgeRoot("PCT_40", "Dạng 50/27.5/17.5/5");
        for (int i = 0; i < 25; i++) {
            fixture.single("TOAN").type(QuestionType.SINGLE_CHOICE).options(4).knowledge(scope).insert();
        }
        for (int i = 0; i < 15; i++) {
            fixture.single("TOAN").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                    .knowledge(scope).insert();
        }
        for (int i = 0; i < 10; i++) {
            fixture.single("TOAN").type(QuestionType.TRUE_FALSE).statements(4).knowledge(scope).insert();
        }
        for (int i = 0; i < 5; i++) {
            fixture.single("TOAN").type(QuestionType.MATCHING).matching(3, 3).knowledge(scope).insert();
        }

        var quotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("27.5")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("17.5")),
                new AnswerQuota(QuestionType.MATCHING, new BigDecimal("5"))));
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, BigDecimal.valueOf(40));
        putAndInsertVersion(fixture, examId, 40, quotas,
                List.of(TsaStructureFixtures.singleBlock("open", "Nhóm mở", null, 40)), scope, 1);

        for (long seed : loadSeeds()) {
            GeneratedPaper paper = port.generate(examId, 1, List.of("p1"), List.of(), seed, java.util.Set.of());
            List<DbUnit> units = loadUnitsFromDb(paper);
            assertThat(units).hasSize(40);
            assertThat(countType(units, QuestionType.SINGLE_CHOICE)).isEqualTo(20);
            assertThat(countType(units, QuestionType.SHORT_ANSWER)).isEqualTo(11);
            assertThat(countType(units, QuestionType.TRUE_FALSE)).isEqualTo(7);
            assertThat(countType(units, QuestionType.MATCHING)).isEqualTo(2);
        }
    }

    private void putAndInsertVersion(TsaSourceFixture fixture, UUID examId, int count, AnswerQuotas quotas,
            List<QuestionBlock> blocks, UUID scopeNode, int versionNo) throws Exception {
        long rev = jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
        var scopeRule = new MapidRule("scope-src", MapidRuleType.SOURCE, null, List.of(scopeNode), null, null, null);
        ExamSection section = TsaStructureFixtures.mathSection("s1", count, null, quotas,
                MapidMode.MATRIX, List.of(scopeRule), SectionLayout.CUSTOM, blocks);
        ExamPart part = TsaStructureFixtures.partOf("p1", 1, "Toán", 60, section);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId, rev, List.of(part))
                .andExpect(status().isOk());
        entityManager.flush();
        entityManager.clear();
        fixture.insertPublishedVersionFromWorkingCopy(examId, versionNo, "default");
    }

    private List<DbUnit> loadUnitsFromDb(GeneratedPaper paper) {
        List<UUID> rootIds = new ArrayList<>();
        paper.parts().forEach(p -> p.sections().forEach(s -> s.groups().forEach(g ->
                g.questions().forEach(q -> rootIds.add(q.questionId())))));
        var named = new NamedParameterJdbcTemplate(jdbc);
        return named.query("""
                SELECT u.type, l.code AS level_code
                FROM questionbank.question r
                JOIN questionbank.question u
                  ON ((r.type <> 'QUESTION_SET' AND u.id = r.id)
                   OR (r.type = 'QUESTION_SET' AND u.parent_id = r.id AND u.deleted_at IS NULL))
                LEFT JOIN catalog.catalog_item l ON l.id = COALESCE(u.level_item_id, r.level_item_id)
                WHERE r.id IN (:rootIds)
                """, new MapSqlParameterSource("rootIds", rootIds),
                (rs, n) -> new DbUnit(QuestionType.valueOf(rs.getString("type")), rs.getString("level_code")));
    }

    private TsaSourceFixture newFixture(String tag) {
        return new TsaSourceFixture(jdbc, mapper, tag + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 6));
    }

    private static long countType(List<DbUnit> units, QuestionType type) {
        return units.stream().filter(u -> u.type() == type).count();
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

    private record DbUnit(QuestionType type, String levelCode) {
    }
}
