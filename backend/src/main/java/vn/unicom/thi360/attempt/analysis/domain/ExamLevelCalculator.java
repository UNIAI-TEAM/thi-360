package vn.unicom.thi360.attempt.analysis.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.attempt.analysis.domain.PracticeAnalysisEngine.PracticeStatus;
import vn.unicom.thi360.attempt.analysis.domain.PracticeAnalysisEngine.SubjectRow;

public final class ExamLevelCalculator {

    public static final String NOT_ENOUGH_CODE = "NOT_ENOUGH";
    public static final String REASON_NOT_ENOUGH = "NOT_ENOUGH";
    public static final String REASON_NOT_PRACTICED = "NOT_PRACTICED";

    public static final LevelView NOT_ENOUGH_LEVEL = new LevelView(NOT_ENOUGH_CODE, null, null, null);

    public record MissingSubject(
            UUID subjectItemId,
            String code,
            String nameVi,
            String nameEn,
            String reason) {}

    public record ExamLevel(
            LevelView level,
            List<MissingSubject> missingSubjects) {
        public ExamLevel {
            missingSubjects = missingSubjects == null ? List.of() : List.copyOf(missingSubjects);
        }
    }

    private ExamLevelCalculator() {}

    public static LevelView levelView(boolean eligible, int correct, int total) {
        if (!eligible || total <= 0) {
            return NOT_ENOUGH_LEVEL;
        }
        CompetencyLevel level = CompetencyLevel.of(correct, total).orElseThrow();
        double rate = (double) correct / total;
        return new LevelView(level.name(), rate, Wilson.lower(correct, total), Wilson.upper(correct, total));
    }

    public static ExamLevel compute(List<SubjectRow> subjectRows) {
        if (subjectRows == null || subjectRows.isEmpty()) {
            return new ExamLevel(NOT_ENOUGH_LEVEL, List.of());
        }
        List<MissingSubject> missing = new ArrayList<>();
        int totalQuestions = 0;
        int totalCorrect = 0;
        int practicedSubjects = 0;
        for (SubjectRow row : subjectRows) {
            if (row.practiceStatus() == PracticeStatus.UNPRACTICED) {
                missing.add(new MissingSubject(
                        row.subjectItemId(),
                        row.subjectCode(),
                        row.subjectNameVi(),
                        row.subjectNameEn(),
                        REASON_NOT_PRACTICED));
                continue;
            }
            practicedSubjects++;
            totalQuestions += row.sampleQuestionCount();
            totalCorrect += row.sampleCorrectCount();
            if (row.level() == null || !row.level().isEvaluated()) {
                missing.add(new MissingSubject(
                        row.subjectItemId(),
                        row.subjectCode(),
                        row.subjectNameVi(),
                        row.subjectNameEn(),
                        REASON_NOT_ENOUGH));
            }
        }
        boolean eligible = missing.isEmpty() && practicedSubjects > 0 && totalQuestions > 0;
        return new ExamLevel(levelView(eligible, totalCorrect, totalQuestions), missing);
    }
}
