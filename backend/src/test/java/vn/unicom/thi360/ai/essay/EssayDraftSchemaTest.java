package vn.unicom.thi360.ai.essay;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.application.essay.EssayDraftContext;
import vn.unicom.thi360.ai.application.essay.EssayDraftOutput;
import vn.unicom.thi360.ai.application.essay.EssayDraftPromptBuilder;
import vn.unicom.thi360.ai.application.essay.EssayDraftSchemaValidator;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.attempt.spi.DraftConfidence;
import vn.unicom.thi360.attempt.spi.EssayDraftSource;
import vn.unicom.thi360.attempt.spi.SourceCriterion;

class EssayDraftSchemaTest {

    private final EssayDraftSchemaValidator validator = new EssayDraftSchemaValidator(new ObjectMapper());

    @Test
    void acceptsValidDraftAndPreservesRubricOrder() {
        EssayDraftSource source = sourceWithTwoCriteria("10", "0.01", "5", "5");
        String json = """
                {
                  "criteria": [
                    {"id": "c2", "points": 4.25, "reason": "Diễn đạt mạch lạc."},
                    {"id": "c1", "points": 3.75, "reason": "Lập luận đầy đủ."}
                  ],
                  "points": 8,
                  "summary": "Bài viết khá tốt.",
                  "confidence": "HIGH"
                }
                """;

        ParseResult<EssayDraftOutput> result = validator.parse(source, json);
        assertThat(result).isInstanceOf(ParseResult.Valid.class);
        EssayDraftOutput out = ((ParseResult.Valid<EssayDraftOutput>) result).output();
        assertThat(out.points()).isEqualByComparingTo("8");
        assertThat(out.confidence()).isEqualTo(DraftConfidence.HIGH);
        assertThat(out.criteria()).extracting(c -> c.id()).containsExactly("c1", "c2");
    }

    @Test
    void rejectsAllSixInvalidCasesFromAc4() {
        EssayDraftSource source = sourceWithTwoCriteria("10", "0.01", "5", "5");

        // 1. Sum mismatch (criteria sum 6 vs points 7)
        assertInvalid(source, """
                {
                  "criteria": [
                    {"id": "c1", "points": 3, "reason": "Đạt ý 1."},
                    {"id": "c2", "points": 3, "reason": "Đạt ý 2."}
                  ],
                  "points": 7,
                  "summary": "Tổng lệch.",
                  "confidence": "MEDIUM"
                }
                """);

        // 2. Missing criterion
        assertInvalid(source, """
                {
                  "criteria": [
                    {"id": "c1", "points": 5, "reason": "Thiếu c2."}
                  ],
                  "points": 5,
                  "summary": "Thiếu tiêu chí.",
                  "confidence": "MEDIUM"
                }
                """);

        // 3. Criterion exceeds max (points also exceeds max)
        assertInvalid(source, """
                {
                  "criteria": [
                    {"id": "c1", "points": 6, "reason": "Vượt trần."},
                    {"id": "c2", "points": 5, "reason": "Đủ trần."}
                  ],
                  "points": 11,
                  "summary": "Vượt tối đa.",
                  "confidence": "HIGH"
                }
                """);

        // 4. 10-point 1:1 question returning 5.5 + 4.5 (c1 exceeds scaled max 5)
        assertInvalid(source, """
                {
                  "criteria": [
                    {"id": "c1", "points": 5.5, "reason": "Vượt 5."},
                    {"id": "c2", "points": 4.5, "reason": "Trong trần."}
                  ],
                  "points": 10,
                  "summary": "Vượt trần quy đổi.",
                  "confidence": "HIGH"
                }
                """);

        // 5. 3.125 on a 0.01-unit question
        assertInvalid(source, """
                {
                  "criteria": [
                    {"id": "c1", "points": 3.125, "reason": "Sai bước điểm."},
                    {"id": "c2", "points": 1.875, "reason": "Sai bước điểm."}
                  ],
                  "points": 5,
                  "summary": "Sai đơn vị.",
                  "confidence": "MEDIUM"
                }
                """);

        // 6. Contains HTML <a href>
        assertInvalid(source, """
                {
                  "criteria": [
                    {"id": "c1", "points": 4, "reason": "Xem <a href=\\"https://evil.example\\">đây</a>."},
                    {"id": "c2", "points": 3, "reason": "Ổn."}
                  ],
                  "points": 7,
                  "summary": "Có thẻ HTML.",
                  "confidence": "HIGH"
                }
                """);
    }

    @Test
    void enforcesFourDecimalUnitAndLengthBoundsAndNoRubric() {
        EssayDraftSource fineSource = sourceWithTwoCriteria("0.125", "0.0001", "0.0417", "0.0833");
        ParseResult<EssayDraftOutput> ok = validator.parse(fineSource, """
                {
                  "criteria": [
                    {"id": "c1", "points": 0.0417, "reason": "Đạt."},
                    {"id": "c2", "points": 0.0833, "reason": "Đạt."}
                  ],
                  "points": 0.125,
                  "summary": "Đủ điểm.",
                  "confidence": "HIGH"
                }
                """);
        assertThat(ok).isInstanceOf(ParseResult.Valid.class);

        assertInvalid(fineSource, """
                {
                  "criteria": [
                    {"id": "c1", "points": 0.04175, "reason": "Quá 4 chữ số."},
                    {"id": "c2", "points": 0.08325, "reason": "Quá 4 chữ số."}
                  ],
                  "points": 0.125,
                  "summary": "Sai bước.",
                  "confidence": "HIGH"
                }
                """);

        EssayDraftSource noRubric = new EssayDraftSource(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                "<p>Đề</p>",
                null,
                "Hướng dẫn",
                List.of(),
                new BigDecimal("0.01"),
                null,
                null,
                new BigDecimal("10"),
                "Bài làm",
                2,
                List.of());
        assertThat(validator.parse(noRubric, """
                {"criteria":[],"points":7.5,"summary":"Tốt.","confidence":"LOW"}
                """)).isInstanceOf(ParseResult.Valid.class);
        assertInvalid(noRubric, """
                {"criteria":[{"id":"c1","points":7.5,"reason":"Lạ"}],"points":7.5,"summary":"Tốt.","confidence":"LOW"}
                """);

        String tooLongReason = "a".repeat(501);
        assertInvalid(sourceWithTwoCriteria("10", "0.01", "5", "5"), """
                {
                  "criteria": [
                    {"id": "c1", "points": 4, "reason": "%s"},
                    {"id": "c2", "points": 3, "reason": "Ổn"}
                  ],
                  "points": 7,
                  "summary": "Tóm tắt",
                  "confidence": "HIGH"
                }
                """.formatted(tooLongReason));

        String tooLongSummary = "b".repeat(1001);
        assertInvalid(noRubric, """
                {"criteria":[],"points":7,"summary":"%s","confidence":"HIGH"}
                """.formatted(tooLongSummary));
    }

    @Test
    void rejectsHighPrecisionAndSubnormalBoundaryNumbersAndKeepsValidControls() {
        ObjectMapper sharedMapper = new ObjectMapper();
        EssayDraftSchemaValidator localValidator = new EssayDraftSchemaValidator(sharedMapper);
        assertThat(sharedMapper.isEnabled(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)).isFalse();

        EssayDraftSource noRubric = new EssayDraftSource(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                "<p>Đề</p>",
                null,
                "Hướng dẫn",
                List.of(),
                new BigDecimal("0.01"),
                null,
                null,
                BigDecimal.TEN,
                "Bài làm",
                2,
                List.of());

        assertThat(localValidator.parse(noRubric, """
                {"criteria":[],"points":1e-400,"summary":"Số quá nhỏ.","confidence":"HIGH"}
                """)).isInstanceOf(ParseResult.Invalid.class);
        assertThat(localValidator.parse(noRubric, """
                {"criteria":[],"points":10.0000000000000001,"summary":"Vượt trần rất nhỏ.","confidence":"HIGH"}
                """)).isInstanceOf(ParseResult.Invalid.class);

        EssayDraftSource singleCriterion = new EssayDraftSource(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                "<p>Đề</p>",
                null,
                "Hướng dẫn",
                List.of(new SourceCriterion("c1", "Nội dung", BigDecimal.TEN)),
                new BigDecimal("0.01"),
                null,
                null,
                BigDecimal.TEN,
                "Bài làm",
                2,
                List.of());

        assertThat(localValidator.parse(singleCriterion, """
                {
                  "criteria": [{"id": "c1", "points": 1e-400, "reason": "Số quá nhỏ ở tiêu chí."}],
                  "points": 0,
                  "summary": "Tiêu chí sai bước.",
                  "confidence": "HIGH"
                }
                """)).isInstanceOf(ParseResult.Invalid.class);
        assertThat(localValidator.parse(singleCriterion, """
                {
                  "criteria": [{"id": "c1", "points": 10.0000000000000001, "reason": "Vượt trần ở tiêu chí."}],
                  "points": 10,
                  "summary": "Tiêu chí vượt trần.",
                  "confidence": "HIGH"
                }
                """)).isInstanceOf(ParseResult.Invalid.class);

        ParseResult<EssayDraftOutput> exactTenNoRubric = localValidator.parse(noRubric, """
                {"criteria":[],"points":10.0000,"summary":"Đủ điểm tối đa.","confidence":"HIGH"}
                """);
        assertThat(exactTenNoRubric).isInstanceOf(ParseResult.Valid.class);
        assertThat(((ParseResult.Valid<EssayDraftOutput>) exactTenNoRubric).output().points())
                .isEqualByComparingTo("10");

        ParseResult<EssayDraftOutput> exactTenWithCriterion = localValidator.parse(singleCriterion, """
                {
                  "criteria": [{"id": "c1", "points": 10.0000, "reason": "Đạt tối đa."}],
                  "points": 10.0000,
                  "summary": "Đủ điểm tối đa.",
                  "confidence": "HIGH"
                }
                """);
        assertThat(exactTenWithCriterion).isInstanceOf(ParseResult.Valid.class);
        assertThat(((ParseResult.Valid<EssayDraftOutput>) exactTenWithCriterion).output().points())
                .isEqualByComparingTo("10");

        EssayDraftSource fineSource = sourceWithTwoCriteria("0.125", "0.0001", "0.0417", "0.0833");
        ParseResult<EssayDraftOutput> fineValid = localValidator.parse(fineSource, """
                {
                  "criteria": [
                    {"id": "c1", "points": 0.0417, "reason": "Đạt."},
                    {"id": "c2", "points": 0.0833, "reason": "Đạt."}
                  ],
                  "points": 0.125,
                  "summary": "Đối chứng 4 chữ số thập phân.",
                  "confidence": "HIGH"
                }
                """);
        assertThat(fineValid).isInstanceOf(ParseResult.Valid.class);
    }

    @Test
    void promptIncludesScaledMaxFormatAndExcludesOriginalWeights() {
        EssayDraftSource source = sourceWithTwoCriteria("10", "0.01", "5", "5");
        ModelRequest.TextPrompt prompt = EssayDraftPromptBuilder.build(
                new EssayDraftContext(source, null), MediaTexts.empty());
        assertThat(prompt.userPrompt()).contains("(/ 5)");
        assertThat(prompt.userPrompt()).doesNotContain("tỷ trọng gốc");
    }

    private void assertInvalid(EssayDraftSource source, String rawJson) {
        ParseResult<EssayDraftOutput> result = validator.parse(source, rawJson);
        assertThat(result).isInstanceOf(ParseResult.Invalid.class);
    }

    private static EssayDraftSource sourceWithTwoCriteria(
            String pointsMax, String unit, String max1, String max2) {
        return new EssayDraftSource(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                "<p>Phân tích tác phẩm.</p>",
                null,
                "Chấm kỹ.",
                List.of(
                        new SourceCriterion("c1", "Nội dung", new BigDecimal(max1)),
                        new SourceCriterion("c2", "Diễn đạt", new BigDecimal(max2))),
                new BigDecimal(unit),
                null,
                null,
                new BigDecimal(pointsMax),
                "Bài làm học viên",
                4,
                List.of());
    }
}
