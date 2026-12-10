package vn.unicom.thi360.attempt.analysis.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.questionbank.spi.QuestionType;

public final class QuestionTypeStats {

    public record Row(
            QuestionType questionType,
            int sampleQuestions,
            int sampleAttempts,
            int correct,
            int partial,
            int wrong,
            Double rate,
            LevelView level,
            Label label,
            int missingQuestions) {}

    private static final Comparator<Row> ROW_ORDER = Comparator
            .comparingInt(Row::sampleQuestions).reversed()
            .thenComparingInt(row -> tieBreakRank(row.questionType()));

    private QuestionTypeStats() {}

    /** Fixed tie-break order specified by R-15 (intentionally differs from QuestionType enum declaration order). */
    public static int tieBreakRank(QuestionType type) {
        return switch (type) {
            case SINGLE_CHOICE -> 0;
            case MULTIPLE_CHOICE -> 1;
            case TRUE_FALSE -> 2;
            case SHORT_ANSWER -> 3;
            case CLOZE -> 4;
            case MATCHING -> 5;
            case ESSAY -> 6;
            case QUESTION_SET -> 7;
        };
    }

    public static List<Row> compute(List<LabelSample.SampleItem> subjectSample) {
        if (subjectSample == null || subjectSample.isEmpty()) {
            return List.of();
        }
        Map<QuestionType, Counter> counters = new EnumMap<>(QuestionType.class);
        for (LabelSample.SampleItem item : subjectSample) {
            QuestionType type = item.answer().questionType();
            if (type == null || type == QuestionType.QUESTION_SET) {
                continue;
            }
            Counter c = counters.computeIfAbsent(type, ignored -> new Counter());
            c.total++;
            c.attemptIds.add(item.answer().attemptId());
            switch (item.answer().outcome()) {
                case CORRECT -> c.correct++;
                case PARTIAL -> c.partial++;
                case WRONG -> c.wrong++;
                case BLANK, PENDING_REVIEW -> {}
            }
        }
        List<Row> rows = new ArrayList<>(counters.size());
        for (Map.Entry<QuestionType, Counter> entry : counters.entrySet()) {
            QuestionType type = entry.getKey();
            Counter c = entry.getValue();
            boolean eligible = c.total >= LabelRules.QUESTION_TYPE_MIN_QUESTIONS
                    && c.attemptIds.size() >= LabelRules.QUESTION_TYPE_MIN_ATTEMPTS;
            if (eligible) {
                double rate = (double) c.correct / c.total;
                LevelView level = ExamLevelCalculator.levelView(true, c.correct, c.total);
                Label label = LabelRules.classifyWilson(c.total, c.correct, c.partial);
                rows.add(new Row(type, c.total, c.attemptIds.size(), c.correct, c.partial, c.wrong, rate, level, label, 0));
            } else {
                int missing = Math.max(0, LabelRules.QUESTION_TYPE_MIN_QUESTIONS - c.total);
                rows.add(new Row(
                        type,
                        c.total,
                        c.attemptIds.size(),
                        c.correct,
                        c.partial,
                        c.wrong,
                        null,
                        ExamLevelCalculator.NOT_ENOUGH_LEVEL,
                        null,
                        missing));
            }
        }
        rows.sort(ROW_ORDER);
        return List.copyOf(rows);
    }

    private static final class Counter {
        int total;
        int correct;
        int partial;
        int wrong;
        final Set<UUID> attemptIds = new HashSet<>();
    }
}
