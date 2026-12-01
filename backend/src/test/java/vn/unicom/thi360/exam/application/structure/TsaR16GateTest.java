package vn.unicom.thi360.exam.application.structure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class TsaR16GateTest {
    private static final JsonNode R16_CASES = KindStructureRuleCasesTest.readCases("r16-unit.json");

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

    @TestFactory
    Stream<DynamicTest> r16Cases() {
        List<DynamicTest> tests = new ArrayList<>();
        R16_CASES.path("cases").forEach(c -> tests.add(dynamicTest(c.path("name").asText(),
                () -> KindStructureRuleCasesTest.runCase(c))));
        assertThat(tests).isNotEmpty();
        return tests.stream();
    }
}
