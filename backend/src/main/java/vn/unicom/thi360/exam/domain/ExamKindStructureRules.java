package vn.unicom.thi360.exam.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Structure rules of one exam kind (column {@code exam.exam_kind_profile.structure_rules}, plan B1 P-3). A kind without
 * them ({@code null}) keeps the default rules: 30 groups per part, every question type, no limit of its own. The topic
 * quota limit stays the {@code maxTopicQuotas} setting for every kind; {@code topicMatrixMaxRows} bounds
 * {@code topicMatrix} only. Grading never reads these rules.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ExamKindStructureRules(
        Integer maxBlocksPerPart,
        Integer topicMatrixMaxRows,
        Integer pointsPerQuestion,
        List<QuestionType> answerTypes,
        Map<QuestionType, UnitShape> unitShapes,
        boolean childDifficultyFullCoverage,
        boolean rowDifficultyGateOnSave,
        List<String> positionRowSubjects,
        List<String> rowPercentSubjects,
        boolean mapidUnresolvedAllowed,
        Map<String, SectionRules> sections) {
    public ExamKindStructureRules {
        answerTypes = answerTypes == null ? List.of() : List.copyOf(answerTypes);
        unitShapes = unitShapes == null ? Map.of() : Map.copyOf(unitShapes);
        positionRowSubjects = positionRowSubjects == null ? List.of() : List.copyOf(positionRowSubjects);
        rowPercentSubjects = rowPercentSubjects == null ? List.of() : List.copyOf(rowPercentSubjects);
        sections = sections == null ? Map.of() : Map.copyOf(sections);
    }

    /** Allowed shapes of a numbered unit of one answer type: option counts, statement counts. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UnitShape(List<Integer> options, List<Integer> statements) {
    }

    /**
     * Limits of one subject: {@code sets} and {@code setSize} are {@code [min, max]} over the whole subject,
     * {@code lockedCount} the question count by scope where the count field is locked.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SectionRules(List<Integer> sets, List<Integer> setSize, Integer numericAnswerMin,
            Map<String, Integer> lockedCount) {
    }
}
