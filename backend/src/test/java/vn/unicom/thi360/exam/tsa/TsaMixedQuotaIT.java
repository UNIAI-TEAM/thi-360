package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.spi.PaperGenerationException;
import vn.unicom.thi360.exam.spi.PaperGenerationException.Reason;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class TsaMixedQuotaIT extends AbstractIntegrationTest {
    private static final List<Long> SEEDS = List.of(
            101L, 1_000_003L, 2_147_483_647L, 4_294_967_291L, 6_789_012_347L);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntityManager entityManager;
    @Autowired private PaperSolverPort port;

    @Test
    void mixedExactAndAtLeastDrawsUndeclaredFreeTypeOnOpenBlock() throws Exception {
        var fixture = newFixture("MIX1");
        UUID scope = fixture.knowledgeRoot("MIX_OPEN_FREE", "Scope mở");
        for (int i = 0; i < 5; i++) {
            fixture.single("HOA").type(QuestionType.SINGLE_CHOICE).options(4).knowledge(scope).insert();
        }
        fixture.single("HOA").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                .knowledge(scope).insert();
        for (int i = 0; i < 10; i++) {
            fixture.single("HOA").type(QuestionType.TRUE_FALSE).statements(4).knowledge(scope).insert();
        }
        insertTwoSets(fixture, scope, "SC", "SC", "TF", "DEC");

        var quotas = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(5)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                        AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)));
        UUID examId = saveSubjectSectionAndInsertVersion(fixture, "HOA", 13, quotas,
                List.of(setBlock(), openBlock("hoa-open", 5)), scope, 1);

        GeneratedPaper paper = port.generate(examId, 1, List.of("p1"), List.of(), 101L, Set.of());
        List<DbUnit> units = loadUnitsFromDb(paper);
        assertThat(units).hasSize(13);
        assertThat(countType(units, QuestionType.SINGLE_CHOICE)).isEqualTo(5);
        assertThat(countShortFormat(units, AnswerFormat.DECIMAL)).isEqualTo(2);
        assertThat(countType(units, QuestionType.TRUE_FALSE)).isEqualTo(6);
    }

    @Test
    void mixedPercent35_35_10On13ProducesExact5And4AndFlipsOnReorder() throws Exception {
        var fixture = newFixture("MIX2");
        UUID scope = fixture.knowledgeRoot("MIX_PCT_35", "Scope 35/35/10");
        for (int i = 0; i < 10; i++) {
            fixture.single("HOA").type(QuestionType.SINGLE_CHOICE).options(4).knowledge(scope).insert();
            fixture.single("HOA").type(QuestionType.TRUE_FALSE).statements(4).knowledge(scope).insert();
            fixture.single("HOA").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                    .knowledge(scope).insert();
        }
        for (int i = 0; i < 5; i++) {
            fixture.single("HOA").type(QuestionType.MATCHING).matching(3, 3).knowledge(scope).insert();
        }
        insertTwoSets(fixture, scope, "SC", "TF", "DEC", "MT");

        var scFirstQuotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(35)),
                new AnswerQuota(QuestionType.TRUE_FALSE, BigDecimal.valueOf(35)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN,
                        AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)));
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, "HOA", 60, BigDecimal.valueOf(13));
        putAndInsertVersion(fixture, examId, "HOA", 13, scFirstQuotas,
                List.of(setBlock(), openBlock("hoa-open", 5)), scope, 1);

        for (long seed : SEEDS) {
            GeneratedPaper paper = port.generate(examId, 1, List.of("p1"), List.of(), seed, Set.of());
            List<DbUnit> units = loadUnitsFromDb(paper);
            assertThat(units).hasSize(13);
            assertThat(countType(units, QuestionType.SINGLE_CHOICE)).isEqualTo(5);
            assertThat(countType(units, QuestionType.TRUE_FALSE)).isEqualTo(4);
            assertThat(countNumericShort(units)).isGreaterThanOrEqualTo(2);
        }

        var tfFirstQuotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.TRUE_FALSE, BigDecimal.valueOf(35)),
                new AnswerQuota(QuestionType.SINGLE_CHOICE, BigDecimal.valueOf(35)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.TEN,
                        AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)));
        putAndInsertVersion(fixture, examId, "HOA", 13, tfFirstQuotas,
                List.of(setBlock(), openBlock("hoa-open", 5)), scope, 2);

        for (long seed : SEEDS) {
            GeneratedPaper paper = port.generate(examId, 2, List.of("p1"), List.of(), seed, Set.of());
            List<DbUnit> units = loadUnitsFromDb(paper);
            assertThat(units).hasSize(13);
            assertThat(countType(units, QuestionType.TRUE_FALSE)).isEqualTo(5);
            assertThat(countType(units, QuestionType.SINGLE_CHOICE)).isEqualTo(4);
            assertThat(countNumericShort(units)).isGreaterThanOrEqualTo(2);
        }
    }

    @Test
    void disjointFormatExactQuotasCountSeparatelyAndRejectMissingFormat() throws Exception {
        var fixture = newFixture("MIX3");
        UUID scopeOk = fixture.knowledgeRoot("MIX_FMT_OK", "Đủ 2 định dạng");
        for (int i = 0; i < 7; i++) {
            fixture.single("TOAN").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.INTEGER)
                    .knowledge(scopeOk).insert();
            fixture.single("TOAN").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                    .knowledge(scopeOk).insert();
        }
        for (int i = 0; i < 5; i++) {
            fixture.single("TOAN").type(QuestionType.SHORT_ANSWER).answerFormat(null).knowledge(scopeOk).insert();
        }

        var quotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(50),
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.INTEGER)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.valueOf(50),
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.DECIMAL))));
        UUID okExamId = saveSubjectSectionAndInsertVersion(fixture, "TOAN", 10, quotas,
                List.of(openBlock("toan-open", 10)), scopeOk, 1);

        GeneratedPaper okPaper = port.generate(okExamId, 1, List.of("p1"), List.of(), 101L, Set.of());
        List<DbUnit> units = loadUnitsFromDb(okPaper);
        assertThat(units).hasSize(10);
        assertThat(countShortFormat(units, AnswerFormat.INTEGER)).isEqualTo(5);
        assertThat(countShortFormat(units, AnswerFormat.DECIMAL)).isEqualTo(5);
        assertThat(units.stream().filter(u -> u.answerFormat() == null).count()).isZero();

        UUID scopeIntOnly = fixture.knowledgeRoot("MIX_FMT_NO_DEC", "Chỉ có INTEGER");
        for (int i = 0; i < 12; i++) {
            fixture.single("TOAN").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.INTEGER)
                    .knowledge(scopeIntOnly).insert();
        }
        for (int i = 0; i < 5; i++) {
            fixture.single("TOAN").type(QuestionType.SHORT_ANSWER).answerFormat(null)
                    .knowledge(scopeIntOnly).insert();
        }
        UUID failExamId = saveSubjectSectionAndInsertVersion(fixture, "TOAN", 10, quotas,
                List.of(openBlock("toan-open", 10)), scopeIntOnly, 1);

        assertThatThrownBy(() -> port.generate(failExamId, 1, List.of("p1"), List.of(), 101L, Set.of()))
                .isInstanceOfSatisfying(PaperGenerationException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.GENERATION_FAILED));
    }

    @Test
    void restSemanticsRejectsTextFillerAndAcceptsTrueFalseFiller() throws Exception {
        var fixture = newFixture("MIX4");
        var quotas = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.INTEGER)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                        AnswerQuotaOperator.AT_LEAST, Set.of(AnswerFormat.DECIMAL))));

        UUID scopeTf = fixture.knowledgeRoot("MIX_REST_TF", "REST dùng Đúng/Sai");
        fixture.single("HOA").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.INTEGER)
                .knowledge(scopeTf).insert();
        for (int i = 0; i < 2; i++) {
            fixture.single("HOA").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                    .knowledge(scopeTf).insert();
        }
        for (int i = 0; i < 15; i++) {
            fixture.single("HOA").type(QuestionType.TRUE_FALSE).statements(4).knowledge(scopeTf).insert();
        }
        insertTwoSets(fixture, scopeTf, "TF", "TF", "TF", "TF");
        UUID okExamId = saveSubjectSectionAndInsertVersion(fixture, "HOA", 13, quotas,
                List.of(setBlock(), openBlock("hoa-open", 5)), scopeTf, 1);

        for (long seed : SEEDS) {
            GeneratedPaper paper = port.generate(okExamId, 1, List.of("p1"), List.of(), seed, Set.of());
            List<DbUnit> units = loadUnitsFromDb(paper);
            assertThat(units).hasSize(13);
            assertThat(countShortFormat(units, AnswerFormat.INTEGER)).isEqualTo(1);
            assertThat(countShortFormat(units, AnswerFormat.DECIMAL)).isGreaterThanOrEqualTo(1);
            assertThat(units).allSatisfy(u -> {
                if (u.type() == QuestionType.SHORT_ANSWER) {
                    assertThat(u.answerFormat()).isIn(AnswerFormat.INTEGER.name(), AnswerFormat.DECIMAL.name());
                }
            });
        }

        UUID scopeText = fixture.knowledgeRoot("MIX_REST_TEXT", "REST chỉ có TEXT");
        fixture.single("HOA").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.INTEGER)
                .knowledge(scopeText).insert();
        fixture.single("HOA").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL)
                .knowledge(scopeText).insert();
        for (int i = 0; i < 15; i++) {
            fixture.single("HOA").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.TEXT)
                    .knowledge(scopeText).insert();
        }
        insertTwoSets(fixture, scopeText, "TF", "TF", "TF", "TF");
        UUID failExamId = saveSubjectSectionAndInsertVersion(fixture, "HOA", 13, quotas,
                List.of(setBlock(), openBlock("hoa-open", 5)), scopeText, 1);

        assertThatThrownBy(() -> port.generate(failExamId, 1, List.of("p1"), List.of(), 101L, Set.of()))
                .isInstanceOfSatisfying(PaperGenerationException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.GENERATION_FAILED));
    }

    @Test
    void restSemanticsCountsSingleDecimalChildInsideQuestionSet() throws Exception {
        var fixture = newFixture("MIX5");
        UUID scopeSet = fixture.knowledgeRoot("MIX_REST_SET", "DECIMAL nằm trong chùm");
        fixture.set("HOA").knowledge(scopeSet)
                .addChild(c -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL).knowledge(scopeSet))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).knowledge(scopeSet))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(3).knowledge(scopeSet))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).knowledge(scopeSet))
                .insert();
        fixture.set("HOA").knowledge(scopeSet)
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).knowledge(scopeSet))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(3).knowledge(scopeSet))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(4).knowledge(scopeSet))
                .addChild(c -> c.type(QuestionType.TRUE_FALSE).statements(3).knowledge(scopeSet))
                .insert();
        fixture.single("HOA").type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.INTEGER)
                .knowledge(scopeSet).insert();
        for (int i = 0; i < 8; i++) {
            fixture.single("HOA").type(QuestionType.TRUE_FALSE).statements(4).knowledge(scopeSet).insert();
        }

        var setBlock = new QuestionBlock("hoa-sets", "Chùm", QuestionType.QUESTION_SET, null, 2, 4,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null,
                null, null, null, null, null);
        var quotas = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                        AnswerQuotaOperator.EXACT, Set.of(AnswerFormat.INTEGER)),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                        AnswerQuotaOperator.AT_LEAST, Set.of(AnswerFormat.DECIMAL))));
        UUID examId = saveSubjectSectionAndInsertVersion(fixture, "HOA", 13, quotas,
                List.of(setBlock, openBlock("hoa-open", 5)), scopeSet, 1);

        GeneratedPaper paper = port.generate(examId, 1, List.of("p1"), List.of(), 101L, Set.of());
        List<DbUnit> units = loadUnitsFromDb(paper);
        assertThat(units).hasSize(13);
        assertThat(countShortFormat(units, AnswerFormat.INTEGER)).isEqualTo(1);
        assertThat(countShortFormat(units, AnswerFormat.DECIMAL)).isEqualTo(1);
        assertThat(countType(units, QuestionType.TRUE_FALSE)).isEqualTo(11);
    }

    private UUID saveSubjectSectionAndInsertVersion(TsaSourceFixture fixture, String subjectCode, int count,
            AnswerQuotas quotas, List<QuestionBlock> blocks, UUID scopeNode, int versionNo) throws Exception {
        UUID examId = TsaStructureFixtures.insertSubjectExam(jdbc, subjectCode, 60, BigDecimal.valueOf(count));
        putAndInsertVersion(fixture, examId, subjectCode, count, quotas, blocks, scopeNode, versionNo);
        return examId;
    }

    private void putAndInsertVersion(TsaSourceFixture fixture, UUID examId, String subjectCode, int count,
            AnswerQuotas quotas, List<QuestionBlock> blocks, UUID scopeNode, int versionNo) throws Exception {
        long rev = jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
        var scopeRule = new MapidRule("scope-src", MapidRuleType.SOURCE, null, List.of(scopeNode), null, null, null);
        ExamSection section = new ExamSection("s1", subjectCode, count, null, quotas, null, null,
                blocks, List.of(), null, MapidMode.MATRIX, List.of(scopeRule), null,
                "TOAN".equals(subjectCode) ? SectionLayout.CUSTOM : null, List.of());
        ExamPart part = TsaStructureFixtures.partOf("p1", 1, "Phần 1", 60, section);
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
                SELECT u.type,
                       CASE WHEN u.type = 'SHORT_ANSWER' THEN uv.snapshot #>> '{body,answerFormat}' END AS answer_format
                FROM questionbank.question r
                JOIN questionbank.question u
                  ON ((r.type <> 'QUESTION_SET' AND u.id = r.id)
                   OR (r.type = 'QUESTION_SET' AND u.parent_id = r.id AND u.deleted_at IS NULL))
                JOIN questionbank.question_version uv
                  ON uv.question_id = u.id AND uv.version_no = r.current_version_no
                WHERE r.id IN (:rootIds)
                """, new MapSqlParameterSource("rootIds", rootIds),
                (rs, n) -> new DbUnit(QuestionType.valueOf(rs.getString("type")), rs.getString("answer_format")));
    }

    private TsaSourceFixture newFixture(String tag) {
        return new TsaSourceFixture(jdbc, mapper, tag + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 6));
    }

    /** Hóa TSA needs 2–3 sets of 3–5 children over the whole subject (spec R-5, D-19): two sets of four. */
    private static QuestionBlock setBlock() {
        return new QuestionBlock("hoa-sets", "Chùm", QuestionType.QUESTION_SET, null, 2, 4,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null, null,
                null, null, null, null, null);
    }

    /** Exactly two READY sets whose children have the given kinds: SC, TF, MT (matching) or DEC (numeric short answer). */
    private static void insertTwoSets(TsaSourceFixture fixture, UUID scope, String... children) {
        for (int set = 0; set < 2; set++) {
            var builder = fixture.set("HOA").knowledge(scope);
            for (String child : children) {
                builder.addChild(c -> {
                    c.knowledge(scope);
                    switch (child) {
                        case "SC" -> c.type(QuestionType.SINGLE_CHOICE).options(4);
                        case "TF" -> c.type(QuestionType.TRUE_FALSE).statements(4);
                        case "MT" -> c.type(QuestionType.MATCHING).matching(3, 3);
                        case "DEC" -> c.type(QuestionType.SHORT_ANSWER).answerFormat(AnswerFormat.DECIMAL);
                        default -> throw new IllegalArgumentException(child);
                    }
                });
            }
            builder.insert();
        }
    }

    private static QuestionBlock openBlock(String id, int count) {
        return TsaStructureFixtures.singleBlock(id, "Nhóm mở", null, count);
    }

    private static long countType(List<DbUnit> units, QuestionType type) {
        return units.stream().filter(u -> u.type() == type).count();
    }

    private static long countShortFormat(List<DbUnit> units, AnswerFormat format) {
        return units.stream()
                .filter(u -> u.type() == QuestionType.SHORT_ANSWER && format.name().equals(u.answerFormat()))
                .count();
    }

    private static long countNumericShort(List<DbUnit> units) {
        return units.stream()
                .filter(u -> u.type() == QuestionType.SHORT_ANSWER && u.answerFormat() != null
                        && TsaStructureFixtures.NUMERIC_FORMATS.stream().anyMatch(f -> f.name().equals(u.answerFormat())))
                .count();
    }

    private record DbUnit(QuestionType type, String answerFormat) {
    }
}
