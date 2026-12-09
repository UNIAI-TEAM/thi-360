package vn.unicom.thi360.attempt.analysis.domain;

import java.util.Objects;
import java.util.UUID;

public record AnalysisScope(String examKindCode, UUID subjectItemId, AnalysisRange range) {
    public AnalysisScope {
        Objects.requireNonNull(range, "range must not be null");
    }

    public boolean isWholeExam() {
        return subjectItemId == null;
    }
}
