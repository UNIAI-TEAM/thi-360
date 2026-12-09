package vn.unicom.thi360.attempt.analysis.domain;

import java.util.Map;

public record AnalysisNotice(Code code, Map<String, Object> params) {

    public enum Code {
        NO_SCORED_ATTEMPTS,
        PARTIAL_SUBJECTS_PRACTICED,
        NOT_ENOUGH_DATA,
        NO_HIGHLIGHT_NEEDS_WORK
    }

    public AnalysisNotice {
        params = params == null ? Map.of() : Map.copyOf(params);
    }
}
