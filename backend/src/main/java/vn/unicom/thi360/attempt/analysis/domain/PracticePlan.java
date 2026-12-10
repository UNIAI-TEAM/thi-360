package vn.unicom.thi360.attempt.analysis.domain;

import java.util.List;

public record PracticePlan(
        String kind,
        Integer questionCount,
        String levelCode,
        List<String> questionTypes,
        Integer missingQuestions,
        Integer missingAttempts,
        List<MissingStrandRef> missingStrands,
        boolean coverageUnknown) {

    public PracticePlan {
        questionTypes = questionTypes == null ? null : List.copyOf(questionTypes);
        missingStrands = missingStrands == null ? null : List.copyOf(missingStrands);
    }
}
