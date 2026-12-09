package vn.unicom.thi360.ai.commentary;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.FocusTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput;
import vn.unicom.thi360.ai.application.commentary.CommentarySchemaValidator;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisBasis;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisScope;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelCode;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.Range;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrengthTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TargetKind;

class CommentarySchemaTest {

    private final CommentarySchemaValidator validator = new CommentarySchemaValidator(new ObjectMapper());

    private static final UUID MATH_ID = UUID.fromString("00000000-0000-7000-8200-000000000201");
    private static final UUID LIT_ID = UUID.fromString("00000000-0000-7000-8200-000000000202");
    private static final UUID TOPIC_A = UUID.fromString("00000000-0000-7000-8300-000000000001");
    private static final UUID TOPIC_B = UUID.fromString("00000000-0000-7000-8300-000000000002");
    private static final UUID UNKNOWN_TOPIC = UUID.fromString("00000000-0000-7000-8300-000000009999");

    @Test
    void ac1_acceptsValidTwoPrioritiesAndOneStrengthWithExactEvidenceAndSafeLatex() {
        CommentaryContext ctx = twoFocusAndOneStrengthContext();
        String json = """
                {
                  "summary": "Toán có 2 chủ đề cần củng cố; Ngữ văn là thế mạnh ổn định.",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cấp số cộng",
                      "evidence": "Đúng 8/25 câu (2 đúng một phần, 15 sai) qua 3 lượt trong 90 ngày",
                      "observation": "Thường nhầm công thức \\\\(u_n = u_1 + (n-1)d\\\\) khi \\\\(n > 1\\\\)",
                      "whyPriority": "Tỷ lệ đúng thấp nhất trong phạm vi Toán",
                      "nextAction": "Xem lại các câu sai và luyện thêm bài thi thử có chủ đề này",
                      "selfCheck": "Kiểm tra dấu của công sai trước khi chốt đáp án"
                    },
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Hàm số",
                      "evidence": "Đúng 10/30 câu qua 4 lượt trong 90 ngày",
                      "observation": "Hay bỏ sót điểm cực trị trên đoạn đóng",
                      "whyPriority": "Số câu sai cao qua 4 lượt làm bài",
                      "nextAction": "Ôn bảng biến thiên và kiểm tra hai đầu mút",
                      "selfCheck": "Lập bảng biến thiên đủ bước trước khi chọn phương án"
                    }
                  ],
                  "strengths": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngữ văn",
                      "evidence": "Đúng 42/48 câu qua 4 lượt trong 90 ngày",
                      "keepUpAction": "Duy trì nhịp làm 1 đề tổng hợp mỗi tuần"
                    }
                  ]
                }
                """.formatted(TOPIC_A, TOPIC_B, LIT_ID);

        ParseResult<CommentaryOutput> parsed = validator.parse(ctx, json);
        assertThat(parsed).isInstanceOf(ParseResult.Valid.class);
        CommentaryOutput out = ((ParseResult.Valid<CommentaryOutput>) parsed).output();
        assertThat(out.priorities()).hasSize(2);
        assertThat(out.strengths()).hasSize(1);
    }

    @Test
    void ac1_rejectsUnknownTargetPriorityPointingToStrengthAndMismatchedEvidence() {
        CommentaryContext ctx = twoFocusAndOneStrengthContext();

        String unknownTargetJson = """
                {
                  "summary": "Tổng quan",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Chủ đề lạ",
                      "evidence": "Đúng 8/25 câu qua 3 lượt",
                      "observation": "Quan sát",
                      "whyPriority": "Lý do",
                      "nextAction": "Hành động",
                      "selfCheck": "Tự kiểm"
                    },
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Hàm số",
                      "evidence": "Đúng 10/30 câu qua 4 lượt",
                      "observation": "Quan sát",
                      "whyPriority": "Lý do",
                      "nextAction": "Hành động",
                      "selfCheck": "Tự kiểm"
                    }
                  ],
                  "strengths": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngữ văn",
                      "evidence": "Đúng 42/48 câu qua 4 lượt",
                      "keepUpAction": "Duy trì"
                    }
                  ]
                }
                """.formatted(UNKNOWN_TOPIC, TOPIC_B, LIT_ID);
        assertThat(validator.parse(ctx, unknownTargetJson)).isInstanceOf(ParseResult.Invalid.class);

        String strengthInPriorityJson = """
                {
                  "summary": "Tổng quan",
                  "priorities": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngữ văn",
                      "evidence": "Đúng 42/48 câu qua 4 lượt",
                      "observation": "Quan sát",
                      "whyPriority": "Lý do",
                      "nextAction": "Hành động",
                      "selfCheck": "Tự kiểm"
                    },
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Hàm số",
                      "evidence": "Đúng 10/30 câu qua 4 lượt",
                      "observation": "Quan sát",
                      "whyPriority": "Lý do",
                      "nextAction": "Hành động",
                      "selfCheck": "Tự kiểm"
                    }
                  ],
                  "strengths": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngữ văn",
                      "evidence": "Đúng 42/48 câu qua 4 lượt",
                      "keepUpAction": "Duy trì"
                    }
                  ]
                }
                """.formatted(LIT_ID, TOPIC_B, LIT_ID);
        assertThat(validator.parse(ctx, strengthInPriorityJson)).isInstanceOf(ParseResult.Invalid.class);

        String swappedEvidenceJson = """
                {
                  "summary": "Tổng quan",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cấp số cộng",
                      "evidence": "Đúng 10/30 câu qua 4 lượt trong 90 ngày",
                      "observation": "Quan sát",
                      "whyPriority": "Lý do",
                      "nextAction": "Hành động",
                      "selfCheck": "Tự kiểm"
                    },
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Hàm số",
                      "evidence": "Đúng 10/30 câu qua 4 lượt trong 90 ngày",
                      "observation": "Quan sát",
                      "whyPriority": "Lý do",
                      "nextAction": "Hành động",
                      "selfCheck": "Tự kiểm"
                    }
                  ],
                  "strengths": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngữ văn",
                      "evidence": "Đúng 42/48 câu qua 4 lượt trong 90 ngày",
                      "keepUpAction": "Duy trì"
                    }
                  ]
                }
                """.formatted(TOPIC_A, TOPIC_B, LIT_ID);
        assertThat(validator.parse(ctx, swappedEvidenceJson)).isInstanceOf(ParseResult.Invalid.class);

        String unsafeJson = """
                {
                  "summary": "Xem thêm tại https://example.com",
                  "priorities": [],
                  "strengths": []
                }
                """;
        assertThat(validator.parse(noFocusNotEnoughContext(), unsafeJson)).isInstanceOf(ParseResult.Invalid.class);
    }

    @Test
    void ac8_noNeedsWorkTargetsRequiresEmptyPriorities() {
        CommentaryContext ctx = noFocusNotEnoughContext();

        String validEmptyPriorities = """
                {
                  "summary": "Chưa đủ dữ liệu để xếp nhãn.",
                  "priorities": [],
                  "strengths": [],
                  "notEnoughData": {
                    "whatIsMissing": "Cần thêm 15 câu khác nhau và 1 lượt thi nữa",
                    "recommendedNextStep": "Hoàn thành thêm một đề thi thử trong kỳ HSA"
                  }
                }
                """;
        ParseResult<CommentaryOutput> ok = validator.parse(ctx, validEmptyPriorities);
        assertThat(ok).isInstanceOf(ParseResult.Valid.class);
        assertThat(((ParseResult.Valid<CommentaryOutput>) ok).output().priorities()).isEmpty();

        String unexpectedPriority = """
                {
                  "summary": "Tóm tắt",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cấp số cộng",
                      "evidence": "Đúng 5/10 câu qua 1 lượt",
                      "observation": "Quan sát",
                      "whyPriority": "Lý do",
                      "nextAction": "Hành động",
                      "selfCheck": "Tự kiểm"
                    }
                  ],
                  "strengths": []
                }
                """.formatted(TOPIC_A);
        assertThat(validator.parse(ctx, unexpectedPriority)).isInstanceOf(ParseResult.Invalid.class);
    }

    @Test
    void ac1_acceptsCombinedPartialFractionBlankCountAndVietnameseDecimalPercent_rejectsWrongDecimal() {
        CommentaryContext ctx = twoFocusAndOneStrengthContext();
        String combinedAndCommaPercent = """
                {
                  "summary": "Toán có 2 chủ đề cần củng cố; Ngữ văn là thế mạnh.",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cấp số cộng",
                      "evidence": "Đúng 8/25 câu (32,0%%; cộng đúng một phần là 10/25, 2 đúng một phần) qua 3 lượt trong 90 ngày",
                      "observation": "Sai ở bước tính công sai",
                      "whyPriority": "Tỷ lệ đúng thấp",
                      "nextAction": "Ôn lại công thức cấp số cộng",
                      "selfCheck": "Kiểm tra lại u_n"
                    },
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Hàm số",
                      "evidence": "Đúng 10/30 câu (33,3%%) qua 4 lượt trong 90 ngày",
                      "observation": "Hay bỏ sót cực trị",
                      "whyPriority": "Tỷ lệ sai cao",
                      "nextAction": "Lập bảng biến thiên",
                      "selfCheck": "Kiểm tra đầu mút"
                    }
                  ],
                  "strengths": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngữ văn",
                      "evidence": "Đúng 42/48 câu (87,5%%) qua 4 lượt trong 90 ngày",
                      "keepUpAction": "Duy trì luyện đề"
                    }
                  ]
                }
                """.formatted(TOPIC_A, TOPIC_B, LIT_ID);
        assertThat(validator.parse(ctx, combinedAndCommaPercent)).isInstanceOf(ParseResult.Valid.class);

        String wrongCommaPercent = combinedAndCommaPercent.replace("32,0%", "45,0%");
        assertThat(validator.parse(ctx, wrongCommaPercent)).isInstanceOf(ParseResult.Invalid.class);

        String nonPercentCommaDecimal = combinedAndCommaPercent.replace("32,0%", "32,5");
        assertThat(validator.parse(ctx, nonPercentCommaDecimal)).isInstanceOf(ParseResult.Invalid.class);

        LabelSummary needsWork = new LabelSummary(LabelCode.NEEDS_WORK, 25, 25, 3, 2, 0, 0, List.of(), false);
        FocusTarget withBlank = new FocusTarget(
                TargetKind.TOPIC, MATH_ID, "TOAN", "Toán học", "Math",
                TOPIC_A, "CSC", "Cấp số cộng", "Arithmetic Progression",
                needsWork, 25, 3, 6, 2, 12, 0.50, List.of());
        AnalysisScope scope = new AnalysisScope("HSA", MATH_ID, Range.D90);
        AnalysisBasis blankBasis = new AnalysisBasis(
                UUID.randomUUID(), 1, "digest-blank", scope, Instant.parse("2026-09-10T17:00:00Z"), Instant.now(),
                3, 25, 20, 6, 2, 12, 5, 0.8, 0.3, true, false, needsWork,
                List.of(), List.of(), List.of(withBlank), List.of(), List.of(), Set.of());
        CommentaryContext blankCtx = new CommentaryContext(
                UUID.randomUUID(), scope, "vi", blankBasis,
                List.of(new FocusTargetContext(withBlank, List.of())), List.of(),
                "scope-blank", "fp-blank", "scope-blank:fp-blank");
        String blankEvidenceJson = """
                {
                  "summary": "Cần giảm bỏ trống ở Cấp số cộng.",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cấp số cộng",
                      "evidence": "Đúng 6/25 câu (2 đúng một phần, 5 bỏ trống, 12 sai) qua 3 lượt trong 90 ngày",
                      "observation": "Còn bỏ trống nhiều câu cuối bài",
                      "whyPriority": "Tỷ lệ hoàn thành chưa đều",
                      "nextAction": "Luyện phân bổ thời gian",
                      "selfCheck": "Không để trống câu quen dạng"
                    }
                  ],
                  "strengths": []
                }
                """.formatted(TOPIC_A);
        assertThat(validator.parse(blankCtx, blankEvidenceJson)).isInstanceOf(ParseResult.Valid.class);
    }

    private static CommentaryContext twoFocusAndOneStrengthContext() {
        LabelSummary needsWork = new LabelSummary(LabelCode.NEEDS_WORK, 25, 25, 3, 2, 0, 0, List.of(), false);
        LabelSummary strength = new LabelSummary(LabelCode.STRENGTH, 48, 45, 4, 3, 0, 0, List.of(), false);

        FocusTarget t1 = new FocusTarget(
                TargetKind.TOPIC, MATH_ID, "TOAN", "Toán học", "Math",
                TOPIC_A, "CSC", "Cấp số cộng", "Arithmetic Progression",
                needsWork, 25, 3, 8, 2, 15, 0.58, List.of());
        FocusTarget t2 = new FocusTarget(
                TargetKind.TOPIC, MATH_ID, "TOAN", "Toán học", "Math",
                TOPIC_B, "HS", "Hàm số", "Functions",
                needsWork, 30, 4, 10, 0, 20, 0.51, List.of());
        StrengthTarget s1 = new StrengthTarget(
                TargetKind.SUBJECT, LIT_ID, "VAN", "Ngữ văn", "Literature",
                null, null, null, null,
                strength, 48, 4, 42, 0.75);

        AnalysisScope scope = new AnalysisScope("HSA", null, Range.D90);
        AnalysisBasis basis = new AnalysisBasis(
                UUID.randomUUID(), 1, "digest", scope, Instant.parse("2026-09-10T17:00:00Z"), Instant.now(),
                4, 103, 103, 60, 2, 41, 0, 1.0, 60.0 / 103.0, true, true, null,
                List.of(), List.of(), List.of(t1, t2), List.of(s1), List.of(), Set.of());
        return new CommentaryContext(
                UUID.randomUUID(),
                scope,
                "vi",
                basis,
                List.of(new FocusTargetContext(t1, List.of()), new FocusTargetContext(t2, List.of())),
                List.of(s1),
                "scope-key",
                "fp-1",
                "scope-key:fp-1");
    }

    private static CommentaryContext noFocusNotEnoughContext() {
        LabelSummary notEnough = new LabelSummary(LabelCode.NOT_ENOUGH, 10, 45, 1, 3, 35, 2, List.of(), false);
        AnalysisScope scope = new AnalysisScope("HSA", MATH_ID, Range.D90);
        AnalysisBasis basis = new AnalysisBasis(
                UUID.randomUUID(), 1, "digest-ne", scope, Instant.parse("2026-09-10T17:00:00Z"), Instant.now(),
                1, 10, 10, 5, 0, 5, 0, 1.0, 0.5, true, false, notEnough,
                List.of(), List.of(), List.of(), List.of(), List.of(), Set.of());
        return new CommentaryContext(
                UUID.randomUUID(), scope, "vi", basis, List.of(), List.of(),
                "scope-ne", "fp-ne", "scope-ne:fp-ne");
    }
}
