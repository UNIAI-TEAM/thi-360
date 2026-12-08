package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.correction.PublishedScoringRule;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.grading.GradingPolicy;
import vn.unicom.thi360.attempt.domain.grading.ItemGrader;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.ConflictException;

class PublishedScoringRuleTest {
    private final ObjectMapper json = new ObjectMapper();
    private static final String ISSUED = """
            {"body":{"options":[{"id":"a","text":"original","correct":true},{"id":"b","correct":false}]}}
            """;

    @Test
    void previewUsesIssuedAnswerAndPinnedRuleWithoutChangingTheIssuedQuestion() throws Exception {
        var original = json.readTree(ISSUED);
        var corrected = json.readTree("""
                {"body":{"options":[{"id":"a","text":"original","correct":false},{"id":"b","correct":true}]}}
                """);
        var body = PublishedScoringRule.apply(QuestionType.SINGLE_CHOICE, original, corrected);
        var actualAnswer = new AnswerValue.SingleChoice("b");
        assertThat(ItemGrader.grade(QuestionType.SINGLE_CHOICE, original, actualAnswer, BigDecimal.ONE,
                GradingPolicy.standard()).earnedPoints()).isZero();
        assertThat(ItemGrader.grade(QuestionType.SINGLE_CHOICE, body, actualAnswer, BigDecimal.ONE,
                GradingPolicy.standard()).earnedPoints()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(original).isEqualTo(json.readTree(ISSUED));
    }

    @Test
    void changedIssuedTextOrOptionIdentityIsNotAKeyCorrection() throws Exception {
        var issued = json.readTree(ISSUED);
        for (var modified : new String[]{ISSUED.replace("original", "different"), ISSUED.replace("\"a\"", "\"new\"")}) {
            var proposal = json.readTree(modified);
            assertThatThrownBy(() -> PublishedScoringRule.apply(QuestionType.SINGLE_CHOICE, issued, proposal))
                    .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getCode()).isEqualTo("CORRECTION_RULE_MISMATCH"));
        }
    }
}
