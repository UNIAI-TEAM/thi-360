package vn.unicom.thi360.ai.explanation;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.ClozeBlank;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.MatchingPair;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.MatchingSide;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Option;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Statement;
import vn.unicom.thi360.ai.application.explanation.ExplanationPromptBuilder;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Outcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class ExplanationPromptBuilderTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(strings = {"vi", "en"})
    void singlePartItemOmitsPartsFromSchemaAndAddsNoPartsRule(String locale) throws Exception {
        List<ExplanationContext> singlePartContexts = List.of(
                singleChoiceContext(locale, Outcome.WRONG),
                singleChoiceContext(locale, Outcome.CORRECT),
                singleChoiceContext(locale, Outcome.BLANK),
                shortAnswerContext(locale, Outcome.WRONG),
                multipleChoiceContext(locale, Outcome.WRONG));

        for (ExplanationContext context : singlePartContexts) {
            assertThat(context.expectedParts()).isEmpty();
            ModelRequest.TextPrompt prompt = ExplanationPromptBuilder.build(context, MediaTexts.empty());

            assertThat(prompt.systemPrompt())
                    .as("system prompt for %s/%s (%s)", context.questionType(), context.outcome(), locale)
                    .doesNotContain("\"parts\"");
            assertThat(prompt.userPrompt()).doesNotContain("parts[]");

            JsonNode schema = extractJsonSchema(prompt.systemPrompt());
            assertThat(schema.has("parts")).isFalse();
            assertThat(schema.get("outcome").asText()).isEqualTo(context.outcome().name());
            assertThat(schema.has("contentConflict")).isTrue();

            if ("en".equals(locale)) {
                assertThat(prompt.systemPrompt()).contains("Do NOT include the parts field");
            } else {
                assertThat(prompt.systemPrompt()).contains("KHÔNG trả trường parts");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"vi", "en"})
    void multiPartItemKeepsPartsInSchemaAndOmitsNoPartsRule(String locale) throws Exception {
        List<ExplanationContext> multiPartContexts = List.of(
                trueFalseContext(locale, Outcome.PARTIAL),
                clozeContext(locale, Outcome.WRONG),
                matchingContext(locale, Outcome.PARTIAL),
                multipleChoiceContext(locale, Outcome.PARTIAL));

        for (ExplanationContext context : multiPartContexts) {
            assertThat(context.expectedParts()).isNotEmpty();
            ModelRequest.TextPrompt prompt = ExplanationPromptBuilder.build(context, MediaTexts.empty());

            assertThat(prompt.systemPrompt())
                    .as("system prompt for %s/%s (%s)", context.questionType(), context.outcome(), locale)
                    .contains("\"parts\"");
            assertThat(prompt.userPrompt()).contains("parts[]");

            JsonNode schema = extractJsonSchema(prompt.systemPrompt());
            assertThat(schema.has("parts")).isTrue();
            assertThat(schema.get("parts").isArray()).isTrue();
            assertThat(schema.get("outcome").asText()).isEqualTo(context.outcome().name());

            if ("en".equals(locale)) {
                assertThat(prompt.systemPrompt()).doesNotContain("Do NOT include the parts field");
            } else {
                assertThat(prompt.systemPrompt()).doesNotContain("KHÔNG trả trường parts");
            }
        }
    }

    @Test
    void multiPartSchemaPreservesExactLocalizedFieldPlaceholders() {
        ModelRequest.TextPrompt viPrompt =
                ExplanationPromptBuilder.build(trueFalseContext("vi", Outcome.PARTIAL), MediaTexts.empty());
        assertThat(viPrompt.systemPrompt())
                .contains("\"parts\": [{\"label\": \"nhãn ý\", \"status\": \"CORRECT|WRONG|MISSING\", \"note\": \"giải thích\"}],");

        ModelRequest.TextPrompt enPrompt =
                ExplanationPromptBuilder.build(trueFalseContext("en", Outcome.PARTIAL), MediaTexts.empty());
        assertThat(enPrompt.systemPrompt())
                .contains("\"parts\": [{\"label\": \"string\", \"status\": \"CORRECT|WRONG|MISSING\", \"note\": \"string\"}],");
    }

    private static JsonNode extractJsonSchema(String systemPrompt) throws Exception {
        int start = systemPrompt.indexOf('{');
        int end = systemPrompt.indexOf("\n}\n", start);
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String jsonBlock = systemPrompt.substring(start, end + 2);
        return OBJECT_MAPPER.readTree(jsonBlock);
    }

    private static ExplanationContext singleChoiceContext(String locale, Outcome outcome) {
        return new ExplanationContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                locale,
                UUID.randomUUID(),
                1,
                "AIX-SC-1",
                QuestionType.SINGLE_CHOICE,
                true,
                outcome,
                null,
                "<p>Tính \\(u_5\\)</p>",
                "<p>Lời giải</p>",
                List.of(
                        new Option("A", "<p>14</p>", true, outcome == Outcome.CORRECT),
                        new Option("B", "<p>17</p>", false, outcome == Outcome.WRONG)),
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

    private static ExplanationContext shortAnswerContext(String locale, Outcome outcome) {
        return new ExplanationContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                locale,
                UUID.randomUUID(),
                1,
                "AIX-SA-1",
                QuestionType.SHORT_ANSWER,
                true,
                outcome,
                null,
                "<p>Tính giá trị biểu thức</p>",
                "<p>Lời giải</p>",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of("42"),
                "40",
                "",
                "",
                List.of());
    }

    private static ExplanationContext multipleChoiceContext(String locale, Outcome outcome) {
        return new ExplanationContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                locale,
                UUID.randomUUID(),
                1,
                "AIX-MC-1",
                QuestionType.MULTIPLE_CHOICE,
                true,
                outcome,
                null,
                "<p>Chọn các phương án đúng</p>",
                "<p>Lời giải</p>",
                List.of(
                        new Option("A", "<p>Ý A</p>", true, true),
                        new Option("B", "<p>Ý B</p>", false, true),
                        new Option("C", "<p>Ý C</p>", true, false)),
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

    private static ExplanationContext trueFalseContext(String locale, Outcome outcome) {
        return new ExplanationContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                locale,
                UUID.randomUUID(),
                1,
                "AIX-TF-1",
                QuestionType.TRUE_FALSE,
                true,
                outcome,
                null,
                "<p>Xét các mệnh đề</p>",
                "<p>Lời giải</p>",
                List.of(),
                List.of(
                        new Statement("a", "<p>Mệnh đề a</p>", true, true, true),
                        new Statement("b", "<p>Mệnh đề b</p>", false, true, false)),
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

    private static ExplanationContext clozeContext(String locale, Outcome outcome) {
        return new ExplanationContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                locale,
                UUID.randomUUID(),
                1,
                "AIX-CL-1",
                QuestionType.CLOZE,
                true,
                outcome,
                null,
                "<p>Điền vào chỗ trống</p>",
                "<p>Lời giải</p>",
                List.of(),
                List.of(),
                List.of(
                        new ClozeBlank("1", List.of("H2O"), "CO2", "WRONG"),
                        new ClozeBlank("2", List.of("O2"), "", "MISSING")),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                "",
                "",
                List.of());
    }

    private static ExplanationContext matchingContext(String locale, Outcome outcome) {
        return new ExplanationContext(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                locale,
                UUID.randomUUID(),
                1,
                "AIX-MT-1",
                QuestionType.MATCHING,
                true,
                outcome,
                null,
                "<p>Ghép cột trái với cột phải</p>",
                "<p>Lời giải</p>",
                List.of(),
                List.of(),
                List.of(),
                List.of(new MatchingSide("1", "<p>Trái 1</p>"), new MatchingSide("2", "<p>Trái 2</p>")),
                List.of(new MatchingSide("A", "<p>Phải A</p>"), new MatchingSide("B", "<p>Phải B</p>")),
                List.of(
                        new MatchingPair("1", "A", "A", true),
                        new MatchingPair("2", "B", null, false)),
                List.of(),
                null,
                "",
                "",
                List.of());
    }
}
