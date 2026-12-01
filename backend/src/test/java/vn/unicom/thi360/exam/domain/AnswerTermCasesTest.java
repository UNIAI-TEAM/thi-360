package vn.unicom.thi360.exam.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import vn.unicom.thi360.exam.domain.solver.AnswerTerm;

/** {@link AnswerTerm#matches} against the {@code matches} cases of {@code contracts/exam-structure/cases/answer-quotas.json}. */
class AnswerTermCasesTest {
    private static final JsonNode CASES = ExamStructureCases.read("answer-quotas.json");

    @TestFactory
    Stream<DynamicTest> matches() {
        return PercentCasesTest.stream(CASES.path("matches"), c -> {
            JsonNode item = c.path("item");
            String code = item.path("answerType").asText();
            Set<String> formats = new LinkedHashSet<>();
            item.path("answerFormats").forEach(format -> formats.add(format.asText()));
            long actual = 0;
            for (JsonNode unit : c.path("units")) {
                String unitFormat = unit.path("format").isNull() || unit.path("format").isMissingNode()
                        ? null : unit.path("format").asText();
                if (AnswerTerm.matches(code, formats, unit.path("quotaType").asText(), unitFormat)) {
                    actual++;
                }
            }
            assertThat(actual).isEqualTo(c.path("expectedCount").longValue());
        });
    }
}
