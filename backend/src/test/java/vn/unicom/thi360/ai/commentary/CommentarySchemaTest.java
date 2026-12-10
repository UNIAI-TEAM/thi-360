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
import vn.unicom.thi360.ai.application.commentary.CommentaryPromptBuilder;
import vn.unicom.thi360.ai.application.commentary.CommentarySchemaValidator;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisBasis;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisScope;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelCode;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LevelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PracticePlanSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.Range;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StabilitySummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrengthTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TargetKind;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TrendSummary;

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
                needsWork, 25, 3, 6, 2, 12, 0.50, List.of(), null, null);
        AnalysisScope scope = new AnalysisScope("HSA", MATH_ID, Range.D90);
        AnalysisBasis blankBasis = new AnalysisBasis(
                UUID.randomUUID(), 1, "digest-blank", scope, Instant.parse("2026-09-10T17:00:00Z"), Instant.now(),
                3, 25, 20, 6, 2, 12, 5, 0.8, 0.3, true, false, needsWork,
                List.of(), List.of(), List.of(withBlank), List.of(), List.of(), Set.of(),
                null, null, null, null, null, null, null);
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

    @Test
    void cr1_ac1_validatesPracticePlanNumbersDifficultyAndQuestionTypes() {
        PracticePlanSummary plan = new PracticePlanSummary(
                "PRACTICE", 10, "TH", List.of("SHORT_ANSWER"), null, null, null, false);
        CommentaryContext ctx = cr1SubjectContext(
                plan,
                new StabilitySummary("NOT_ENOUGH", null, 2),
                new TrendSummary("NOT_ENOUGH", null, 2));

        String validVi = singlePriorityJson(
                "Môn Toán đạt mức Khá.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                null);
        ParseResult<CommentaryOutput> okVi = validator.parse(ctx, validVi);
        assertThat(okVi).isInstanceOf(ParseResult.Valid.class);
        assertThat(((ParseResult.Valid<CommentaryOutput>) okVi).output().priorities().getFirst().practicePlan())
                .isEqualTo("Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.");

        String validEn = singlePriorityJson(
                "Math is at Fair level.",
                "Practice 10 new questions at Comprehension level focusing on Short answer.",
                null);
        assertThat(validator.parse(ctx, validEn)).isInstanceOf(ParseResult.Valid.class);

        String validCode = singlePriorityJson(
                "Môn Toán đạt mức Khá.",
                "Luyện 10 câu mới mức TH, dạng SHORT_ANSWER.",
                null);
        assertThat(validator.parse(ctx, validCode)).isInstanceOf(ParseResult.Valid.class);

        String wrongCount = singlePriorityJson(
                "Môn Toán đạt mức Khá.",
                "Luyện thêm 15 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                null);
        assertThat(validator.parse(ctx, wrongCount)).isInstanceOf(ParseResult.Invalid.class);

        String wrongDifficultyName = singlePriorityJson(
                "Môn Toán đạt mức Khá.",
                "Luyện thêm 10 câu mới ở mức Vận dụng, tập trung dạng Trả lời ngắn.",
                null);
        assertThat(validator.parse(ctx, wrongDifficultyName)).isInstanceOf(ParseResult.Invalid.class);

        String wrongDifficultyCode = singlePriorityJson(
                "Môn Toán đạt mức Khá.",
                "Luyện thêm 10 câu mức VD, dạng Trả lời ngắn.",
                null);
        assertThat(validator.parse(ctx, wrongDifficultyCode)).isInstanceOf(ParseResult.Invalid.class);

        String wrongQuestionTypeName = singlePriorityJson(
                "Môn Toán đạt mức Khá.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Đúng/Sai.",
                null);
        assertThat(validator.parse(ctx, wrongQuestionTypeName)).isInstanceOf(ParseResult.Invalid.class);

        String wrongQuestionTypeCode = singlePriorityJson(
                "Môn Toán đạt mức Khá.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, dạng SINGLE_CHOICE.",
                null);
        assertThat(validator.parse(ctx, wrongQuestionTypeCode)).isInstanceOf(ParseResult.Invalid.class);

        String missingPracticePlan = """
                {
                  "summary": "Môn Toán đạt mức Khá.",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cấp số cộng",
                      "evidence": "Đúng 7/25 câu qua 2 lượt làm trong 90 ngày",
                      "observation": "Sai công thức số hạng tổng quát",
                      "whyPriority": "Tỷ lệ đúng thấp",
                      "nextAction": "Ôn lại bài Cấp số cộng",
                      "selfCheck": "Kiểm tra lại u_n"
                    }
                  ],
                  "strengths": []
                }
                """.formatted(TOPIC_A);
        assertThat(validator.parse(ctx, missingPracticePlan)).isInstanceOf(ParseResult.Invalid.class);

        PracticePlanSummary vdcPlan = new PracticePlanSummary(
                "PRACTICE", 10, "VDC", null, null, null, null, false);
        CommentaryContext vdcCtx = cr1SubjectContext(
                vdcPlan,
                new StabilitySummary("NOT_ENOUGH", null, 2),
                new TrendSummary("NOT_ENOUGH", null, 2));
        String vdcValid = singlePriorityJson(
                "Môn Toán đạt mức Khá.",
                "Luyện thêm 10 câu mới ở mức Vận dụng cao.",
                null);
        assertThat(validator.parse(vdcCtx, vdcValid)).isInstanceOf(ParseResult.Valid.class);

        PracticePlanSummary countOnlyPlan = new PracticePlanSummary(
                "PRACTICE", 10, null, null, null, null, null, false);
        CommentaryContext countOnlyCtx = cr1SubjectContext(
                countOnlyPlan,
                new StabilitySummary("NOT_ENOUGH", null, 2),
                new TrendSummary("NOT_ENOUGH", null, 2));
        assertThat(validator.parse(countOnlyCtx, singlePriorityJson(
                        "Môn Toán đạt mức Khá.", "Luyện thêm 10 câu mới cho chủ đề này.", null)))
                .isInstanceOf(ParseResult.Valid.class);
        assertThat(validator.parse(countOnlyCtx, singlePriorityJson(
                        "Môn Toán đạt mức Khá.", "Luyện thêm 10 câu mới ở mức Thông hiểu.", null)))
                .isInstanceOf(ParseResult.Invalid.class);
        assertThat(validator.parse(countOnlyCtx, singlePriorityJson(
                        "Môn Toán đạt mức Khá.", "Luyện thêm 10 câu mới dạng Trả lời ngắn.", null)))
                .isInstanceOf(ParseResult.Invalid.class);
    }

    @Test
    void cr1_ac2_trendRequirementDependsOnStabilityAndTrendNotEnoughState() {
        PracticePlanSummary plan = new PracticePlanSummary(
                "PRACTICE", 10, "TH", List.of("SHORT_ANSWER"), null, null, null, false);

        CommentaryContext bothNotEnough = cr1SubjectContext(
                plan,
                new StabilitySummary("NOT_ENOUGH", null, 2),
                new TrendSummary("NOT_ENOUGH", null, 2));
        String withoutTrend = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                null);
        ParseResult<CommentaryOutput> okWithoutTrend = validator.parse(bothNotEnough, withoutTrend);
        assertThat(okWithoutTrend).isInstanceOf(ParseResult.Valid.class);
        assertThat(((ParseResult.Valid<CommentaryOutput>) okWithoutTrend).output().trend()).isNull();

        String withNotEnoughTrendText = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                "Chưa đủ lượt làm để đánh giá độ ổn định và xu hướng.");
        ParseResult<CommentaryOutput> okWithNote = validator.parse(bothNotEnough, withNotEnoughTrendText);
        assertThat(okWithNote).isInstanceOf(ParseResult.Valid.class);
        assertThat(((ParseResult.Valid<CommentaryOutput>) okWithNote).output().trend())
                .isEqualTo("Chưa đủ lượt làm để đánh giá độ ổn định và xu hướng.");

        CommentaryContext stabilityReadyTrendNotEnough = cr1SubjectContext(
                plan,
                new StabilitySummary("VARIABLE", 11.2, 3),
                new TrendSummary("NOT_ENOUGH", null, 3));
        assertThat(validator.parse(stabilityReadyTrendNotEnough, withoutTrend))
                .isInstanceOf(ParseResult.Invalid.class);

        String stabilityOnlyTrendText = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                "Qua 3 lượt làm, kết quả dao động với độ lệch 11,2 điểm %; chưa đủ lượt làm để đánh giá xu hướng.");
        ParseResult<CommentaryOutput> okStabilityOnly =
                validator.parse(stabilityReadyTrendNotEnough, stabilityOnlyTrendText);
        assertThat(okStabilityOnly).isInstanceOf(ParseResult.Valid.class);
        assertThat(((ParseResult.Valid<CommentaryOutput>) okStabilityOnly).output().trend())
                .contains("11,2");

        CommentaryContext trendReadyStabilityNotEnough = cr1SubjectContext(
                plan,
                new StabilitySummary("NOT_ENOUGH", null, 4),
                new TrendSummary("DECLINING", -6.0, 4));
        assertThat(validator.parse(trendReadyStabilityNotEnough, withoutTrend))
                .isInstanceOf(ParseResult.Invalid.class);
    }

    @Test
    void cr1_ac3_trendValidatesSignDecimalFormatsToleranceAndRejectsForeignNumbers() {
        PracticePlanSummary plan = new PracticePlanSummary(
                "PRACTICE", 10, "TH", List.of("SHORT_ANSWER"), null, null, null, false);
        CommentaryContext decliningCtx = cr1SubjectContext(
                plan,
                new StabilitySummary("VARIABLE", 11.2, 4),
                new TrendSummary("DECLINING", -6.0, 4));

        String validWordMinus = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                "Qua 4 lượt làm, độ lệch 11,2 điểm % và xu hướng giảm 6 điểm % so với nửa đầu.");
        assertThat(validator.parse(decliningCtx, validWordMinus)).isInstanceOf(ParseResult.Valid.class);

        String validUnicodeMinusAndRawStdDev = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                "Độ lệch 11.18 điểm %, xu hướng đi xuống −6 điểm %.");
        assertThat(validator.parse(decliningCtx, validUnicodeMinusAndRawStdDev))
                .isInstanceOf(ParseResult.Valid.class);

        String validAsciiMinus = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                "Kết quả dao động (lệch 11 điểm %), xu hướng -6,0 điểm %.");
        assertThat(validator.parse(decliningCtx, validAsciiMinus)).isInstanceOf(ParseResult.Valid.class);

        String wrongPlusSign = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                "Độ lệch 11,2 điểm %, xu hướng +6 điểm %.");
        assertThat(validator.parse(decliningCtx, wrongPlusSign)).isInstanceOf(ParseResult.Invalid.class);

        String foreignSubjectNumber = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                "Độ lệch 15,0 điểm %, xu hướng −6 điểm %.");
        assertThat(validator.parse(decliningCtx, foreignSubjectNumber)).isInstanceOf(ParseResult.Invalid.class);

        String signedStdDev = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                "Độ lệch −11,2 điểm %, xu hướng −6 điểm %.");
        assertThat(validator.parse(decliningCtx, signedStdDev)).isInstanceOf(ParseResult.Invalid.class);

        CommentaryContext improvingCtx = cr1SubjectContext(
                plan,
                new StabilitySummary("VARIABLE", 11.2, 4),
                new TrendSummary("IMPROVING", 20.0, 4));
        String validImproving = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                "Qua 4 lượt làm, kết quả dao động (lệch 11,2 điểm %) nhưng xu hướng tiến bộ +20,0 điểm %.");
        assertThat(validator.parse(improvingCtx, validImproving)).isInstanceOf(ParseResult.Valid.class);

        String wrongMinusSignForImproving = singlePriorityJson(
                "Môn Toán đạt mức Trung bình.",
                "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
                "Qua 4 lượt làm, độ lệch 11,2 điểm %, xu hướng −20 điểm %.");
        assertThat(validator.parse(improvingCtx, wrongMinusSignForImproving))
                .isInstanceOf(ParseResult.Invalid.class);
    }

    @Test
    void cr1_ac5_legacyV1OutputRemainsReadableButPromptVersionIs2AndV1MissingFieldsRejectedForV2() throws Exception {
        assertThat(CommentaryOutput.PROMPT_VERSION).isEqualTo(2);

        String legacyV1Json = """
                {
                  "summary": "Trong 90 ngày qua, cần củng cố Cấp số cộng.",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cấp số cộng",
                      "evidence": "Đúng 7/25 câu qua 2 lượt trong 90 ngày gần đây",
                      "observation": "Sai công thức số hạng tổng quát",
                      "whyPriority": "Chủ đề đang ở nhãn Cần củng cố",
                      "nextAction": "Ôn lại công thức và làm thêm đề",
                      "selfCheck": "Kiểm tra lại u_5"
                    }
                  ],
                  "strengths": []
                }
                """.formatted(TOPIC_A);

        ObjectMapper mapper = new ObjectMapper();
        CommentaryOutput deserialized = mapper.readValue(legacyV1Json, CommentaryOutput.class);
        assertThat(deserialized.summary()).isNotBlank();
        assertThat(deserialized.trend()).isNull();
        assertThat(deserialized.priorities()).hasSize(1);
        assertThat(deserialized.priorities().getFirst().practicePlan()).isNull();
        assertThat(deserialized.toContentMap()).doesNotContainKey("trend");

        PracticePlanSummary plan = new PracticePlanSummary(
                "PRACTICE", 10, "TH", List.of("SHORT_ANSWER"), null, null, null, false);
        CommentaryContext v2Context = cr1SubjectContext(
                plan,
                new StabilitySummary("VARIABLE", 11.2, 4),
                new TrendSummary("IMPROVING", 20.0, 4));
        assertThat(validator.parse(v2Context, legacyV1Json)).isInstanceOf(ParseResult.Invalid.class);
    }

    @Test
    void ac109b_promptAllowsStatingEvaluatedLevelWhenLabelIsNotEnoughAndSeparatesLevelAndLabelGates() {
        LabelSummary notEnoughStrand = new LabelSummary(
                LabelCode.NOT_ENOUGH, 50, 45, 3, 3, 0, 0,
                List.of(new vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingStrand("GEO", "Hình học", 3, 5)),
                false);
        AnalysisScope scope = new AnalysisScope("HSA", MATH_ID, Range.D90);
        AnalysisBasis basis = new AnalysisBasis(
                UUID.randomUUID(), 3, "digest-cr2", scope, Instant.parse("2026-09-10T17:00:00Z"), Instant.now(),
                3, 50, 50, 41, 0, 9, 0, 1.0, 0.82, true, false, notEnoughStrand,
                List.of(), List.of(), List.of(), List.of(), List.of(), Set.of(),
                new LevelSummary("GOOD", 0.82, 0.692, 0.902),
                null,
                List.of(),
                List.of(),
                new StabilitySummary("STEADY", 4.0, 3),
                new TrendSummary("NOT_ENOUGH", null, 3),
                new PracticePlanSummary(
                        "FILL_GAP", null, null, null, null, null,
                        List.of(new vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingStrandRefSummary("GEO", "Hình học", 2)),
                        false));

        CommentaryPromptBuilder promptBuilder = new CommentaryPromptBuilder(new ObjectMapper());
        CommentaryContext viCtx = new CommentaryContext(
                UUID.randomUUID(), scope, "vi", basis, List.of(), List.of(), "s-vi", "fp-vi", "s-vi:fp-vi");
        CommentaryContext enCtx = new CommentaryContext(
                UUID.randomUUID(), scope, "en", basis, List.of(), List.of(), "s-en", "fp-en", "s-en:fp-en");

        assertThat(viCtx.requiresNotEnoughDataNote()).isTrue();
        ModelRequest.TextPrompt viPrompt = promptBuilder.build(viCtx);
        ModelRequest.TextPrompt enPrompt = promptBuilder.build(enCtx);

        assertThat(viPrompt.systemPrompt())
                .contains("kể cả khi nhãn")
                .contains("không kết luận nhãn")
                .doesNotContain("không nêu mức năng lực hay nhãn cho bất kỳ phạm vi hoặc mục nào có mã NOT_ENOUGH");
        assertThat(enPrompt.systemPrompt())
                .contains("even if scopeLabel.code is NOT_ENOUGH")
                .contains("never state a strength/needs-work label when the label is NOT_ENOUGH")
                .doesNotContain("Never state a competency level or label for any scope or item with code NOT_ENOUGH");
    }

    private static CommentaryContext cr1SubjectContext(
            PracticePlanSummary focusPlan,
            StabilitySummary stability,
            TrendSummary trend) {
        LabelSummary needsWork = new LabelSummary(LabelCode.NEEDS_WORK, 25, 25, 2, 2, 0, 0, List.of(), false);
        FocusTarget target = new FocusTarget(
                TargetKind.TOPIC, MATH_ID, "TOAN", "Toán học", "Math",
                TOPIC_A, "CSC", "Cấp số cộng", "Arithmetic Progression",
                needsWork, 25, 2, 7, 0, 18, 0.476, List.of(),
                new LevelSummary("VERY_WEAK", 0.28, 0.143, 0.476),
                focusPlan);
        AnalysisScope scope = new AnalysisScope("HSA", MATH_ID, Range.D90);
        AnalysisBasis basis = new AnalysisBasis(
                UUID.randomUUID(), 2, "digest-cr1", scope, Instant.parse("2026-09-10T17:00:00Z"), Instant.now(),
                Math.max(2, stability.attemptCount()), 50, 50, 32, 0, 18, 0, 1.0, 0.64, true, false,
                new LabelSummary(LabelCode.NEUTRAL, 50, 45, 3, 3, 0, 0, List.of(), false),
                List.of(), List.of(), List.of(target), List.of(), List.of(), Set.of(),
                new LevelSummary("AVERAGE", 0.64, 0.501, 0.759),
                null,
                List.of(),
                List.of(),
                stability,
                trend,
                null);
        return new CommentaryContext(
                UUID.randomUUID(), scope, "vi", basis,
                List.of(new FocusTargetContext(target, List.of())), List.of(),
                "scope-cr1", "fp-cr1", "scope-cr1:fp-cr1");
    }

    private static String singlePriorityJson(String summary, String practicePlan, String trend) {
        String trendField = trend == null ? "" : ",\n  \"trend\": \"" + trend + "\"";
        return """
                {
                  "summary": "%s",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cấp số cộng",
                      "evidence": "Đúng 7/25 câu qua 2 lượt làm trong 90 ngày",
                      "observation": "Sai công thức số hạng tổng quát",
                      "whyPriority": "Tỷ lệ đúng thấp",
                      "nextAction": "Xem lại các câu sai và làm thêm đề",
                      "selfCheck": "Kiểm tra lại công sai",
                      "practicePlan": "%s"
                    }
                  ],
                  "strengths": []%s
                }
                """.formatted(summary, TOPIC_A, practicePlan, trendField);
    }

    private static CommentaryContext twoFocusAndOneStrengthContext() {
        LabelSummary needsWork = new LabelSummary(LabelCode.NEEDS_WORK, 25, 25, 3, 2, 0, 0, List.of(), false);
        LabelSummary strength = new LabelSummary(LabelCode.STRENGTH, 48, 45, 4, 3, 0, 0, List.of(), false);

        FocusTarget t1 = new FocusTarget(
                TargetKind.TOPIC, MATH_ID, "TOAN", "Toán học", "Math",
                TOPIC_A, "CSC", "Cấp số cộng", "Arithmetic Progression",
                needsWork, 25, 3, 8, 2, 15, 0.58, List.of(), null, null);
        FocusTarget t2 = new FocusTarget(
                TargetKind.TOPIC, MATH_ID, "TOAN", "Toán học", "Math",
                TOPIC_B, "HS", "Hàm số", "Functions",
                needsWork, 30, 4, 10, 0, 20, 0.51, List.of(), null, null);
        StrengthTarget s1 = new StrengthTarget(
                TargetKind.SUBJECT, LIT_ID, "VAN", "Ngữ văn", "Literature",
                null, null, null, null,
                strength, 48, 4, 42, 0.75, null);

        AnalysisScope scope = new AnalysisScope("HSA", null, Range.D90);
        AnalysisBasis basis = new AnalysisBasis(
                UUID.randomUUID(), 1, "digest", scope, Instant.parse("2026-09-10T17:00:00Z"), Instant.now(),
                4, 103, 103, 60, 2, 41, 0, 1.0, 60.0 / 103.0, true, true, null,
                List.of(), List.of(), List.of(t1, t2), List.of(s1), List.of(), Set.of(),
                null, null, null, null, null, null, null);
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
                List.of(), List.of(), List.of(), List.of(), List.of(), Set.of(),
                null, null, null, null, null, null, null);
        return new CommentaryContext(
                UUID.randomUUID(), scope, "vi", basis, List.of(), List.of(),
                "scope-ne", "fp-ne", "scope-ne:fp-ne");
    }
}
