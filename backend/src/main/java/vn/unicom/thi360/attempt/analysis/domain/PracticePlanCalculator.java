package vn.unicom.thi360.attempt.analysis.domain;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup.LevelRef;

public final class PracticePlanCalculator {

    public static final String KIND_PRACTICE = "PRACTICE";
    public static final String KIND_FILL_GAP = "FILL_GAP";

    public static final int DEFAULT_PRACTICE_QUESTIONS = 10;
    public static final int MIN_LEVEL_SAMPLE_QUESTIONS = 3;
    public static final int MAX_PRACTICE_QUESTION_TYPES = 2;

    private static final Comparator<QuestionTypeStats.Row> NEEDS_WORK_TYPE_ORDER = Comparator
            .comparingDouble((QuestionTypeStats.Row row) -> ((Label.NeedsWork) row.label()).wilsonUpper())
            .thenComparing(Comparator.comparingInt(QuestionTypeStats.Row::sampleQuestions).reversed())
            .thenComparingInt(row -> QuestionTypeStats.tieBreakRank(row.questionType()));

    private PracticePlanCalculator() {}

    public static PracticePlan forFocusItem(
            List<LabelSample.SampleItem> targetSample,
            Map<UUID, LevelRef> questionLevels,
            List<QuestionTypeStats.Row> subjectQuestionTypeStats) {
        String levelCode = suggestLevelCode(targetSample, questionLevels);
        List<String> questionTypes = suggestQuestionTypes(subjectQuestionTypeStats);
        return new PracticePlan(
                KIND_PRACTICE,
                DEFAULT_PRACTICE_QUESTIONS,
                levelCode,
                questionTypes,
                null,
                null,
                null,
                false);
    }

    public static PracticePlan forLabel(Label label) {
        if (!(label instanceof Label.NotEnough notEnough)) {
            return null;
        }
        Label.MissingReason m = notEnough.missing();
        int missingQuestions = m.missingQuestions();
        int missingAttempts = m.missingAttempts();
        if (missingQuestions > 0 || missingAttempts > 0) {
            return new PracticePlan(
                    KIND_FILL_GAP,
                    null,
                    null,
                    null,
                    missingQuestions > 0 ? missingQuestions : null,
                    missingAttempts > 0 ? missingAttempts : null,
                    null,
                    false);
        }
        if (m.coverageUnknown()) {
            return new PracticePlan(KIND_FILL_GAP, null, null, null, null, null, null, true);
        }
        List<MissingStrandRef> missingStrands = m.missingStrands().stream()
                .filter(s -> s.missingCount() > 0)
                .map(s -> new MissingStrandRef(s.strandKey(), s.name(), s.missingCount()))
                .toList();
        if (!missingStrands.isEmpty()) {
            return new PracticePlan(KIND_FILL_GAP, null, null, null, null, null, missingStrands, false);
        }
        return null;
    }

    private static String suggestLevelCode(
            List<LabelSample.SampleItem> targetSample,
            Map<UUID, LevelRef> questionLevels) {
        if (targetSample == null || targetSample.isEmpty() || questionLevels == null || questionLevels.isEmpty()) {
            return null;
        }
        int levelCount = DifficultyStats.COGNITIVE_ORDER.size();
        int[] totals = new int[levelCount];
        int[] corrects = new int[levelCount];
        for (LabelSample.SampleItem item : targetSample) {
            String code = DifficultyStats.normalizeLevelCode(questionLevels.get(item.answer().questionId()));
            int idx = DifficultyStats.COGNITIVE_ORDER.indexOf(code);
            if (idx < 0) {
                continue;
            }
            totals[idx]++;
            if (item.answer().outcome() == ItemOutcome.CORRECT) {
                corrects[idx]++;
            }
        }

        int highestPassingIdx = -1;
        for (int i = 0; i < levelCount; i++) {
            if (totals[i] < MIN_LEVEL_SAMPLE_QUESTIONS) {
                continue;
            }
            if ((long) corrects[i] * 100L < 65L * totals[i]) {
                return DifficultyStats.COGNITIVE_ORDER.get(i);
            }
            highestPassingIdx = i;
        }
        if (highestPassingIdx < 0) {
            return null;
        }
        int nextIdx = Math.min(highestPassingIdx + 1, levelCount - 1);
        return DifficultyStats.COGNITIVE_ORDER.get(nextIdx);
    }

    private static List<String> suggestQuestionTypes(List<QuestionTypeStats.Row> subjectQuestionTypeStats) {
        if (subjectQuestionTypeStats == null || subjectQuestionTypeStats.isEmpty()) {
            return null;
        }
        List<String> types = subjectQuestionTypeStats.stream()
                .filter(row -> row.label() instanceof Label.NeedsWork)
                .sorted(NEEDS_WORK_TYPE_ORDER)
                .limit(MAX_PRACTICE_QUESTION_TYPES)
                .map(row -> row.questionType().name())
                .toList();
        return types.isEmpty() ? null : types;
    }
}
