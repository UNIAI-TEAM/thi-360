package vn.unicom.thi360.attempt.analysis.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.attempt.analysis.domain.FocusList.TargetKind;
import vn.unicom.thi360.attempt.analysis.domain.PracticeAnalysisEngine.PracticeStatus;
import vn.unicom.thi360.attempt.analysis.domain.PracticeAnalysisEngine.SubjectRow;
import vn.unicom.thi360.attempt.analysis.domain.PracticeAnalysisEngine.TopicRow;

public final class PreliminarySelection {

    public static final int MIN_SAMPLE_QUESTIONS = 3;
    public static final int MAX_LOWER_TARGETS = 3;
    public static final int MAX_HIGHER_TARGETS = 2;
    public static final int MAX_MISSING_TOPICS = 10;

    public enum Mode {
        STANDARD,
        PRELIMINARY
    }

    public enum Group {
        LOWER,
        HIGHER
    }

    public record Target(
            TargetKind kind,
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            Group group,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int sampleCorrectCount,
            int samplePartialCount,
            int sampleWrongCount,
            List<LabelSample.SampleItem> sampleItems) {
        public Target {
            Objects.requireNonNull(kind, "kind must not be null");
            Objects.requireNonNull(group, "group must not be null");
            sampleItems = sampleItems == null ? List.of() : List.copyOf(sampleItems);
        }

        public UUID targetId() {
            return kind == TargetKind.TOPIC && topicItemId != null ? topicItemId : subjectItemId;
        }
    }

    public record MissingUnit(
            TargetKind kind,
            UUID targetId,
            String code,
            String nameVi,
            String nameEn,
            PracticeStatus practiceStatus,
            Label.NotEnough notEnough) {
        public MissingUnit {
            Objects.requireNonNull(kind, "kind must not be null");
            Objects.requireNonNull(targetId, "targetId must not be null");
            Objects.requireNonNull(practiceStatus, "practiceStatus must not be null");
        }
    }

    public record Result(
            Mode mode,
            List<Target> targets,
            List<MissingUnit> missingUnits) {
        public Result {
            Objects.requireNonNull(mode, "mode must not be null");
            targets = targets == null ? List.of() : List.copyOf(targets);
            missingUnits = missingUnits == null ? List.of() : List.copyOf(missingUnits);
        }
    }

    private static final Comparator<Target> LOWER_ORDER = (a, b) -> {
        int rateCmp = Long.compare(
                (long) a.sampleCorrectCount() * (long) b.sampleQuestionCount(),
                (long) b.sampleCorrectCount() * (long) a.sampleQuestionCount());
        if (rateCmp != 0) {
            return rateCmp;
        }
        int sampleCmp = Integer.compare(b.sampleQuestionCount(), a.sampleQuestionCount());
        if (sampleCmp != 0) {
            return sampleCmp;
        }
        return a.targetId().compareTo(b.targetId());
    };

    private static final Comparator<Target> HIGHER_ORDER = (a, b) -> {
        int rateCmp = Long.compare(
                (long) b.sampleCorrectCount() * (long) a.sampleQuestionCount(),
                (long) a.sampleCorrectCount() * (long) b.sampleQuestionCount());
        if (rateCmp != 0) {
            return rateCmp;
        }
        int sampleCmp = Integer.compare(b.sampleQuestionCount(), a.sampleQuestionCount());
        if (sampleCmp != 0) {
            return sampleCmp;
        }
        return a.targetId().compareTo(b.targetId());
    };

    private PreliminarySelection() {}

    public static boolean isLowerGroup(int correctCount, int sampleQuestionCount) {
        return (long) correctCount * 10L < 7L * (long) sampleQuestionCount;
    }

    public static Result selectWholeExam(
            int overallAttemptCount,
            List<SubjectRow> subjectRows,
            Map<UUID, List<LabelSample.SampleItem>> subjectBasisById,
            FocusList.Result focusResult) {
        if (overallAttemptCount <= 0) {
            return new Result(Mode.STANDARD, List.of(), List.of());
        }
        List<SubjectRow> rows = subjectRows == null ? List.of() : subjectRows;
        boolean anySubjectEligible = rows.stream().anyMatch(r -> r.label().isEligible());
        Mode mode = anySubjectEligible ? Mode.STANDARD : Mode.PRELIMINARY;

        Set<UUID> excludedSubjectIds = new HashSet<>();
        if (focusResult != null) {
            for (FocusList.FocusItem fi : focusResult.focusItems()) {
                if (fi.kind() == TargetKind.SUBJECT) {
                    excludedSubjectIds.add(fi.subjectItemId());
                }
            }
            for (FocusList.StrengthItem si : focusResult.strengthItems()) {
                if (si.kind() == TargetKind.SUBJECT) {
                    excludedSubjectIds.add(si.subjectItemId());
                }
            }
        }

        List<Target> candidates = new ArrayList<>();
        for (SubjectRow row : rows) {
            if (!(row.label() instanceof Label.NotEnough)
                    || row.sampleQuestionCount() < MIN_SAMPLE_QUESTIONS
                    || excludedSubjectIds.contains(row.subjectItemId())) {
                continue;
            }
            Group group = isLowerGroup(row.sampleCorrectCount(), row.sampleQuestionCount())
                    ? Group.LOWER
                    : Group.HIGHER;
            List<LabelSample.SampleItem> basis = subjectBasisById == null
                    ? List.of()
                    : subjectBasisById.getOrDefault(row.subjectItemId(), List.of());
            candidates.add(new Target(
                    TargetKind.SUBJECT,
                    row.subjectItemId(),
                    row.subjectCode(),
                    row.subjectNameVi(),
                    row.subjectNameEn(),
                    null,
                    null,
                    null,
                    null,
                    group,
                    row.sampleQuestionCount(),
                    row.sampleAttemptCount(),
                    row.sampleCorrectCount(),
                    row.samplePartialCount(),
                    row.sampleWrongCount(),
                    basis));
        }

        List<Target> selectedTargets = rankAndCap(candidates);

        List<MissingUnit> missingUnits = List.of();
        if (mode == Mode.PRELIMINARY) {
            List<MissingUnit> practicedNotEnough = new ArrayList<>();
            List<MissingUnit> mandatoryUnpracticed = new ArrayList<>();
            for (SubjectRow row : rows) {
                if (row.label() instanceof Label.NotEnough ne) {
                    practicedNotEnough.add(new MissingUnit(
                            TargetKind.SUBJECT,
                            row.subjectItemId(),
                            row.subjectCode(),
                            row.subjectNameVi(),
                            row.subjectNameEn(),
                            PracticeStatus.NOT_ENOUGH_SAMPLE,
                            ne));
                } else if (row.mandatory() && row.practiceStatus() == PracticeStatus.UNPRACTICED) {
                    mandatoryUnpracticed.add(new MissingUnit(
                            TargetKind.SUBJECT,
                            row.subjectItemId(),
                            row.subjectCode(),
                            row.subjectNameVi(),
                            row.subjectNameEn(),
                            PracticeStatus.UNPRACTICED,
                            null));
                }
            }
            practicedNotEnough.sort(Comparator
                    .comparingInt((MissingUnit u) -> u.notEnough().missing().sampleQuestions()).reversed()
                    .thenComparing(MissingUnit::targetId));
            mandatoryUnpracticed.sort(Comparator
                    .comparing((MissingUnit u) -> u.code() == null ? "" : u.code())
                    .thenComparing(MissingUnit::targetId));
            List<MissingUnit> combined = new ArrayList<>(practicedNotEnough.size() + mandatoryUnpracticed.size());
            combined.addAll(practicedNotEnough);
            combined.addAll(mandatoryUnpracticed);
            missingUnits = List.copyOf(combined);
        }

        return new Result(mode, selectedTargets, missingUnits);
    }

    public static Result selectSingleSubject(
            int overallAttemptCount,
            SubjectRow subjectRow,
            List<TopicRow> topicRows,
            FocusList.Result focusResult) {
        if (overallAttemptCount <= 0 || subjectRow == null) {
            return new Result(Mode.STANDARD, List.of(), List.of());
        }
        Mode mode = (subjectRow.label() instanceof Label.NotEnough) ? Mode.PRELIMINARY : Mode.STANDARD;

        Set<UUID> excludedTopicIds = new HashSet<>();
        if (focusResult != null) {
            for (FocusList.FocusItem fi : focusResult.focusItems()) {
                if (fi.kind() == TargetKind.TOPIC && fi.topicItemId() != null) {
                    excludedTopicIds.add(fi.topicItemId());
                }
            }
            for (FocusList.StrengthItem si : focusResult.strengthItems()) {
                if (si.kind() == TargetKind.TOPIC && si.topicItemId() != null) {
                    excludedTopicIds.add(si.topicItemId());
                }
            }
        }

        List<TopicRow> rows = topicRows == null ? List.of() : topicRows;
        List<Target> candidates = new ArrayList<>();
        for (TopicRow row : rows) {
            if (!(row.label() instanceof Label.NotEnough)
                    || row.sampleQuestionCount() < MIN_SAMPLE_QUESTIONS
                    || excludedTopicIds.contains(row.topicItemId())) {
                continue;
            }
            Group group = isLowerGroup(row.sampleCorrectCount(), row.sampleQuestionCount())
                    ? Group.LOWER
                    : Group.HIGHER;
            candidates.add(new Target(
                    TargetKind.TOPIC,
                    subjectRow.subjectItemId(),
                    subjectRow.subjectCode(),
                    subjectRow.subjectNameVi(),
                    subjectRow.subjectNameEn(),
                    row.topicItemId(),
                    row.topicCode(),
                    row.topicNameVi(),
                    row.topicNameEn(),
                    group,
                    row.sampleQuestionCount(),
                    row.sampleAttemptCount(),
                    row.sampleCorrectCount(),
                    row.samplePartialCount(),
                    row.sampleWrongCount(),
                    row.basisItems()));
        }

        List<Target> selectedTargets = rankAndCap(candidates);

        List<MissingUnit> missingUnits = List.of();
        if (mode == Mode.PRELIMINARY) {
            List<MissingUnit> missingTopics = new ArrayList<>();
            for (TopicRow row : rows) {
                if (row.label() instanceof Label.NotEnough ne && row.sampleQuestionCount() > 0) {
                    missingTopics.add(new MissingUnit(
                            TargetKind.TOPIC,
                            row.topicItemId(),
                            row.topicCode(),
                            row.topicNameVi(),
                            row.topicNameEn(),
                            PracticeStatus.NOT_ENOUGH_SAMPLE,
                            ne));
                }
            }
            missingTopics.sort(Comparator
                    .comparingInt((MissingUnit u) -> u.notEnough().missing().sampleQuestions()).reversed()
                    .thenComparing(MissingUnit::targetId));
            missingUnits = missingTopics.size() > MAX_MISSING_TOPICS
                    ? List.copyOf(missingTopics.subList(0, MAX_MISSING_TOPICS))
                    : List.copyOf(missingTopics);
        }

        return new Result(mode, selectedTargets, missingUnits);
    }

    private static List<Target> rankAndCap(List<Target> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<Target> lower = new ArrayList<>();
        List<Target> higher = new ArrayList<>();
        for (Target t : candidates) {
            if (t.group() == Group.LOWER) {
                lower.add(t);
            } else {
                higher.add(t);
            }
        }
        lower.sort(LOWER_ORDER);
        higher.sort(HIGHER_ORDER);

        int lowerTake = Math.min(MAX_LOWER_TARGETS, lower.size());
        int higherTake = Math.min(MAX_HIGHER_TARGETS, higher.size());
        List<Target> merged = new ArrayList<>(lowerTake + higherTake);
        for (int i = 0; i < lowerTake; i++) {
            merged.add(lower.get(i));
        }
        for (int i = 0; i < higherTake; i++) {
            merged.add(higher.get(i));
        }
        return List.copyOf(merged);
    }
}
