package vn.unicom.thi360.ai.explanation;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.PartStatus;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Statement;
import vn.unicom.thi360.ai.application.explanation.ExplanationOutput;
import vn.unicom.thi360.ai.application.explanation.ExplanationSchemaValidator;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Outcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class ExplanationSchemaTest {

    private final ExplanationSchemaValidator validator = new ExplanationSchemaValidator(new ObjectMapper());

    @Test
    void wrongOutcomeRequiresWhyCorrectAndWhyChosenWrong() {
        ExplanationContext ctx = singleChoiceContext(Outcome.WRONG);

        ParseResult<ExplanationOutput> valid = validator.parse(
                ctx,
                """
                {
                  "outcome": "WRONG",
                  "whyCorrect": "Áp dụng công thức \\\\(u_5 = u_1 + 4d = 14\\\\).",
                  "whyChosenWrong": "Phương án C là 17, tương ứng với \\\\(u_6\\\\).",
                  "contentConflict": {"present": false}
                }
                """);
        assertThat(valid).isInstanceOf(ParseResult.Valid.class);
        ExplanationOutput out = ((ParseResult.Valid<ExplanationOutput>) valid).output();
        assertThat(out.whyCorrect()).contains("\\(u_5 = u_1 + 4d = 14\\)");
        assertThat(out.whyChosenWrong()).contains("C");
        assertThat(out.contentConflict().present()).isFalse();

        assertThat(validator.parse(
                        ctx,
                        """
                        {"outcome":"WRONG","whyCorrect":"Thiếu nhận xét phương án chọn","contentConflict":{"present":false}}
                        """))
                .isInstanceOf(ParseResult.Invalid.class);

        assertThat(validator.parse(
                        ctx,
                        """
                        {"outcome":"CORRECT","basis":"Nói sai kết quả chấm","contentConflict":{"present":false}}
                        """))
                .isInstanceOf(ParseResult.Invalid.class);
    }

    @Test
    void blankOutcomeRequiresHowToStartAndHowToSolveAndForbidsWhyChosenWrong() {
        ExplanationContext ctx = singleChoiceContext(Outcome.BLANK);

        ParseResult<ExplanationOutput> valid = validator.parse(
                ctx,
                """
                {
                  "outcome": "BLANK",
                  "howToStart": "Xác định công sai d từ giả thiết.",
                  "howToSolve": "Thay vào công thức số hạng tổng quát để tìm kết quả.",
                  "contentConflict": {"present": false}
                }
                """);
        assertThat(valid).isInstanceOf(ParseResult.Valid.class);
        ExplanationOutput out = ((ParseResult.Valid<ExplanationOutput>) valid).output();
        assertThat(out.whyChosenWrong()).isNull();
        assertThat(out.howToStart()).isNotBlank();
        assertThat(out.howToSolve()).isNotBlank();

        assertThat(validator.parse(
                        ctx,
                        """
                        {
                          "outcome": "BLANK",
                          "howToStart": "Bắt đầu từ giả thiết",
                          "howToSolve": "Thay công thức",
                          "whyChosenWrong": "Bạn chọn sai",
                          "contentConflict": {"present": false}
                        }
                        """))
                .isInstanceOf(ParseResult.Invalid.class);
    }

    @Test
    void correctOutcomeRequiresBasisAndForbidsWhyChosenWrong() {
        ExplanationContext ctx = singleChoiceContext(Outcome.CORRECT);

        assertThat(validator.parse(
                        ctx,
                        """
                        {"outcome":"CORRECT","basis":"Căn cứ \\\\(a < b\\\\) suy ra đáp án B.","contentConflict":{"present":false}}
                        """))
                .isInstanceOf(ParseResult.Valid.class);

        assertThat(validator.parse(
                        ctx,
                        """
                        {"outcome":"CORRECT","whyCorrect":"Thiếu basis","contentConflict":{"present":false}}
                        """))
                .isInstanceOf(ParseResult.Invalid.class);
    }

    @Test
    void multiPartItemRequiresExactMatchWithGradedPartsAndRejectsMismatch() {
        ExplanationContext ctx = new ExplanationContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "vi",
                UUID.randomUUID(),
                1,
                "AIX-TF-1",
                QuestionType.TRUE_FALSE,
                true,
                Outcome.PARTIAL,
                null,
                "<p>Xét các mệnh đề sau</p>",
                "<p>Lời giải chi tiết</p>",
                List.of(),
                List.of(
                        new Statement("a", "<p>Mệnh đề a</p>", true, true, true),
                        new Statement("b", "<p>Mệnh đề b</p>", false, true, false),
                        new Statement("c", "<p>Mệnh đề c</p>", true, null, false)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                "",
                "",
                List.of());

        ParseResult<ExplanationOutput> matching = validator.parse(
                ctx,
                """
                {
                  "outcome": "PARTIAL",
                  "parts": [
                    {"label": "a", "status": "CORRECT", "note": "Đúng theo định nghĩa."},
                    {"label": "b", "status": "WRONG", "note": "Mệnh đề b sai vì ngược dấu."},
                    {"label": "c", "status": "MISSING", "note": "Cần xét thêm điều kiện c."}
                  ],
                  "contentConflict": {"present": false}
                }
                """);
        assertThat(matching).isInstanceOf(ParseResult.Valid.class);
        ExplanationOutput out = ((ParseResult.Valid<ExplanationOutput>) matching).output();
        assertThat(out.parts())
                .extracting(ExplanationOutput.PartExplanation::label, ExplanationOutput.PartExplanation::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("a", PartStatus.CORRECT),
                        org.assertj.core.groups.Tuple.tuple("b", PartStatus.WRONG),
                        org.assertj.core.groups.Tuple.tuple("c", PartStatus.MISSING));

        ParseResult<ExplanationOutput> statusMismatch = validator.parse(
                ctx,
                """
                {
                  "outcome": "PARTIAL",
                  "parts": [
                    {"label": "a", "status": "CORRECT", "note": "Đúng."},
                    {"label": "b", "status": "CORRECT", "note": "Lệch trạng thái chấm."},
                    {"label": "c", "status": "MISSING", "note": "Thiếu."}
                  ],
                  "contentConflict": {"present": false}
                }
                """);
        assertThat(statusMismatch).isInstanceOf(ParseResult.Invalid.class);

        ParseResult<ExplanationOutput> missingPart = validator.parse(
                ctx,
                """
                {
                  "outcome": "PARTIAL",
                  "parts": [
                    {"label": "a", "status": "CORRECT", "note": "Đúng."}
                  ],
                  "contentConflict": {"present": false}
                }
                """);
        assertThat(missingPart).isInstanceOf(ParseResult.Invalid.class);
    }

    @Test
    void rejectsHtmlUrlsJavascriptAndIncompleteContentConflict() {
        ExplanationContext ctx = singleChoiceContext(Outcome.WRONG);

        assertThat(validator.parse(
                        ctx,
                        """
                        {"outcome":"WRONG","whyCorrect":"<script>alert(1)</script>","whyChosenWrong":"Sai","contentConflict":{"present":false}}
                        """))
                .isInstanceOf(ParseResult.Invalid.class);

        assertThat(validator.parse(
                        ctx,
                        """
                        {"outcome":"WRONG","whyCorrect":"Xem https://evil.test","whyChosenWrong":"Sai","contentConflict":{"present":false}}
                        """))
                .isInstanceOf(ParseResult.Invalid.class);

        assertThat(validator.parse(
                        ctx,
                        """
                        {"outcome":"WRONG","whyCorrect":"Đúng","whyChosenWrong":"javascript:void(0)","contentConflict":{"present":false}}
                        """))
                .isInstanceOf(ParseResult.Invalid.class);

        assertThat(validator.parse(
                        ctx,
                        """
                        {"outcome":"WRONG","whyCorrect":"Đúng","whyChosenWrong":"Sai","contentConflict":{"present":true}}
                        """))
                .isInstanceOf(ParseResult.Invalid.class);

        ParseResult<ExplanationOutput> validConflict = validator.parse(
                ctx,
                """
                ```json
                {"outcome":"WRONG","whyCorrect":"Đúng","whyChosenWrong":"Sai","contentConflict":{"present":true,"description":"Đề cho 4 số hạng nhưng đáp án tính theo 5 số hạng."}}
                ```
                """);
        assertThat(validConflict).isInstanceOf(ParseResult.Valid.class);
        assertThat(((ParseResult.Valid<ExplanationOutput>) validConflict).output().contentConflict().present())
                .isTrue();
    }

    private static ExplanationContext singleChoiceContext(Outcome outcome) {
        return new ExplanationContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "vi",
                UUID.randomUUID(),
                1,
                "AIX-SC-1",
                QuestionType.SINGLE_CHOICE,
                true,
                outcome,
                null,
                "<p>Tính \\(u_5\\)</p>",
                "<p>Lời giải</p>",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                "",
                "",
                List.of());
    }
}
