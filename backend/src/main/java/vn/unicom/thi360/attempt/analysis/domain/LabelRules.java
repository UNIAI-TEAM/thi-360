package vn.unicom.thi360.attempt.analysis.domain;

import java.util.ArrayList;
import java.util.List;

public final class LabelRules {

    public static final int RULE_VERSION = 3;
    public static final int TOPIC_MIN_QUESTIONS = 25;
    public static final int TOPIC_MIN_ATTEMPTS = 2;
    public static final int SUBJECT_MIN_QUESTIONS = 45;
    public static final int SUBJECT_MIN_ATTEMPTS = 3;
    public static final int STRAND_MIN_QUESTIONS = 5;
    public static final double CHAPTER_STRAND_MIN_SHARE = 0.10;
    public static final int QUESTION_TYPE_MIN_QUESTIONS = 10;
    public static final int QUESTION_TYPE_MIN_ATTEMPTS = 1;
    public static final int DIFFICULTY_MIN_QUESTIONS = 10;
    public static final double STRENGTH_LOWER_THRESHOLD = 0.70;
    public static final double NEEDS_WORK_UPPER_THRESHOLD = 0.60;

    private LabelRules() {}

    public static boolean isSubjectLevelEligible(
            int attemptCountInScope, int sampleQuestions, int sampleAttempts) {
        return attemptCountInScope > 0
                && sampleQuestions >= SUBJECT_MIN_QUESTIONS
                && sampleAttempts >= SUBJECT_MIN_ATTEMPTS;
    }

    public static boolean meetsChapterStrandMinShare(int chapterCount, int sampleSize) {
        return sampleSize > 0 && (long) chapterCount * 10L >= (long) sampleSize;
    }

    public static Label evaluateTopic(
            int attemptCountInScope,
            int sampleQuestions,
            int sampleAttempts,
            int correctCount,
            int partialCount) {
        if (attemptCountInScope <= 0) {
            return new Label.NoData();
        }
        if (sampleQuestions < TOPIC_MIN_QUESTIONS || sampleAttempts < TOPIC_MIN_ATTEMPTS) {
            return new Label.NotEnough(new Label.MissingReason(
                    sampleQuestions, TOPIC_MIN_QUESTIONS, sampleAttempts, TOPIC_MIN_ATTEMPTS, List.of(), false));
        }
        return classifyWilson(sampleQuestions, correctCount, partialCount);
    }

    public static Label evaluateSubject(
            int attemptCountInScope,
            int sampleQuestions,
            int sampleAttempts,
            int correctCount,
            int partialCount,
            List<Strand> strands,
            boolean coverageUnknown) {
        if (attemptCountInScope <= 0) {
            return new Label.NoData();
        }
        List<Label.MissingStrand> missingStrands = new ArrayList<>();
        if (strands != null) {
            for (Strand strand : strands) {
                if (!strand.isCovered()) {
                    missingStrands.add(new Label.MissingStrand(
                            strand.strandKey(), strand.name(), strand.sampleCount(), strand.requiredCount()));
                }
            }
        }
        if (sampleQuestions < SUBJECT_MIN_QUESTIONS
                || sampleAttempts < SUBJECT_MIN_ATTEMPTS
                || coverageUnknown
                || !missingStrands.isEmpty()) {
            return new Label.NotEnough(new Label.MissingReason(
                    sampleQuestions,
                    SUBJECT_MIN_QUESTIONS,
                    sampleAttempts,
                    SUBJECT_MIN_ATTEMPTS,
                    missingStrands,
                    coverageUnknown));
        }
        return classifyWilson(sampleQuestions, correctCount, partialCount);
    }

    static Label classifyWilson(int sampleQuestions, int correctCount, int partialCount) {
        double lower = Wilson.lower(correctCount, sampleQuestions);
        double upper = Wilson.upper(correctCount + partialCount, sampleQuestions);
        if (lower >= STRENGTH_LOWER_THRESHOLD) {
            return new Label.Strength(lower, upper);
        }
        if (upper <= NEEDS_WORK_UPPER_THRESHOLD) {
            return new Label.NeedsWork(lower, upper);
        }
        return new Label.Neutral(lower, upper);
    }
}
