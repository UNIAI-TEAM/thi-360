package vn.unicom.thi360.exam.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** {@link BlockCounts#resolve} against the {@code resolve} cases of {@code percent.json} (plan T1 AC-6). */
class BlockCountsTest {
    private static final JsonNode CASES = ExamStructureCases.read("percent.json");

    @TestFactory
    Stream<DynamicTest> resolve() {
        return PercentCasesTest.stream(CASES.path("resolve"), c -> {
            ExamSection section = ExamStructureCases.MAPPER.treeToValue(c.path("section"), ExamSection.class);
            JsonNode override = c.path("countOverride");
            ResolvedCounts counts = BlockCounts.resolve(section, override.isNumber() ? override.intValue() : null);
            JsonNode expected = c.path("expected");
            expected.path("counts").fields().forEachRemaining(entry -> assertThat(counts.of(entry.getKey()))
                    .as(entry.getKey()).isEqualTo(entry.getValue().isNull() ? null : entry.getValue().intValue()));
            assertThat(counts.counts()).hasSize(expected.path("counts").size());
            assertThat(counts.allocated()).as("allocated")
                    .isEqualTo(expected.path("allocated").isNull() ? null : expected.path("allocated").intValue());
            assertThat(counts.form()).isEqualTo(RowForm.valueOf(expected.path("form").asText()));
            if (expected.has("percentTotal")) {
                assertThat(counts.percentState().total()).isEqualByComparingTo(expected.path("percentTotal").decimalValue());
            } else {
                assertThat(counts.percentState()).isNull();
            }
        });
    }

    @Test
    void aPercentRowIsNeverTheRemainderRow() {
        QuestionBlock percentRow = row("a", null, new BigDecimal("50"));
        QuestionBlock remainderRow = row("b", null, null);
        ExamSection section = new ExamSection("s", "TOAN", 10, null, null, null, null, List.of(percentRow, remainderRow));

        assertThat(BlockCounts.isRemainder(percentRow)).isFalse();
        assertThat(BlockCounts.isRemainder(remainderRow)).isTrue();
        assertThat(BlockCounts.rowForm(percentRow)).isEqualTo(RowForm.PERCENT);
        assertThat(BlockCounts.remainder(section)).as("the percent row has no declared count").isNull();
    }

    @Test
    void setFormFollowsTheDeclaredShape() {
        assertThat(BlockCounts.setForm(set(2, 3, null, null))).isEqualTo(SetForm.FIXED);
        assertThat(BlockCounts.setForm(set(null, null, new CountRange(2, 3), new CountRange(3, 5))))
                .isEqualTo(SetForm.RANGED);
        assertThat(BlockCounts.setForm(set(null, null, null, null))).isEqualTo(SetForm.FLEXIBLE);
    }

    private static QuestionBlock row(String id, Integer count, BigDecimal percent) {
        return new QuestionBlock(id, null, QuestionType.SINGLE_CHOICE, count, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, percent, null, null, null, null);
    }

    private static QuestionBlock set(Integer setCount, Integer setSize, CountRange sets, CountRange sizes) {
        return new QuestionBlock("set", null, QuestionType.QUESTION_SET, 12, setCount, setSize, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, sets, sizes, null,
                null);
    }
}
