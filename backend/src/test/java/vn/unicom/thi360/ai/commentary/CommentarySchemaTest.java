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
                  "summary": "ToÃ¡n cÃ³ 2 chá»§ Ä‘á» cáº§n cá»§ng cá»‘; Ngá»¯ vÄƒn lÃ  tháº¿ máº¡nh á»•n Ä‘á»‹nh.",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cáº¥p sá»‘ cá»™ng",
                      "evidence": "ÄÃºng 8/25 cÃ¢u (2 Ä‘Ãºng má»™t pháº§n, 15 sai) qua 3 lÆ°á»£t trong 90 ngÃ y",
                      "observation": "ThÆ°á»ng nháº§m cÃ´ng thá»©c \\\\(u_n = u_1 + (n-1)d\\\\) khi \\\\(n > 1\\\\)",
                      "whyPriority": "Tá»· lá»‡ Ä‘Ãºng tháº¥p nháº¥t trong pháº¡m vi ToÃ¡n",
                      "nextAction": "Xem láº¡i cÃ¡c cÃ¢u sai vÃ  luyá»‡n thÃªm bÃ i thi thá»­ cÃ³ chá»§ Ä‘á» nÃ y",
                      "selfCheck": "Kiá»ƒm tra dáº¥u cá»§a cÃ´ng sai trÆ°á»›c khi chá»‘t Ä‘Ã¡p Ã¡n"
                    },
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "HÃ m sá»‘",
                      "evidence": "ÄÃºng 10/30 cÃ¢u qua 4 lÆ°á»£t trong 90 ngÃ y",
                      "observation": "Hay bá» sÃ³t Ä‘iá»ƒm cá»±c trá»‹ trÃªn Ä‘oáº¡n Ä‘Ã³ng",
                      "whyPriority": "Sá»‘ cÃ¢u sai cao qua 4 lÆ°á»£t lÃ m bÃ i",
                      "nextAction": "Ã”n báº£ng biáº¿n thiÃªn vÃ  kiá»ƒm tra hai Ä‘áº§u mÃºt",
                      "selfCheck": "Láº­p báº£ng biáº¿n thiÃªn Ä‘á»§ bÆ°á»›c trÆ°á»›c khi chá»n phÆ°Æ¡ng Ã¡n"
                    }
                  ],
                  "strengths": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngá»¯ vÄƒn",
                      "evidence": "ÄÃºng 42/48 cÃ¢u qua 4 lÆ°á»£t trong 90 ngÃ y",
                      "keepUpAction": "Duy trÃ¬ nhá»‹p lÃ m 1 Ä‘á» tá»•ng há»£p má»—i tuáº§n"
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
                  "summary": "Tá»•ng quan",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Chá»§ Ä‘á» láº¡",
                      "evidence": "ÄÃºng 8/25 cÃ¢u qua 3 lÆ°á»£t",
                      "observation": "Quan sÃ¡t",
                      "whyPriority": "LÃ½ do",
                      "nextAction": "HÃ nh Ä‘á»™ng",
                      "selfCheck": "Tá»± kiá»ƒm"
                    },
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "HÃ m sá»‘",
                      "evidence": "ÄÃºng 10/30 cÃ¢u qua 4 lÆ°á»£t",
                      "observation": "Quan sÃ¡t",
                      "whyPriority": "LÃ½ do",
                      "nextAction": "HÃ nh Ä‘á»™ng",
                      "selfCheck": "Tá»± kiá»ƒm"
                    }
                  ],
                  "strengths": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngá»¯ vÄƒn",
                      "evidence": "ÄÃºng 42/48 cÃ¢u qua 4 lÆ°á»£t",
                      "keepUpAction": "Duy trÃ¬"
                    }
                  ]
                }
                """.formatted(UNKNOWN_TOPIC, TOPIC_B, LIT_ID);
        assertThat(validator.parse(ctx, unknownTargetJson)).isInstanceOf(ParseResult.Invalid.class);

        String strengthInPriorityJson = """
                {
                  "summary": "Tá»•ng quan",
                  "priorities": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngá»¯ vÄƒn",
                      "evidence": "ÄÃºng 42/48 cÃ¢u qua 4 lÆ°á»£t",
                      "observation": "Quan sÃ¡t",
                      "whyPriority": "LÃ½ do",
                      "nextAction": "HÃ nh Ä‘á»™ng",
                      "selfCheck": "Tá»± kiá»ƒm"
                    },
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "HÃ m sá»‘",
                      "evidence": "ÄÃºng 10/30 cÃ¢u qua 4 lÆ°á»£t",
                      "observation": "Quan sÃ¡t",
                      "whyPriority": "LÃ½ do",
                      "nextAction": "HÃ nh Ä‘á»™ng",
                      "selfCheck": "Tá»± kiá»ƒm"
                    }
                  ],
                  "strengths": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngá»¯ vÄƒn",
                      "evidence": "ÄÃºng 42/48 cÃ¢u qua 4 lÆ°á»£t",
                      "keepUpAction": "Duy trÃ¬"
                    }
                  ]
                }
                """.formatted(LIT_ID, TOPIC_B, LIT_ID);
        assertThat(validator.parse(ctx, strengthInPriorityJson)).isInstanceOf(ParseResult.Invalid.class);

        String swappedEvidenceJson = """
                {
                  "summary": "Tá»•ng quan",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cáº¥p sá»‘ cá»™ng",
                      "evidence": "ÄÃºng 10/30 cÃ¢u qua 4 lÆ°á»£t trong 90 ngÃ y",
                      "observation": "Quan sÃ¡t",
                      "whyPriority": "LÃ½ do",
                      "nextAction": "HÃ nh Ä‘á»™ng",
                      "selfCheck": "Tá»± kiá»ƒm"
                    },
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "HÃ m sá»‘",
                      "evidence": "ÄÃºng 10/30 cÃ¢u qua 4 lÆ°á»£t trong 90 ngÃ y",
                      "observation": "Quan sÃ¡t",
                      "whyPriority": "LÃ½ do",
                      "nextAction": "HÃ nh Ä‘á»™ng",
                      "selfCheck": "Tá»± kiá»ƒm"
                    }
                  ],
                  "strengths": [
                    {
                      "targetKind": "SUBJECT",
                      "targetId": "%s",
                      "focus": "Ngá»¯ vÄƒn",
                      "evidence": "ÄÃºng 42/48 cÃ¢u qua 4 lÆ°á»£t trong 90 ngÃ y",
                      "keepUpAction": "Duy trÃ¬"
                    }
                  ]
                }
                """.formatted(TOPIC_A, TOPIC_B, LIT_ID);
        assertThat(validator.parse(ctx, swappedEvidenceJson)).isInstanceOf(ParseResult.Invalid.class);

        String unsafeJson = """
                {
                  "summary": "Xem thÃªm táº¡i https://example.com",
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
                  "summary": "ChÆ°a Ä‘á»§ dá»¯ liá»‡u Ä‘á»ƒ xáº¿p nhÃ£n.",
                  "priorities": [],
                  "strengths": [],
                  "notEnoughData": {
                    "whatIsMissing": "Cáº§n thÃªm 15 cÃ¢u khÃ¡c nhau vÃ  1 lÆ°á»£t thi ná»¯a",
                    "recommendedNextStep": "HoÃ n thÃ nh thÃªm má»™t Ä‘á» thi thá»­ trong ká»³ HSA"
                  }
                }
                """;
        ParseResult<CommentaryOutput> ok = validator.parse(ctx, validEmptyPriorities);
        assertThat(ok).isInstanceOf(ParseResult.Valid.class);
        assertThat(((ParseResult.Valid<CommentaryOutput>) ok).output().priorities()).isEmpty();

        String unexpectedPriority = """
                {
                  "summary": "TÃ³m táº¯t",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cáº¥p sá»‘ cá»™ng",
                      "evidence": "ÄÃºng 5/10 cÃ¢u qua 1 lÆ°á»£t",
                      "observation": "Quan sÃ¡t",
                      "whyPriority": "LÃ½ do",
                      "nextAction": "HÃ nh Ä‘á»™ng",
                      "selfCheck": "Tá»± kiá»ƒm"
                    }
                  ],
                  "strengths": []
                }
                """.formatted(TOPIC_A);
        assertThat(validator.parse(ctx, unexpectedPriority)).isInstanceOf(ParseResult.Invalid.class);
    }

    private static CommentaryContext twoFocusAndOneStrengthContext() {
        LabelSummary needsWork = new LabelSummary(LabelCode.NEEDS_WORK, 25, 25, 3, 2, 0, 0, List.of(), false);
        LabelSummary strength = new LabelSummary(LabelCode.STRENGTH, 48, 45, 4, 3, 0, 0, List.of(), false);

        FocusTarget t1 = new FocusTarget(
                TargetKind.TOPIC, MATH_ID, "TOAN", "ToÃ¡n há»c", "Math",
                TOPIC_A, "CSC", "Cáº¥p sá»‘ cá»™ng", "Arithmetic Progression",
                needsWork, 25, 3, 8, 2, 15, 0.58, List.of());
        FocusTarget t2 = new FocusTarget(
                TargetKind.TOPIC, MATH_ID, "TOAN", "ToÃ¡n há»c", "Math",
                TOPIC_B, "HS", "HÃ m sá»‘", "Functions",
                needsWork, 30, 4, 10, 0, 20, 0.51, List.of());
        StrengthTarget s1 = new StrengthTarget(
                TargetKind.SUBJECT, LIT_ID, "VAN", "Ngá»¯ vÄƒn", "Literature",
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
