package vn.unicom.thi360.exam.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.util.List;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * One row of a subject. {@code questionPercent} is the share of the subject target taken by a single-question row
 * (spec R-3, exclusive with {@code questionCount}); {@code setCountRange} and {@code setSizeRange} declare a ranged set
 * whose total is {@code questionCount} (exclusive with the {@code setCount} x {@code setSize} pair).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties("shuffle")
public record QuestionBlock(
        String id,
        String name,
        QuestionType questionType,
        Integer questionCount,
        Integer setCount,
        Integer setSize,
        KnowledgeScope knowledgeScope,
        BlockMatrix matrix,
        QuestionType childAnswerType,
        String templateGroupCode,
        Boolean answerTypeLocked,
        BigDecimal requiredPointsPerQuestion,
        List<String> tagCodes,
        BlockExpectedScoring expectedScoring,
        Boolean shuffleUnits,
        Boolean shuffleEditable,
        List<BlockSlot> slots,
        List<ChildCondition> childConditions,
        ItemShape itemShape,
        List<String> answerFormats,
        Boolean omitted,
        List<TopicQuota> topicQuotas,
        PositionRange positionRange,
        BigDecimal questionPercent,
        CountRange setCountRange,
        CountRange setSizeRange,
        Boolean positionRow,
        String topicLabel) {
    public QuestionBlock {
        shuffleUnits = shuffleUnits == null ? true : shuffleUnits;
        shuffleEditable = shuffleEditable == null ? false : shuffleEditable;
        omitted = omitted == null ? false : omitted;
        tagCodes = tagCodes == null ? List.of() : List.copyOf(tagCodes);
        slots = slots == null ? List.of() : List.copyOf(slots);
        childConditions = childConditions == null ? List.of() : List.copyOf(childConditions);
        answerFormats = answerFormats == null ? List.of() : List.copyOf(answerFormats);
        topicQuotas = topicQuotas == null ? List.of() : List.copyOf(topicQuotas);
        positionRow = Boolean.TRUE.equals(positionRow) ? Boolean.TRUE : null;
    }

    public QuestionBlock(String id, String name, QuestionType questionType, Integer questionCount, Integer setCount,
            Integer setSize, KnowledgeScope knowledgeScope, BlockMatrix matrix, QuestionType childAnswerType,
            String templateGroupCode, Boolean answerTypeLocked, BigDecimal requiredPointsPerQuestion,
            List<String> tagCodes, BlockExpectedScoring expectedScoring, Boolean shuffleUnits, Boolean shuffleEditable,
            List<BlockSlot> slots, List<ChildCondition> childConditions, ItemShape itemShape,
            List<String> answerFormats, Boolean omitted, List<TopicQuota> topicQuotas, PositionRange positionRange) {
        this(id, name, questionType, questionCount, setCount, setSize, knowledgeScope, matrix, childAnswerType,
                templateGroupCode, answerTypeLocked, requiredPointsPerQuestion, tagCodes, expectedScoring,
                shuffleUnits, shuffleEditable, slots, childConditions, itemShape, answerFormats, omitted, topicQuotas,
                positionRange, null, null, null, null, null);
    }
}
