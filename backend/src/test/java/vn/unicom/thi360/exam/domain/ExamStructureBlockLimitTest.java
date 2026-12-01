package vn.unicom.thi360.exam.domain;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.BusinessRuleException;

/** Rows per part: 60 for a kind that declares it (TSA AC 15, D-8), 30 for every other kind. */
class ExamStructureBlockLimitTest {
    private static final ExamKindStructureRules SIXTY = rules(60);

    @Test
    void aKindWithItsOwnLimitTakesFortyAndSixtyRows() {
        assertThatCode(() -> validate(40, SIXTY)).doesNotThrowAnyException();
        assertThatCode(() -> validate(60, SIXTY)).doesNotThrowAnyException();
    }

    @Test
    void aKindWithItsOwnLimitRejectsSixtyOneRows() {
        assertRejected(61, SIXTY);
    }

    @Test
    void everyOtherKindKeepsThirtyRows() {
        assertThatCode(() -> validate(30, null)).doesNotThrowAnyException();
        assertRejected(31, null);
        assertThatCode(() -> validate(30, rules(null))).doesNotThrowAnyException();
        assertRejected(31, rules(null));
    }

    private static void assertRejected(int rows, ExamKindStructureRules rules) {
        assertThatThrownBy(() -> validate(rows, rules)).isInstanceOf(BusinessRuleException.class)
                .extracting(ex -> ((BusinessRuleException) ex).getCode()).isEqualTo("EXAM_PATH_LIMIT_EXCEEDED");
    }

    private static void validate(int rows, ExamKindStructureRules rules) {
        List<QuestionBlock> blocks = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            blocks.add(new QuestionBlock("row-" + i, "row", QuestionType.SINGLE_CHOICE, 1, null, null, null, null, null,
                    null, false, null, List.of(), null, true, false, List.of(), List.of(), null, List.of(), false,
                    List.of(), null));
        }
        ExamSection section = new ExamSection("section", "TOAN", rows, null, null, null, null, blocks);
        ExamPart part = new ExamPart("part", 1, "part", 60, rows, rows, rows,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(rows), List.of(section), List.of());
        ExamStructureValidator.validate(new ExamStructureDocument(List.of(part)), 8, rules);
    }

    private static ExamKindStructureRules rules(Integer maxBlocksPerPart) {
        return new ExamKindStructureRules(maxBlocksPerPart, null, null, null, null, false, false, null, null, false, null);
    }
}
