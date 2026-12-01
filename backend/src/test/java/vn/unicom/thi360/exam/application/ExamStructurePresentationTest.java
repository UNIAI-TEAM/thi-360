package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.PositionRange;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class ExamStructurePresentationTest {
    @Test
    void alternativesStartAfterTheCommonBlocksRatherThanAfterEachOther() {
        ExamSection common = section("common", block("common-block", 2));
        ExamPartOption first = option("first", section("s1", block("b1", 3)));
        ExamPartOption second = option("second", section("s2", block("b2", 4)));
        ExamPart part = new ExamPart("p", 1, "part", null, null, null, null, null, null,
                List.of(common), List.of(first, second));
        var presented = ExamStructurePresentation.withPositionRanges(new ExamStructureDocument(List.of(part)));
        var options = presented.parts().getFirst().options();
        assertThat(options.get(0).sections().getFirst().blocks().getFirst().positionRange())
                .isEqualTo(new PositionRange(3, 5));
        assertThat(options.get(1).sections().getFirst().blocks().getFirst().positionRange())
                .isEqualTo(new PositionRange(3, 6));
        assertThat(common.blocks().getFirst().positionRange()).isNull();
    }

    @Test
    void mixedBlocksOmitFixedBlockRangesWhileAdvancingSubsequentSections() {
        ExamSection mixed = new ExamSection("mixed", "MATH", 5, null, null, null, null,
                List.of(block("b1", 3), block("b2", 2)), List.of(), null, null, null, true);
        ExamSection following = section("following", block("b3", 4));
        ExamPart part = new ExamPart("p", 1, "part", null, null, null, null, null, null,
                List.of(mixed, following), List.of());
        var presented = ExamStructurePresentation.withPositionRanges(new ExamStructureDocument(List.of(part)));
        var sections = presented.parts().getFirst().sections();
        assertThat(sections.get(0).isMixBlocks()).isTrue();
        assertThat(sections.get(0).blocks()).extracting(QuestionBlock::positionRange).containsOnlyNulls();
        assertThat(sections.get(1).blocks().getFirst().positionRange()).isEqualTo(new PositionRange(6, 9));
    }

    @Test
    void percentRowsReceiveSequentialPositionRangesAndNullWhenIncomplete() {
        ExamSection ordered = new ExamSection("s", "TOAN", 9, null, null, null, null,
                List.of(percentBlock("r1", "50"), percentBlock("r2", "50")));
        var presented = ExamStructurePresentation.withPositionRanges(
                new ExamStructureDocument(List.of(part("p", ordered))));
        var blocks = presented.parts().getFirst().sections().getFirst().blocks();
        assertThat(blocks.get(0).positionRange()).isEqualTo(new PositionRange(1, 5));
        assertThat(blocks.get(1).positionRange()).isEqualTo(new PositionRange(6, 9));

        ExamSection swapped = new ExamSection("s", "TOAN", 9, null, null, null, null,
                List.of(percentBlock("r2", "50"), percentBlock("r1", "50")));
        var swappedPresented = ExamStructurePresentation.withPositionRanges(
                new ExamStructureDocument(List.of(part("p", swapped))));
        var swappedBlocks = swappedPresented.parts().getFirst().sections().getFirst().blocks();
        assertThat(swappedBlocks.get(0).positionRange()).isEqualTo(new PositionRange(1, 5));
        assertThat(swappedBlocks.get(1).positionRange()).isEqualTo(new PositionRange(6, 9));

        ExamSection ninety = new ExamSection("s", "TOAN", 9, null, null, null, null,
                List.of(percentBlock("r1", "50"), percentBlock("r2", "40")));
        ExamSection hundredTen = new ExamSection("s", "TOAN", 9, null, null, null, null,
                List.of(percentBlock("r1", "60"), percentBlock("r2", "50")));
        assertThat(ExamStructurePresentation.withPositionRanges(new ExamStructureDocument(List.of(part("p", ninety))))
                .parts().getFirst().sections().getFirst().blocks())
                .extracting(QuestionBlock::positionRange).containsOnlyNulls();
        assertThat(ExamStructurePresentation.withPositionRanges(new ExamStructureDocument(List.of(part("p", hundredTen))))
                .parts().getFirst().sections().getFirst().blocks())
                .extracting(QuestionBlock::positionRange).containsOnlyNulls();
    }

    @Test
    void legacyRemainderRowKeepsNullRangeAndSetsWithOmittedBlocksAdvanceBySix() {
        ExamSection remainderSection = new ExamSection("s1", "MATH", 10, null, null, null, null,
                List.of(remainderBlock("rem"), block("b", 4)));
        var remainderPresented = ExamStructurePresentation.withPositionRanges(
                new ExamStructureDocument(List.of(part("p", remainderSection))));
        var remBlocks = remainderPresented.parts().getFirst().sections().getFirst().blocks();
        assertThat(remBlocks.get(0).positionRange()).isNull();
        assertThat(remBlocks.get(1).positionRange()).isEqualTo(new PositionRange(1, 4));

        ExamSection setAndOmitted = new ExamSection("s2", "MATH", 6, null, null, null, null,
                List.of(setBlock("set", 2, 3), omittedBlock("omit", 3), block("after", 2)));
        var setPresented = ExamStructurePresentation.withPositionRanges(
                new ExamStructureDocument(List.of(part("p", setAndOmitted))));
        var setBlocks = setPresented.parts().getFirst().sections().getFirst().blocks();
        assertThat(setBlocks.get(0).positionRange()).isEqualTo(new PositionRange(1, 6));
        assertThat(setBlocks.get(1).positionRange()).isNull();
        assertThat(setBlocks.get(2).positionRange()).isEqualTo(new PositionRange(7, 8));
    }

    private static ExamSection section(String id, QuestionBlock block) {
        return new ExamSection(id, "MATH", null, null, null, null, null, List.of(block));
    }

    private static ExamPartOption option(String id, ExamSection section) {
        return new ExamPartOption(id, OptionKind.BRANCH, id, id, null, null, List.of(section), List.of(), true);
    }

    private static QuestionBlock block(String id, int count) {
        return new QuestionBlock(id, id, QuestionType.SINGLE_CHOICE, count, null, null, null, null,
                null, null, false, null, List.of(), null, true, false, List.of(), List.of(), null,
                List.of(), false, List.of(), null);
    }

    private static ExamPart part(String id, ExamSection section) {
        return new ExamPart(id, 1, id, null, null, null, null, null, null, List.of(section), List.of());
    }

    private static QuestionBlock percentBlock(String id, String percent) {
        return new QuestionBlock(id, id, QuestionType.SINGLE_CHOICE, null, null, null, null, null,
                null, null, false, null, List.of(), null, true, false, List.of(), List.of(), null,
                List.of(), false, List.of(), null, new BigDecimal(percent), null, null, null, null);
    }

    private static QuestionBlock remainderBlock(String id) {
        return new QuestionBlock(id, id, QuestionType.SINGLE_CHOICE, null, null, null, null, null,
                null, null, false, null, List.of(), null, true, false, List.of(), List.of(), null,
                List.of(), false, List.of(), null);
    }

    private static QuestionBlock setBlock(String id, int setCount, int setSize) {
        return new QuestionBlock(id, id, QuestionType.QUESTION_SET, null, setCount, setSize, null, null,
                QuestionType.SINGLE_CHOICE, null, false, null, List.of(), null, true, false, List.of(), List.of(),
                null, List.of(), false, List.of(), null);
    }

    private static QuestionBlock omittedBlock(String id, int count) {
        return new QuestionBlock(id, id, QuestionType.ESSAY, count, null, null, null, null,
                null, null, false, null, List.of(), null, true, false, List.of(), List.of(), null,
                List.of(), true, List.of(), null);
    }
}
