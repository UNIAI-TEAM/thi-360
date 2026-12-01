package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.api.ExamPreviewController.Compliance;
import vn.unicom.thi360.exam.application.structure.KindCheckRules;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.PartParticipation;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.QuotaBasis;
import vn.unicom.thi360.exam.domain.QuotaEnforcement;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.GroupWitness;
import vn.unicom.thi360.exam.domain.solver.QuestionPick;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.SolvePath;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** AC-3: tỷ lệ một chữ số thập phân ở các phép quy của T5, cổng MATRIX_NON_INTEGER và đối chứng POINTS. */
class PercentConversionTest {
    private static final List<BigDecimal> TSA_MATH_DIFFICULTY_PERCENTS = List.of(
            new BigDecimal("10"), new BigDecimal("42.5"), new BigDecimal("35"), new BigDecimal("12.5"));
    private static final ExamKindStructureRules TSA_RULES = new ExamKindStructureRules(
            60, 20, 1,
            List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE, QuestionType.SHORT_ANSWER,
                    QuestionType.MATCHING),
            null, true, true, List.of("TOAN"), List.of("TOAN"), true, null);

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void examCheckQuantitiesRowsApportionsOneDecimalPercents() {
        assertThat(ExamCheckQuantities.rows(TSA_MATH_DIFFICULTY_PERCENTS, MatrixUnit.PERCENT, 40))
                .containsExactly(4, 17, 14, 5);
        assertThat(ExamCheckQuantities.rows(TSA_MATH_DIFFICULTY_PERCENTS, MatrixUnit.PERCENT, 30))
                .containsExactly(3, 13, 10, 4);
        assertThat(ExamCheckQuantities.rows(List.of(new BigDecimal("50"), new BigDecimal("50")),
                MatrixUnit.PERCENT, 3)).containsExactly(2, 1);
        assertThat(ExamCheckQuantities.rows(List.of(new BigDecimal("33"), new BigDecimal("33"), new BigDecimal("34")),
                MatrixUnit.PERCENT, 10)).containsExactly(3, 3, 4);
    }

    @Test
    void examCheckDistributionResolveApportionsOneDecimalPercentsAndKeepsPointsExact() {
        BigDecimal[] forty = ExamCheckDistribution.resolve(TSA_MATH_DIFFICULTY_PERCENTS, MatrixUnit.PERCENT,
                BigDecimal.valueOf(40), QuotaBasis.QUESTION);
        assertThat(forty).hasSize(4);
        assertThat(forty[0]).isEqualByComparingTo("4");
        assertThat(forty[1]).isEqualByComparingTo("17");
        assertThat(forty[2]).isEqualByComparingTo("14");
        assertThat(forty[3]).isEqualByComparingTo("5");

        BigDecimal[] thirty = ExamCheckDistribution.resolve(TSA_MATH_DIFFICULTY_PERCENTS, MatrixUnit.PERCENT,
                BigDecimal.valueOf(30), QuotaBasis.QUESTION);
        assertThat(thirty).hasSize(4);
        assertThat(thirty[0]).isEqualByComparingTo("3");
        assertThat(thirty[1]).isEqualByComparingTo("13");
        assertThat(thirty[2]).isEqualByComparingTo("10");
        assertThat(thirty[3]).isEqualByComparingTo("4");

        BigDecimal[] points = ExamCheckDistribution.resolve(
                List.of(new BigDecimal("50"), new BigDecimal("50")), MatrixUnit.PERCENT,
                BigDecimal.valueOf(3), QuotaBasis.POINTS);
        assertThat(points).hasSize(2);
        assertThat(points[0]).isEqualByComparingTo("1.5");
        assertThat(points[1]).isEqualByComparingTo("1.5");
    }

    @Test
    void percentQuotaCountsApportionsOneDecimalPercents() {
        assertThat(PercentQuotaCounts.counts(TSA_MATH_DIFFICULTY_PERCENTS, MatrixUnit.PERCENT, 40))
                .containsExactly(4, 17, 14, 5);
        assertThat(PercentQuotaCounts.counts(TSA_MATH_DIFFICULTY_PERCENTS, MatrixUnit.PERCENT, 30))
                .containsExactly(3, 13, 10, 4);
    }

    @Test
    void matrixNonIntegerGateAllowsOneDecimalPercentOnlyForKindsWithRules() {
        BlockMatrix oneDecimalMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(), List.of(),
                List.of(
                        new MatrixDimensionValue("NB", new BigDecimal("10")),
                        new MatrixDimensionValue("TH", new BigDecimal("42.5")),
                        new MatrixDimensionValue("VD", new BigDecimal("35")),
                        new MatrixDimensionValue("VDC", new BigDecimal("12.5"))),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        AnswerQuotas oneDecimalQuotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("50")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("27.5")),
                new AnswerQuota(QuestionType.TRUE_FALSE, new BigDecimal("17.5")),
                new AnswerQuota(QuestionType.MATCHING, new BigDecimal("5"))));

        assertThat(issueCodes(document(oneDecimalMatrix, oneDecimalQuotas), "TSA", TSA_RULES))
                .doesNotContain("MATRIX_NON_INTEGER");
        assertThat(issueCodes(document(oneDecimalMatrix, null), "BCA", null))
                .contains("MATRIX_NON_INTEGER");

        BlockMatrix twoDecimalMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(), List.of(),
                List.of(new MatrixDimensionValue("NB", new BigDecimal("37.55")),
                        new MatrixDimensionValue("TH", new BigDecimal("62.45"))),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        assertThat(issueCodes(document(twoDecimalMatrix, null), "TSA", TSA_RULES))
                .contains("MATRIX_NON_INTEGER");

        AnswerQuotas twoDecimalQuotas = new AnswerQuotas(MatrixUnit.PERCENT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("37.55")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, new BigDecimal("62.45"))));
        assertThat(issueCodes(document(null, twoDecimalQuotas), "TSA", TSA_RULES))
                .contains("MATRIX_NON_INTEGER");

        BlockMatrix decimalCountMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(new MatrixDimensionValue("NB", new BigDecimal("4.5"))),
                List.of(), QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
        assertThat(issueCodes(document(decimalCountMatrix, null), "TSA", TSA_RULES))
                .contains("MATRIX_NON_INTEGER");
    }

    @Test
    void previewCompliancePointsReferenceStaysExact() {
        BlockMatrix pointsMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.PERCENT, List.of(),
                List.of(new MatrixDimensionValue("G11", new BigDecimal("50")),
                        new MatrixDimensionValue("G12", new BigDecimal("50"))),
                List.of(), List.of(), QuotaEnforcement.REFERENCE, QuotaEnforcement.REFERENCE, QuotaBasis.POINTS);
        QuestionBlock block = new QuestionBlock("b", "Đơn", QuestionType.SINGLE_CHOICE, 2, null, null, null, null,
                null, null, null, new BigDecimal("1.5"), null, null, null, null, null, null, null, null, null,
                null, null);
        ExamSection section = new ExamSection("s", "MATH", 2, null, null, pointsMatrix, null, List.of(block));
        ExamStructureDocument doc = new ExamStructureDocument(List.of(new ExamPart("p", 1, "Phần", 30, 2, 2, 2,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(3), List.of(section), List.of())));

        UUID q1 = UUID.randomUUID();
        UUID q2 = UUID.randomUUID();
        var u1 = new QuestionSourcePort.Unit(q1, null, QuestionType.SINGLE_CHOICE, "G11", "NB",
                List.of(), List.of(), new BigDecimal("1.5"));
        var u2 = new QuestionSourcePort.Unit(q2, null, QuestionType.SINGLE_CHOICE, "G12", "NB",
                List.of(), List.of(), new BigDecimal("1.5"));
        Map<QuestionSourcePort.VersionKey, QuestionSourcePort.Candidate> candidates = Map.of(
                new QuestionSourcePort.VersionKey(q1, 1), new QuestionSourcePort.Candidate(q1, 1, null, List.of(u1), null, null),
                new QuestionSourcePort.VersionKey(q2, 1), new QuestionSourcePort.Candidate(q2, 1, null, List.of(u2), null, null));
        SolvePath path = SolvePath.of(0, List.of(new SectionOnPath("MATH", "s", 2, null,
                List.of(GroupQuota.single("b", 2)))));
        Map<String, GroupWitness> witnesses = Map.of("b", new GroupWitness("b",
                List.of(new QuestionPick(q1.toString(), 1), new QuestionPick(q2.toString(), 1))));

        List<Compliance> rows = PreviewCompliance.evaluate(doc, path, witnesses, candidates, List.of(), List.of());
        Compliance g11 = rows.stream().filter(r -> "GRADE:G11".equals(r.criterion())).findFirst().orElseThrow();
        Compliance g12 = rows.stream().filter(r -> "GRADE:G12".equals(r.criterion())).findFirst().orElseThrow();
        assertThat(g11.required()).isEqualByComparingTo("1.5");
        assertThat(g12.required()).isEqualByComparingTo("1.5");
    }

    private List<String> issueCodes(ExamStructureDocument document, String kindCode, ExamKindStructureRules rules) {
        Exam exam = new Exam(UUID.randomUUID(), kindCode + "-1", kindCode, null, "SUBJECT", "PER_PART", 60,
                BigDecimal.valueOf(40), "RAW", Instant.EPOCH, UUID.randomUUID());
        exam.applyStructureSummary(40, false, false, 0);
        ExamCheckRules.KindHook hook = rules == null ? null
                : new ExamCheckRules.KindHook(new KindCheckRules(), ExamContext.of(exam, kindCode, "TOAN"), rules);
        return new ExamCheckRules(mapper, exam, document, Map.of(), Map.of(),
                ExamCheckRules.TemplateFacts.NONE, kindCode, hook).unrepresentable()
                .stream().map(issue -> issue.path("code").asText()).toList();
    }

    private static ExamStructureDocument document(BlockMatrix matrix, AnswerQuotas answerQuotas) {
        QuestionBlock block = new QuestionBlock("b", "Đơn", QuestionType.SINGLE_CHOICE, 40, null, null, null, null,
                null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null);
        ExamSection section = new ExamSection("s", "TOAN", 40, null, answerQuotas, matrix, null, List.of(block),
                List.of(), null, null, null, null, SectionLayout.CUSTOM, List.of());
        ExamPart part = new ExamPart("p", 1, "Toán", 60, 40, 40, 40,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(40),
                List.of(section), List.of());
        return new ExamStructureDocument(List.of(part));
    }
}
