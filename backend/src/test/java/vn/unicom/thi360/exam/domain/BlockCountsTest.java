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

    @Test
    void mapidUnitsCountEachQuestionSetAndClozeAsOneUnit() {
        QuestionBlock single = row("sc", 13, null);
        QuestionBlock fixedSet = set(1, 7, null, null);
        ExamSection section = new ExamSection("s", "TOAN", 20, null, null, null, null, List.of(single, fixedSet));

        assertThat(BlockCounts.mapidUnits(section, single)).isEqualTo(13);
        assertThat(BlockCounts.mapidUnits(section, fixedSet)).isEqualTo(1);
        assertThat(BlockCounts.mapidUnits(section)).isEqualTo(14);
        assertThat(BlockCounts.mapidMaxUnits(section, null)).isEqualTo(14);

        QuestionBlock cloze = new QuestionBlock("cloze", null, QuestionType.CLOZE, 10, 2, 5, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null);
        QuestionBlock remainder = row("rem", null, null);
        ExamSection withCloze = new ExamSection("s2", "ANH", 25, null, null, null, null, List.of(cloze, remainder));
        assertThat(BlockCounts.mapidUnits(withCloze, cloze)).isEqualTo(2);
        assertThat(BlockCounts.mapidUnits(withCloze, remainder)).isEqualTo(15);
        assertThat(BlockCounts.mapidUnits(withCloze)).isEqualTo(17);

        // Flexible set (V-ACT Math: 12 single + 18 flexible set children) counts by child question, not null.
        QuestionBlock vactSingle = row("sc", 12, null);
        QuestionBlock vactFlexible = new QuestionBlock("flex", null, QuestionType.QUESTION_SET, 18, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null);
        ExamSection vactMath = new ExamSection("s3", "TOAN", 30, null, null, null, null,
                List.of(vactSingle, vactFlexible));
        assertThat(BlockCounts.mapidUnits(vactMath, vactFlexible)).isEqualTo(18);
        assertThat(BlockCounts.mapidUnits(vactMath)).isEqualTo(30);
        assertThat(BlockCounts.mapidMaxUnits(vactMath, null)).isEqualTo(30);

        // Variable-ranged set (min != max) also counts by child question.
        QuestionBlock variableRange = set(null, null, new CountRange(2, 4), new CountRange(3, 6));
        ExamSection withVarRange = new ExamSection("s3b", "TOAN", 20, null, null, null, null,
                List.of(row("sc2", 8, null), variableRange));
        assertThat(BlockCounts.mapidUnits(withVarRange, variableRange)).isEqualTo(12);
        assertThat(BlockCounts.mapidUnits(withVarRange)).isEqualTo(20);

        // Fixed-count ranged set (min == max) counts 1 per set.
        QuestionBlock fixedRange = set(null, null, new CountRange(2, 2), new CountRange(3, 5));
        ExamSection withFixedRange = new ExamSection("s4", "TOAN", 20, null, null, null, null, List.of(fixedRange));
        assertThat(BlockCounts.mapidUnits(withFixedRange, fixedRange)).isEqualTo(2);
        assertThat(BlockCounts.mapidUnits(withFixedRange)).isEqualTo(10);

        // Incomplete fixed set returns null for exact mapidUnits, while mapidMaxUnits stays safe.
        QuestionBlock incompleteFixed = set(2, null, null, null);
        ExamSection withIncomplete = new ExamSection("s4b", "TOAN", 20, null, null, null, null,
                List.of(incompleteFixed));
        assertThat(BlockCounts.mapidUnits(withIncomplete, incompleteFixed)).isNull();
        assertThat(BlockCounts.mapidUnits(withIncomplete)).isNull();
        assertThat(BlockCounts.mapidMaxUnits(withIncomplete, null)).isEqualTo(20);

        ExamSection choice = new ExamSection("s5", "LY", null, null, null, null, null, List.of(fixedSet));
        assertThat(BlockCounts.mapidUnits(choice)).isNull();
        assertThat(BlockCounts.mapidMaxUnits(choice, 17)).isEqualTo(11);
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
