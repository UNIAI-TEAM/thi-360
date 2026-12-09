package vn.unicom.thi360.attempt.analysis.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class FocusList {

    public static final int MAX_FOCUS_ITEMS = 3;

    public enum TargetKind {
        SUBJECT,
        TOPIC
    }

    public record EvaluatedTopic(
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            Label label,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int sampleCorrectCount,
            int samplePartialCount,
            int sampleWrongCount,
            List<LabelSample.SampleItem> sampleItems) {}

    public record EvaluatedSubject(
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            Label label,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int sampleCorrectCount,
            int samplePartialCount,
            int sampleWrongCount,
            List<LabelSample.SampleItem> sampleItems,
            List<EvaluatedTopic> topics) {}

    public record FocusItem(
            TargetKind kind,
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            Label.Code subjectLabelCode,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            Label.NeedsWork label,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int sampleCorrectCount,
            int samplePartialCount,
            int sampleWrongCount,
            List<LabelSample.SampleItem> sampleItems) {}

    public record StrengthItem(
            TargetKind kind,
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            Label.Strength label,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int sampleCorrectCount) {}

    public record Result(
            boolean crossSubjectPriorityEnabled,
            List<FocusItem> focusItems,
            List<StrengthItem> strengthItems) {
        public Result {
            focusItems = List.copyOf(focusItems);
            strengthItems = List.copyOf(strengthItems);
        }
    }

    private static final Comparator<FocusItem> FOCUS_ORDER = Comparator
            .comparingDouble((FocusItem item) -> item.label().wilsonUpper())
            .thenComparing(Comparator.comparingInt(FocusItem::sampleQuestionCount).reversed())
            .thenComparing(FocusItem::subjectItemId)
            .thenComparing(FocusItem::topicItemId, Comparator.nullsFirst(Comparator.naturalOrder()));

    private static final Comparator<StrengthItem> STRENGTH_ORDER = Comparator
            .comparingDouble((StrengthItem item) -> item.label().wilsonLower()).reversed()
            .thenComparing(Comparator.comparingInt(StrengthItem::sampleQuestionCount).reversed())
            .thenComparing(StrengthItem::subjectItemId)
            .thenComparing(StrengthItem::topicItemId, Comparator.nullsFirst(Comparator.naturalOrder()));

    private FocusList() {}

    public static Result buildWholeExam(List<EvaluatedSubject> subjects) {
        List<EvaluatedSubject> eligible = subjects.stream()
                .filter(s -> s.label().isEligible())
                .toList();
        boolean crossSubjectEnabled = eligible.size() >= 2;

        List<FocusItem> focusCandidates = new ArrayList<>();
        if (eligible.size() == 1) {
            collectWholeExamFocusFromSubject(eligible.getFirst(), focusCandidates);
        } else if (eligible.size() >= 2) {
            for (EvaluatedSubject subject : subjects) {
                collectWholeExamFocusFromSubject(subject, focusCandidates);
            }
        }
        focusCandidates.sort(FOCUS_ORDER);
        List<FocusItem> focus = focusCandidates.size() > MAX_FOCUS_ITEMS
                ? focusCandidates.subList(0, MAX_FOCUS_ITEMS)
                : focusCandidates;

        List<StrengthItem> strengths = new ArrayList<>();
        for (EvaluatedSubject subject : subjects) {
            if (subject.label() instanceof Label.Strength strong) {
                strengths.add(new StrengthItem(
                        TargetKind.SUBJECT,
                        subject.subjectItemId(),
                        subject.subjectCode(),
                        subject.subjectNameVi(),
                        subject.subjectNameEn(),
                        null,
                        null,
                        null,
                        null,
                        strong,
                        subject.sampleQuestionCount(),
                        subject.sampleAttemptCount(),
                        subject.sampleCorrectCount()));
            } else {
                for (EvaluatedTopic topic : subject.topics()) {
                    if (topic.label() instanceof Label.Strength strong) {
                        strengths.add(toTopicStrength(topic, strong));
                    }
                }
            }
        }
        strengths.sort(STRENGTH_ORDER);

        return new Result(crossSubjectEnabled, focus, strengths);
    }

    public static Result buildSingleSubject(EvaluatedSubject subject) {
        Objects.requireNonNull(subject, "subject must not be null");
        List<FocusItem> focusCandidates = new ArrayList<>();
        for (EvaluatedTopic topic : subject.topics()) {
            if (topic.label() instanceof Label.NeedsWork nw) {
                focusCandidates.add(toTopicFocus(subject.label().code(), topic, nw));
            }
        }
        focusCandidates.sort(FOCUS_ORDER);
        List<FocusItem> focus;
        if (!focusCandidates.isEmpty()) {
            focus = focusCandidates.size() > MAX_FOCUS_ITEMS
                    ? focusCandidates.subList(0, MAX_FOCUS_ITEMS)
                    : focusCandidates;
        } else if (subject.label() instanceof Label.NeedsWork nw) {
            focus = List.of(toSubjectFocus(subject, nw));
        } else {
            focus = List.of();
        }

        List<StrengthItem> strengths = new ArrayList<>();
        for (EvaluatedTopic topic : subject.topics()) {
            if (topic.label() instanceof Label.Strength strong) {
                strengths.add(toTopicStrength(topic, strong));
            }
        }
        strengths.sort(STRENGTH_ORDER);

        return new Result(false, focus, strengths);
    }

    private static void collectWholeExamFocusFromSubject(EvaluatedSubject subject, List<FocusItem> sink) {
        if (subject.label() instanceof Label.NeedsWork nw) {
            sink.add(toSubjectFocus(subject, nw));
            return;
        }
        for (EvaluatedTopic topic : subject.topics()) {
            if (topic.label() instanceof Label.NeedsWork nw) {
                sink.add(toTopicFocus(subject.label().code(), topic, nw));
            }
        }
    }

    private static FocusItem toSubjectFocus(EvaluatedSubject subject, Label.NeedsWork label) {
        return new FocusItem(
                TargetKind.SUBJECT,
                subject.subjectItemId(),
                subject.subjectCode(),
                subject.subjectNameVi(),
                subject.subjectNameEn(),
                subject.label().code(),
                null,
                null,
                null,
                null,
                label,
                subject.sampleQuestionCount(),
                subject.sampleAttemptCount(),
                subject.sampleCorrectCount(),
                subject.samplePartialCount(),
                subject.sampleWrongCount(),
                subject.sampleItems());
    }

    private static FocusItem toTopicFocus(
            Label.Code subjectLabelCode, EvaluatedTopic topic, Label.NeedsWork label) {
        return new FocusItem(
                TargetKind.TOPIC,
                topic.subjectItemId(),
                topic.subjectCode(),
                topic.subjectNameVi(),
                topic.subjectNameEn(),
                subjectLabelCode,
                topic.topicItemId(),
                topic.topicCode(),
                topic.topicNameVi(),
                topic.topicNameEn(),
                label,
                topic.sampleQuestionCount(),
                topic.sampleAttemptCount(),
                topic.sampleCorrectCount(),
                topic.samplePartialCount(),
                topic.sampleWrongCount(),
                topic.sampleItems());
    }

    private static StrengthItem toTopicStrength(EvaluatedTopic topic, Label.Strength label) {
        return new StrengthItem(
                TargetKind.TOPIC,
                topic.subjectItemId(),
                topic.subjectCode(),
                topic.subjectNameVi(),
                topic.subjectNameEn(),
                topic.topicItemId(),
                topic.topicCode(),
                topic.topicNameVi(),
                topic.topicNameEn(),
                label,
                topic.sampleQuestionCount(),
                topic.sampleAttemptCount(),
                topic.sampleCorrectCount());
    }
}
