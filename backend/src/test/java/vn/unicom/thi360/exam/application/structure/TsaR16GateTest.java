package vn.unicom.thi360.exam.application.structure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class TsaR16GateTest {
    private static final JsonNode R16_CASES = KindStructureRuleCasesTest.readCases("r16-unit.json");

    @Test
    void r16UnitJsonMatchesSchema() {
        KindStructureRuleCasesTest.assertMatchesSchema(R16_CASES);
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
