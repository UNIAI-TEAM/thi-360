package vn.unicom.thi360.attempt.analysis.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ProgressPoint(
        UUID attemptId,
        UUID examId,
        String examName,
        String attemptScope,
        Instant finishedAt,
        int countableCount,
        int answeredCount,
        int correctCount,
        int partialCount,
        int wrongCount,
        int blankCount,
        Double completionRate,
        Double accuracyRate,
        boolean noAnsweredItems,
        BigDecimal fullExamScore,
        BigDecimal fullExamScaleMax,
        List<LabelMilestone> milestones,
        List<LabelMilestone> topicMilestones) {

    public record LabelMilestone(
            FocusList.TargetKind targetKind,
            UUID targetId,
            String targetCode,
            String targetNameVi,
            String targetNameEn,
            Label.Code fromLabel,
            Label.Code toLabel) {}

    public ProgressPoint {
        milestones = milestones == null ? List.of() : List.copyOf(milestones);
        topicMilestones = topicMilestones == null ? List.of() : List.copyOf(topicMilestones);
    }
}
