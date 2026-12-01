package vn.unicom.thi360.attempt.domain.grading;

import java.util.Objects;
import java.util.Set;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Exam-kind grading policy governing item-level auto-grading nuances.
 *
 * @param wholeItemTypes types scored all-or-nothing, overriding the question's own partial scoring
 */
public record GradingPolicy(
        MultipleChoicePartialMode multipleChoicePartialMode, Set<QuestionType> wholeItemTypes) {

    public enum MultipleChoicePartialMode {
        /**
         * Awards {@code pointsMax * correctChosen / totalCorrect} when zero wrong options are
         * selected, and {@code 0} when any wrong option is selected (BE §8).
         */
        PROPORTIONAL,

        /**
         * H-SCA policy (BS §17.5, D17 / Q-32): awards {@code pointsMax * 1/2} when at least one
         * correct option is selected, fewer than all correct options are selected, and zero wrong
         * options are selected; {@code 0} if any wrong option is selected; full credit if all
         * correct options are selected.
         */
        HALF_CREDIT
    }

    public GradingPolicy {
        Objects.requireNonNull(multipleChoicePartialMode, "multipleChoicePartialMode must not be null");
        wholeItemTypes = Set.copyOf(wholeItemTypes);
    }

    public static GradingPolicy standard() {
        return new GradingPolicy(MultipleChoicePartialMode.PROPORTIONAL, Set.of());
    }

    public static GradingPolicy halfCredit() {
        return new GradingPolicy(MultipleChoicePartialMode.HALF_CREDIT, Set.of());
    }

    public static GradingPolicy wholeItem() {
        return new GradingPolicy(
                MultipleChoicePartialMode.PROPORTIONAL,
                Set.of(QuestionType.TRUE_FALSE, QuestionType.MATCHING));
    }
}
