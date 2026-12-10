package vn.unicom.thi360.attempt.analysis.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup.LevelRef;
import vn.unicom.thi360.questionbank.spi.QuestionType;

public record AttemptEvaluation(
        LevelView level,
        double rate,
        int correct,
        int partial,
        int wrong,
        int blank,
        int pendingReview,
        List<QuestionTypeRow> questionTypeStats,
        List<DifficultyRow> difficultyStats) {

    private static final Comparator<QuestionTypeRow> QUESTION_TYPE_ORDER = Comparator
            .comparingInt(QuestionTypeRow::total).reversed()
            .thenComparingInt(row -> QuestionTypeStats.tieBreakRank(QuestionType.valueOf(row.questionType())));

    public AttemptEvaluation {
        questionTypeStats = questionTypeStats == null ? List.of() : List.copyOf(questionTypeStats);
        difficultyStats = difficultyStats == null ? List.of() : List.copyOf(difficultyStats);
    }

    public record QuestionTypeRow(
            String questionType,
            int total,
            int correct,
            int partial,
            int wrong,
            int blank,
            double rate,
            LevelView level) {}

    public record DifficultyRow(
            String levelCode,
            UUID levelItemId,
            String nameVi,
            String nameEn,
            int total,
            int correct,
            int partial,
            int wrong,
            int blank,
            double rate,
            LevelView level) {}

    public record EvaluationItem(
            String questionType,
            String outcome,
            String levelCode,
            UUID levelItemId,
            String levelNameVi,
            String levelNameEn) {}

    public static AttemptEvaluation compute(List<EvaluationItem> items) {
        if (items == null || items.isEmpty()) {
            return null;
        }

        OutcomeCounters overall = new OutcomeCounters();
        int pendingReview = 0;
        Map<QuestionType, OutcomeCounters> byType = new EnumMap<>(QuestionType.class);
        Map<String, DifficultyBucket> byDifficulty = new HashMap<>(8);

        for (EvaluationItem item : items) {
            if (item == null) {
                continue;
            }
            QuestionType questionType = parseQuestionType(item.questionType());
            if (questionType == QuestionType.QUESTION_SET) {
                continue;
            }
            ItemOutcome outcome = parseOutcome(item.outcome());
            if (outcome == null) {
                continue;
            }
            if (outcome == ItemOutcome.PENDING_REVIEW) {
                pendingReview++;
                continue;
            }

            overall.record(outcome);
            if (questionType != null) {
                byType.computeIfAbsent(questionType, ignored -> new OutcomeCounters()).record(outcome);
            }

            LevelRef ref = new LevelRef(
                    item.levelItemId(), item.levelCode(), item.levelNameVi(), item.levelNameEn());
            String normalizedCode = DifficultyStats.normalizeLevelCode(ref);
            DifficultyBucket bucket = byDifficulty.computeIfAbsent(normalizedCode, ignored -> new DifficultyBucket());
            if (!DifficultyStats.UNASSIGNED_CODE.equals(normalizedCode)) {
                bucket.captureMetadata(ref);
            }
            bucket.counters.record(outcome);
        }

        int gradedTotal = overall.total();
        if (gradedTotal == 0) {
            return null;
        }

        double overallRate = (double) overall.correct / gradedTotal;
        LevelView overallLevel = plainLevelView(true, overall.correct, gradedTotal, overallRate);

        List<QuestionTypeRow> typeRows = new ArrayList<>(byType.size());
        for (Map.Entry<QuestionType, OutcomeCounters> entry : byType.entrySet()) {
            OutcomeCounters c = entry.getValue();
            int total = c.total();
            if (total == 0) {
                continue;
            }
            double rowRate = (double) c.correct / total;
            LevelView rowLevel = plainLevelView(
                    total >= LabelRules.QUESTION_TYPE_MIN_QUESTIONS, c.correct, total, rowRate);
            typeRows.add(new QuestionTypeRow(
                    entry.getKey().name(),
                    total,
                    c.correct,
                    c.partial,
                    c.wrong,
                    c.blank,
                    rowRate,
                    rowLevel));
        }
        typeRows.sort(QUESTION_TYPE_ORDER);

        List<DifficultyRow> difficultyRows = new ArrayList<>(byDifficulty.size());
        for (String code : DifficultyStats.COGNITIVE_ORDER) {
            addDifficultyRow(difficultyRows, code, byDifficulty.get(code));
        }
        addDifficultyRow(difficultyRows, DifficultyStats.UNASSIGNED_CODE, byDifficulty.get(DifficultyStats.UNASSIGNED_CODE));

        return new AttemptEvaluation(
                overallLevel,
                overallRate,
                overall.correct,
                overall.partial,
                overall.wrong,
                overall.blank,
                pendingReview,
                typeRows,
                difficultyRows);
    }

    private static void addDifficultyRow(
            List<DifficultyRow> target, String code, DifficultyBucket bucket) {
        if (bucket == null || bucket.counters.total() == 0) {
            return;
        }
        OutcomeCounters c = bucket.counters;
        int total = c.total();
        double rowRate = (double) c.correct / total;
        LevelView rowLevel = plainLevelView(
                total >= LabelRules.DIFFICULTY_MIN_QUESTIONS, c.correct, total, rowRate);
        if (DifficultyStats.UNASSIGNED_CODE.equals(code)) {
            target.add(new DifficultyRow(
                    DifficultyStats.UNASSIGNED_CODE,
                    null,
                    DifficultyStats.UNASSIGNED_NAME_VI,
                    DifficultyStats.UNASSIGNED_NAME_EN,
                    total,
                    c.correct,
                    c.partial,
                    c.wrong,
                    c.blank,
                    rowRate,
                    rowLevel));
            return;
        }
        String nameVi = bucket.nameVi != null ? bucket.nameVi : code;
        String nameEn = bucket.nameEn != null ? bucket.nameEn : nameVi;
        target.add(new DifficultyRow(
                code,
                bucket.levelItemId,
                nameVi,
                nameEn,
                total,
                c.correct,
                c.partial,
                c.wrong,
                c.blank,
                rowRate,
                rowLevel));
    }

    private static LevelView plainLevelView(boolean eligible, int correct, int total, double rate) {
        if (!eligible || total <= 0) {
            return ExamLevelCalculator.NOT_ENOUGH_LEVEL;
        }
        CompetencyLevel level = CompetencyLevel.of(correct, total).orElseThrow();
        return new LevelView(level.name(), rate, null, null);
    }

    private static QuestionType parseQuestionType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return QuestionType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }

    private static ItemOutcome parseOutcome(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return ItemOutcome.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }

    private static final class OutcomeCounters {
        int correct;
        int partial;
        int wrong;
        int blank;

        void record(ItemOutcome outcome) {
            switch (outcome) {
                case CORRECT -> correct++;
                case PARTIAL -> partial++;
                case WRONG -> wrong++;
                case BLANK -> blank++;
                case PENDING_REVIEW -> {}
            }
        }

        int total() {
            return correct + partial + wrong + blank;
        }
    }

    private static final class DifficultyBucket {
        UUID levelItemId;
        String nameVi;
        String nameEn;
        final OutcomeCounters counters = new OutcomeCounters();

        void captureMetadata(LevelRef ref) {
            if (levelItemId == null && ref.itemId() != null) {
                levelItemId = ref.itemId();
            }
            if (nameVi == null && ref.nameVi() != null && !ref.nameVi().isBlank()) {
                nameVi = ref.nameVi();
            }
            if (nameEn == null && ref.nameEn() != null && !ref.nameEn().isBlank()) {
                nameEn = ref.nameEn();
            }
        }
    }
}
