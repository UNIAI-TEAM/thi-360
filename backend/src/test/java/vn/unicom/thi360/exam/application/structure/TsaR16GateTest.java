package vn.unicom.thi360.exam.application.structure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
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
import vn.unicom.thi360.questionbank.spi.QuestionType;

class TsaR16GateTest {
    private static final JsonNode R16_CASES = KindStructureRuleCasesTest.readCases("r16-unit.json");
    private static final ExamStructureCodec CODEC = new ExamStructureCodec(
            new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS));
    private static final ExamKindStructureRules TSA_RULES = KindStructureRuleCasesTest.loadTsaRules();

    @Test
    void r16UnitJsonMatchesSchema() {
        KindStructureRuleCasesTest.assertMatchesSchema(R16_CASES);
    }

    @Test
    void emptyDifficultyCodeInSubjectDoesNotActAsSentinelCapForOtherLevels() {
        BlockMatrix subjectWithEmpty = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(new MatrixDimensionValue("", BigDecimal.valueOf(5))), List.of());
        BlockMatrix rowMatrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(new MatrixDimensionValue("VD", BigDecimal.valueOf(6))), List.of());
        QuestionBlock row = new QuestionBlock("b1", "R1", QuestionType.SINGLE_CHOICE, 40, null, null, null, rowMatrix,
                null, null, null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null);
        ExamSection section = new ExamSection("s-toan", "TOAN", 40, null, null, subjectWithEmpty, null, List.of(row),
                List.of(), null, null, List.of(), null, SectionLayout.CUSTOM, List.of());

        assertThat(RowDifficultyGate.find(null, new KindSections.Located(section, "parts[0].sections[0]", 40)))
                .isEmpty();
    }

    @Test
    void pairChecksSubjectInPhaseOneAndBothSidesUniquenessInPhaseTwo() {
        assertThat(checkR16Case("R2-1 (1a)")).isEmpty();

        assertThat(checkR16Case("R2-1 (1b)")).containsExactly(new KindRuleViolation(
                "SECTION_ROW_DIFFICULTY_MISMATCH",
                KindRuleViolation.Severity.SAVE,
                new KindRuleViolation.Target("s2", null, null, null, "matrix.byDifficulty"),
                List.of("TH", "0", "5")));

        List<KindRuleViolation> order1 = checkR16Case("R2-1 (1c-1)");
        List<KindRuleViolation> order2 = checkR16Case("R2-1 (1c-2)");
        KindRuleViolation expectedOver = new KindRuleViolation(
                "SECTION_ROW_DIFFICULTY_MISMATCH",
                KindRuleViolation.Severity.SAVE,
                new KindRuleViolation.Target("s-new-over", null, null, null, "matrix.byDifficulty"),
                List.of("TH", "3", "5"));
        assertThat(order1).containsExactly(expectedOver);
        assertThat(order2).containsExactlyElementsOf(order1);
    }

    @Test
    void r3_1RejectsCapDropAcrossMultiSectionVariantsAndAcceptsControls() {
        List<KindRuleViolation> variantA1 = checkR16Case("R3-1 (A-1)");
        List<KindRuleViolation> variantA2 = checkR16Case("R3-1 (A-2)");
        KindRuleViolation expectedA = new KindRuleViolation(
                "SECTION_ROW_DIFFICULTY_MISMATCH",
                KindRuleViolation.Severity.SAVE,
                new KindRuleViolation.Target("s-new-1", null, null, null, "matrix.byDifficulty"),
                List.of("TH", "0", "5"));
        assertThat(variantA1).containsExactly(expectedA);
        assertThat(variantA2).containsExactlyElementsOf(variantA1);

        assertThat(checkR16Case("R3-1 (B)")).containsExactly(new KindRuleViolation(
                "SECTION_ROW_DIFFICULTY_MISMATCH",
                KindRuleViolation.Severity.SAVE,
                new KindRuleViolation.Target("s2-new", null, null, null, "matrix.byDifficulty"),
                List.of("TH", "0", "5")));

        assertThat(checkR16Case("R3-1 (C)")).containsExactly(new KindRuleViolation(
                "SECTION_ROW_DIFFICULTY_MISMATCH",
                KindRuleViolation.Severity.SAVE,
                new KindRuleViolation.Target("s2", null, null, null, "matrix.byDifficulty"),
                List.of("TH", "0", "5")));

        assertThat(checkR16Case("R3-1 (control-split)")).isEmpty();
        assertThat(checkR16Case("R3-1 (control-other-subject)")).isEmpty();
        assertThat(checkR16Case("R3-1 (control-no-stored-level)")).isEmpty();
    }

    @Test
    void r3_1BlocksShellKeepingAndTwoPutCloneDeleteBypass() {
        ExamContext ctx = new ExamContext("TSA", "SUBJECT", null, "TOAN", "PER_PART", 60, "STANDARD",
                BigDecimal.valueOf(40));
        BlockMatrix cap17 = countByDifficulty("TH", 17);
        BlockMatrix row5 = countByDifficulty("TH", 5);
        QuestionBlock row = toanBlock("b-toan", 40, row5);

        ExamStructureDocument storedSingle = singlePartDoc("p1", 40,
                List.of(toanSection("s1", 40, cap17, List.of(row))));
        ExamStructureDocument shellKeeping = singlePartDoc("p1", 40, List.of(
                toanSection("s1", 0, cap17, List.of()),
                toanSection("s2", 40, null, List.of(row))));

        assertThat(saveViolations(ctx, storedSingle, shellKeeping)).containsExactly(new KindRuleViolation(
                "SECTION_ROW_DIFFICULTY_MISMATCH",
                KindRuleViolation.Severity.SAVE,
                new KindRuleViolation.Target("s2", null, null, null, "matrix.byDifficulty"),
                List.of("TH", "0", "5")));

        QuestionBlock row2 = toanBlock("b-toan-2", 40, row5);
        ExamStructureDocument storedCloned = singlePartDoc("p1", 80, List.of(
                toanSection("s1", 40, cap17, List.of(row)),
                toanSection("s2", 40, null, List.of(row2))));
        ExamStructureDocument deleteShell = singlePartDoc("p1", 40, List.of(
                toanSection("s2", 40, null, List.of(row2))));

        assertThat(saveViolations(ctx, storedCloned, deleteShell)).containsExactly(new KindRuleViolation(
                "SECTION_ROW_DIFFICULTY_MISMATCH",
                KindRuleViolation.Severity.SAVE,
                new KindRuleViolation.Target("s2", null, null, null, "matrix.byDifficulty"),
                List.of("TH", "0", "5")));
    }

    @Test
    void r3_1ReportsNothingOnCheckPathAndRespectsStoredNull() {
        ExamContext ctx = new ExamContext("TSA", "SUBJECT", null, "TOAN", "PER_PART", 60, "STANDARD",
                BigDecimal.valueOf(40));
        BlockMatrix cap17 = countByDifficulty("TH", 17);
        BlockMatrix cap3 = countByDifficulty("TH", 3);
        BlockMatrix row5 = countByDifficulty("TH", 5);
        QuestionBlock row1 = toanBlock("b1", 40, row5);
        QuestionBlock row2 = toanBlock("b2", 40, row5);

        ExamStructureDocument dirtyNamed = singlePartDoc("p1", 80, List.of(
                toanSection("s1", 40, cap17, List.of(row1)),
                toanSection("s2", 40, null, List.of(row2))));
        ExamStructureDocument dirtyNullIds = singlePartDoc("p1", 80, List.of(
                toanSection(null, 40, cap17, List.of(row1)),
                toanSection(null, 40, null, List.of(row2))));

        assertThat(new KindCheckRules().check(ctx, dirtyNamed, TSA_RULES))
                .noneMatch(v -> "SECTION_ROW_DIFFICULTY_MISMATCH".equals(v.code()));
        assertThat(KindStructureRuleSet.check(ctx, TSA_RULES, dirtyNamed, dirtyNamed, n -> null))
                .noneMatch(v -> "SECTION_ROW_DIFFICULTY_MISMATCH".equals(v.code()));
        assertThat(new KindCheckRules().check(ctx, dirtyNullIds, TSA_RULES))
                .noneMatch(v -> "SECTION_ROW_DIFFICULTY_MISMATCH".equals(v.code()));
        assertThat(KindStructureRuleSet.check(ctx, TSA_RULES, dirtyNullIds, dirtyNullIds, n -> null))
                .noneMatch(v -> "SECTION_ROW_DIFFICULTY_MISMATCH".equals(v.code()));

        ExamStructureDocument dirtyCopy = singlePartDoc("p1", 80, List.of(
                toanSection("s1", 40, cap17, List.of(row1)),
                toanSection("s2", 40, null, List.of(row2))));
        assertThat(saveViolations(ctx, dirtyNamed, dirtyCopy)).isEmpty();

        ExamStructureDocument noCap = singlePartDoc("p1", 40, List.of(
                toanSection("s1", 40, null, List.of(row1))));
        assertThat(saveViolations(ctx, null, noCap)).isEmpty();

        ExamStructureDocument overCap = singlePartDoc("p1", 40, List.of(
                toanSection("s1", 40, cap3, List.of(row1))));
        assertThat(saveViolations(ctx, null, overCap)).containsExactly(new KindRuleViolation(
                "SECTION_ROW_DIFFICULTY_MISMATCH",
                KindRuleViolation.Severity.SAVE,
                new KindRuleViolation.Target("s1", null, null, null, "matrix.byDifficulty"),
                List.of("TH", "3", "5")));
    }

    private static List<KindRuleViolation> saveViolations(ExamContext ctx, ExamStructureDocument stored,
            ExamStructureDocument sent) {
        return KindStructureRuleSet.check(ctx, TSA_RULES, stored, sent, n -> null).stream()
                .filter(v -> v.severity() == KindRuleViolation.Severity.SAVE)
                .toList();
    }

    private static BlockMatrix countByDifficulty(String code, int value) {
        return new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(), List.of(),
                List.of(new MatrixDimensionValue(code, BigDecimal.valueOf(value))), List.of(),
                QuotaEnforcement.REQUIRED, QuotaEnforcement.REQUIRED, QuotaBasis.QUESTION);
    }

    private static QuestionBlock toanBlock(String id, int count, BlockMatrix matrix) {
        return new QuestionBlock(id, id, QuestionType.SINGLE_CHOICE, count, null, null, null, matrix, null, null,
                null, BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null);
    }

    private static ExamSection toanSection(String id, int count, BlockMatrix matrix, List<QuestionBlock> blocks) {
        return new ExamSection(id, "TOAN", count, null, null, matrix, null, blocks, List.of(), null, null, List.of(),
                null, SectionLayout.CUSTOM, List.of());
    }

    private static ExamStructureDocument singlePartDoc(String partId, int count, List<ExamSection> sections) {
        return new ExamStructureDocument(List.of(new ExamPart(partId, 1, "Toán", 60, count, count, count,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(Math.max(1, count)),
                sections, List.of())));
    }

    @TestFactory
    Stream<DynamicTest> r16Cases() {
        List<DynamicTest> tests = new ArrayList<>();
        R16_CASES.path("cases").forEach(c -> tests.add(dynamicTest(c.path("name").asText(),
                () -> KindStructureRuleCasesTest.runCase(c))));
        assertThat(tests).isNotEmpty();
        return tests.stream();
    }

    private static List<KindRuleViolation> checkR16Case(String namePart) {
        for (JsonNode c : R16_CASES.path("cases")) {
            if (c.path("name").asText().contains(namePart)) {
                ExamStructureDocument stored = CODEC.read(c.get("stored"));
                ExamStructureDocument sent = CODEC.read(c.get("sent"));
                ExamContext ctx = new ExamContext(c.path("kind").asText(), c.path("scope").asText(), null, null,
                        "PER_PART", 60, "STANDARD", BigDecimal.valueOf(100));
                return KindStructureRuleSet.check(ctx, TSA_RULES, stored, sent, n -> null).stream()
                        .filter(v -> v.severity() == KindRuleViolation.Severity.SAVE)
                        .toList();
            }
        }
        throw new IllegalStateException("Missing r16-unit.json case containing: " + namePart);
    }
}
