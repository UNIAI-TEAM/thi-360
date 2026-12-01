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
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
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
