package vn.unicom.thi360.exam.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * One answer-type quota of a subject. {@code operator} defaults to {@code EXACT} and {@code answerFormats} to the empty
 * set (every format); neither is written in those cases, so the JSON of a list without the new keys stays byte for
 * byte (plan B1).
 */
public record AnswerQuota(
        QuestionType answerType,
        BigDecimal value,
        @JsonInclude(value = JsonInclude.Include.CUSTOM, valueFilter = ExactOperator.class)
        AnswerQuotaOperator operator,
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        Set<AnswerFormat> answerFormats) {
    public AnswerQuota {
        operator = operator == null ? AnswerQuotaOperator.EXACT : operator;
        answerFormats = answerFormats == null || answerFormats.isEmpty() ? Set.of()
                : Collections.unmodifiableSet(EnumSet.copyOf(answerFormats));
    }

    public AnswerQuota(QuestionType answerType, BigDecimal value) {
        this(answerType, value, null, null);
    }

    @JsonIgnore
    public boolean atLeast() {
        return operator == AnswerQuotaOperator.AT_LEAST;
    }

    /** Jackson value filter: {@code equals} true means "leave the property out". */
    static final class ExactOperator {
        @Override
        public boolean equals(Object value) {
            return value == null || value == AnswerQuotaOperator.EXACT;
        }

        @Override
        public int hashCode() {
            return 0;
        }
    }
}
