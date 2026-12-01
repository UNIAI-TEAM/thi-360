package vn.unicom.thi360.exam.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import vn.unicom.thi360.exam.domain.solver.LargestRemainderApportioner;

/** {@link Percentages} against {@code contracts/exam-structure/cases/percent.json} (plan T1 AC-6). */
class PercentCasesTest {
    private static final JsonNode CASES = ExamStructureCases.read("percent.json");

    @TestFactory
    Stream<DynamicTest> apportion() {
        return stream(CASES.path("apportion"), c -> assertThat(Percentages.apportion(
                ExamStructureCases.decimals(c.path("percents")), c.path("total").intValue()))
                .containsExactly(ExamStructureCases.ints(c.path("expected"))));
    }

    @TestFactory
    Stream<DynamicTest> wholePercentsMatchTheSolverApportioner() {
        List<JsonNode> whole = new ArrayList<>();
        CASES.path("apportion").forEach(c -> {
            if (ExamStructureCases.decimals(c.path("percents")).stream()
                    .allMatch(p -> p.stripTrailingZeros().scale() <= 0)) {
                whole.add(c);
            }
        });
        assertThat(whole).isNotEmpty();
        return whole.stream().map(c -> dynamicTest(c.path("name").asText(), () -> {
            List<BigDecimal> percents = ExamStructureCases.decimals(c.path("percents"));
            int total = c.path("total").intValue();
            assertThat(Percentages.apportion(percents, total)).containsExactly(new LargestRemainderApportioner()
                    .apportion(percents.stream().map(BigDecimal::intValueExact).toList(), total));
        }));
    }

    @TestFactory
    Stream<DynamicTest> ceil() {
        return stream(CASES.path("ceil"), c -> assertThat(Percentages.ceil(c.path("percent").decimalValue(),
                c.path("total").intValue())).isEqualTo(c.path("expected").intValue()));
    }

    @TestFactory
    Stream<DynamicTest> mixed() {
        return stream(CASES.path("mixed"), c -> {
            List<Percentages.Share> shares = new ArrayList<>();
            c.path("shares").forEach(s -> shares.add(
                    new Percentages.Share(s.path("percent").decimalValue(), s.path("atLeast").booleanValue())));
            int total = c.path("total").intValue();
            if (c.has("error")) {
                assertThat(c.path("error").asText()).isEqualTo("EXACT_OVER_100");
                assertThatThrownBy(() -> Percentages.mixed(shares, total))
                        .isInstanceOf(IllegalArgumentException.class);
            } else {
                assertThat(Percentages.mixed(shares, total)).containsExactly(ExamStructureCases.ints(c.path("expected")));
            }
        });
    }

    static Stream<DynamicTest> stream(JsonNode cases, CaseCheck check) {
        assertThat(cases.size()).as("cases").isPositive();
        List<DynamicTest> tests = new ArrayList<>();
        cases.forEach(c -> tests.add(dynamicTest(c.path("name").asText(), () -> check.run(c))));
        return tests.stream();
    }

    @FunctionalInterface
    interface CaseCheck {
        void run(JsonNode c) throws Exception;
    }
}
