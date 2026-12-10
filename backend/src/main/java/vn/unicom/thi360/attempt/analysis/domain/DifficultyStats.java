package vn.unicom.thi360.attempt.analysis.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup.LevelRef;

public final class DifficultyStats {

    public static final String UNASSIGNED_CODE = "UNASSIGNED";
    public static final String UNASSIGNED_NAME_VI = "Chưa gán mức độ";
    public static final String UNASSIGNED_NAME_EN = "Unassigned";

    public static final List<String> COGNITIVE_ORDER = List.of("NB", "TH", "VD", "VDC");
    private static final List<String> DISPLAY_ORDER = List.of("NB", "TH", "VD", "VDC", UNASSIGNED_CODE);

    public record Row(
            String levelCode,
            UUID levelItemId,
            String nameVi,
            String nameEn,
            int sampleQuestions,
            int correct,
            double rate,
            LevelView level) {}

    private DifficultyStats() {}

    public static String normalizeLevelCode(LevelRef ref) {
        if (ref == null || ref.code() == null || ref.code().isBlank()) {
            return UNASSIGNED_CODE;
        }
        String norm = ref.code().trim().toUpperCase(Locale.ROOT);
        return COGNITIVE_ORDER.contains(norm) ? norm : UNASSIGNED_CODE;
    }

    public static List<Row> compute(
            List<LabelSample.SampleItem> subjectSample,
            Map<UUID, LevelRef> questionLevels) {
        if (subjectSample == null || subjectSample.isEmpty()) {
            return List.of();
        }
        Map<UUID, LevelRef> levels = questionLevels == null ? Map.of() : questionLevels;
        Map<String, Bucket> buckets = new HashMap<>(8);

        for (LabelSample.SampleItem item : subjectSample) {
            LevelRef ref = levels.get(item.answer().questionId());
            String code = normalizeLevelCode(ref);
            Bucket bucket = buckets.computeIfAbsent(code, ignored -> new Bucket());
            if (!UNASSIGNED_CODE.equals(code) && bucket.ref == null) {
                bucket.ref = ref;
            }
            bucket.total++;
            if (item.answer().outcome() == ItemOutcome.CORRECT) {
                bucket.correct++;
            }
        }

        List<Row> rows = new ArrayList<>(buckets.size());
        for (String code : DISPLAY_ORDER) {
            Bucket bucket = buckets.get(code);
            if (bucket == null || bucket.total == 0) {
                continue;
            }
            double rate = (double) bucket.correct / bucket.total;
            LevelView level = ExamLevelCalculator.levelView(
                    bucket.total >= LabelRules.DIFFICULTY_MIN_QUESTIONS, bucket.correct, bucket.total);
            if (UNASSIGNED_CODE.equals(code)) {
                rows.add(new Row(
                        UNASSIGNED_CODE,
                        null,
                        UNASSIGNED_NAME_VI,
                        UNASSIGNED_NAME_EN,
                        bucket.total,
                        bucket.correct,
                        rate,
                        level));
            } else {
                LevelRef ref = bucket.ref;
                rows.add(new Row(
                        code,
                        ref.itemId(),
                        ref.nameVi(),
                        ref.nameEn(),
                        bucket.total,
                        bucket.correct,
                        rate,
                        level));
            }
        }
        return List.copyOf(rows);
    }

    private static final class Bucket {
        LevelRef ref;
        int total;
        int correct;
    }
}
