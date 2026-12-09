package vn.unicom.thi360.attempt.analysis.suggestion;

import java.util.Comparator;
import java.util.List;
import vn.unicom.thi360.attempt.analysis.suggestion.PracticeSuggestion.Scope;
import vn.unicom.thi360.attempt.analysis.suggestion.PracticeSuggestion.Suggestions;

public final class PracticeSuggestionRanker {

    public static final int MAX_SUGGESTIONS = 3;

    private static final Comparator<PracticeSuggestion> ORDER = Comparator
            .comparingInt((PracticeSuggestion s) -> s.scope() == Scope.FULL ? 1 : 0)
            .thenComparingInt(PracticeSuggestion::attemptsTaken)
            .thenComparing(PracticeSuggestion::title, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(PracticeSuggestion::title)
            .thenComparing(PracticeSuggestion::examId);

    private PracticeSuggestionRanker() {}

    public static Suggestions rank(List<PracticeSuggestion> eligible, String examKindCode) {
        if (eligible == null || eligible.isEmpty()) {
            return new Suggestions.Storefront(examKindCode);
        }
        List<PracticeSuggestion> top = eligible.stream()
                .sorted(ORDER)
                .limit(MAX_SUGGESTIONS)
                .toList();
        return new Suggestions.Exams(top);
    }
}
