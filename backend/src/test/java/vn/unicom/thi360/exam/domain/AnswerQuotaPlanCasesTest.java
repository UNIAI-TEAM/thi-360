package vn.unicom.thi360.exam.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import vn.unicom.thi360.exam.domain.solver.LargestRemainderApportioner;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * {@link AnswerQuotaRoute#of} and {@link AnswerQuotaPlan#resolve} against the {@code route} and {@code resolve} cases
 * of {@code contracts/exam-structure/cases/answer-quotas.json} (plan T1 AC-6, AC-11). The {@code matches} cases belong
 * to the solver's predicate and are read by T5.
 */
class AnswerQuotaPlanCasesTest {
    private static final JsonNode CASES = ExamStructureCases.read("answer-quotas.json");
    private static final ExamKindStructureRules RULES = new ExamKindStructureRules(60, 20, 1,
            List.of(QuestionType.SINGLE_CHOICE, QuestionType.TRUE_FALSE, QuestionType.SHORT_ANSWER,
                    QuestionType.MATCHING), null, true, true, List.of("TOAN"), List.of("TOAN"), true, null);

    @TestFactory
    Stream<DynamicTest> route() {
        return PercentCasesTest.stream(CASES.path("route"), c -> {
            JsonNode quotas = c.path("answerQuotas");
            AnswerQuotas answerQuotas = new AnswerQuotas(unit(quotas.path("unit")), items(quotas.path("items")));
            AnswerQuotaRoute route = AnswerQuotaRoute.of(answerQuotas, c.path("kindHasRules").booleanValue() ? RULES : null);
            assertThat(route.hasTerms()).as("hasTerms").isEqualTo(c.path("expected").path("hasTerms").booleanValue());
            assertThat(route.needsNewResolution()).as("needsNewResolution")
                    .isEqualTo(c.path("expected").path("needsNewResolution").booleanValue());
        });
    }

    @TestFactory
    Stream<DynamicTest> resolve() {
        return PercentCasesTest.stream(CASES.path("resolve"), c -> {
            AnswerQuotaPlan.Result result = AnswerQuotaPlan.resolve(items(c.path("items")), unit(c.path("unit")),
                    c.path("count").intValue());
            JsonNode expected = c.path("expected");
            JsonNode expectedItems = expected.path("items");
            assertThat(result.items()).hasSize(expectedItems.size());
            for (int i = 0; i < expectedItems.size(); i++) {
                AnswerQuotaPlan.ResolvedAnswerQuota item = result.items().get(i);
                JsonNode want = expectedItems.get(i);
                assertThat(item.index()).isEqualTo(i);
                assertThat(item.key()).isEqualTo(want.path("key").asText());
                assertThat(item.operator()).isEqualTo(AnswerQuotaOperator.valueOf(want.path("operator").asText()));
                assertThat(item.required()).as(item.key()).isEqualTo(want.path("required").intValue());
            }
            JsonNode error = expected.path("error");
            if (error.isNull()) {
                assertThat(result.error()).isNull();
            } else {
                assertThat(result.error()).isNotNull();
                assertThat(result.error().code()).isEqualTo(error.path("code").asText());
                assertThat(result.error().required())
                        .isEqualTo(error.has("required") ? error.path("required").intValue() : null);
                if (error.has("available")) {
                    assertThat(result.error().available()).isEqualByComparingTo(error.path("available").decimalValue());
                } else {
                    assertThat(result.error().available()).isNull();
                }
            }
        });
    }

    /** An exact-only list of whole percents converts as today's solver apportioner does. */
    @TestFactory
    Stream<DynamicTest> exactWholePercentListsMatchTodaysConversion() {
        List<JsonNode> legacy = new ArrayList<>();
        CASES.path("resolve").forEach(c -> {
            List<AnswerQuota> items = items(c.path("items"));
            boolean exactWhole = items.stream().allMatch(item -> !item.atLeast() && item.answerFormats().isEmpty()
                    && item.value().stripTrailingZeros().scale() <= 0);
            if (exactWhole && unit(c.path("unit")) == MatrixUnit.PERCENT && c.path("expected").path("error").isNull()) {
                legacy.add(c);
            }
        });
        assertThat(legacy).isNotEmpty();
        return legacy.stream().map(c -> dynamicTest(c.path("name").asText(), () -> {
            List<AnswerQuota> items = items(c.path("items"));
            int count = c.path("count").intValue();
            int[] today = new LargestRemainderApportioner()
                    .apportion(items.stream().map(item -> item.value().intValueExact()).toList(), count);
            assertThat(AnswerQuotaPlan.resolve(items, MatrixUnit.PERCENT, count).items().stream()
                    .mapToInt(AnswerQuotaPlan.ResolvedAnswerQuota::required).toArray()).containsExactly(today);
        }));
    }

    private static MatrixUnit unit(JsonNode node) {
        return node.isNull() || node.isMissingNode() ? null : MatrixUnit.valueOf(node.asText());
    }

    private static List<AnswerQuota> items(JsonNode array) {
        List<AnswerQuota> items = new ArrayList<>();
        array.forEach(item -> {
            Set<AnswerFormat> formats = EnumSet.noneOf(AnswerFormat.class);
            item.path("answerFormats").forEach(format -> formats.add(AnswerFormat.valueOf(format.asText())));
            BigDecimal value = item.has("value") ? item.path("value").decimalValue() : null;
            AnswerQuotaOperator operator = item.has("operator")
                    ? AnswerQuotaOperator.valueOf(item.path("operator").asText()) : null;
            items.add(new AnswerQuota(QuestionType.valueOf(item.path("answerType").asText()), value, operator, formats));
        });
        return items;
    }
}
