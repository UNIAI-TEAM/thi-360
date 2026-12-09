package vn.unicom.thi360.attempt.spi;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public interface PracticeAnalysisPort {

    AnalysisBasis basis(UUID ownerId, AnalysisScope scope);

    enum Range {
        D30,
        D90,
        ALL
    }

    enum LabelCode {
        NO_DATA,
        NOT_ENOUGH,
        STRENGTH,
        NEEDS_WORK,
        NEUTRAL
    }

    enum TargetKind {
        SUBJECT,
        TOPIC
    }

    record AnalysisScope(String examKindCode, UUID subjectItemId, Range range) {
        public AnalysisScope {
            Objects.requireNonNull(examKindCode, "examKindCode must not be null");
            Objects.requireNonNull(range, "range must not be null");
        }
    }

    record MissingStrand(String strandKey, String name, int actualCount, int requiredCount) {}

    record LabelSummary(
            LabelCode code,
            int sampleQuestions,
            int requiredQuestions,
            int sampleAttempts,
            int requiredAttempts,
            int missingQuestions,
            int missingAttempts,
            List<MissingStrand> missingStrands,
            boolean coverageUnknown) {
        public LabelSummary {
            missingStrands = missingStrands == null ? List.of() : List.copyOf(missingStrands);
        }
    }

    record ExamVersionRef(UUID examId, int versionNo) {}

    record StrandSummary(String strandKey, String name, String source, Set<UUID> nodeIds, int sampleCount) {
        public StrandSummary {
            nodeIds = nodeIds == null ? Set.of() : Set.copyOf(nodeIds);
        }
    }

    record BasisItem(
            UUID itemId,
            UUID attemptId,
            UUID questionId,
            int questionVersionNo,
            UUID subjectItemId,
            List<UUID> topicItemIds,
            List<String> leafNamesVi,
            List<String> leafNamesEn,
            String outcome,
            Instant answeredAt,
            Instant attemptFinishedAt) {
        public BasisItem {
            topicItemIds = topicItemIds == null ? List.of() : List.copyOf(topicItemIds);
            leafNamesVi = leafNamesVi == null ? List.of() : List.copyOf(leafNamesVi);
            leafNamesEn = leafNamesEn == null ? List.of() : List.copyOf(leafNamesEn);
        }
    }

    record FocusTarget(
            TargetKind kind,
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            LabelSummary label,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            double wilsonUpper,
            List<BasisItem> basisItems) {
        public FocusTarget {
            basisItems = basisItems == null ? List.of() : List.copyOf(basisItems);
        }
    }

    record StrengthTarget(
            TargetKind kind,
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            LabelSummary label,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int correctCount,
            double wilsonLower) {}

    record AnalysisBasis(
            UUID analysisRunId,
            int ruleVersion,
            String inputDigest,
            AnalysisScope scope,
            Instant rangeFrom,
            Instant computedAt,
            int attemptCount,
            int countableCount,
            int answeredCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            int blankCount,
            Double completionRate,
            Double accuracyRate,
            boolean hasStrengthWeaknessBenefit,
            boolean crossSubjectPriorityEnabled,
            LabelSummary scopeLabel,
            List<ExamVersionRef> examVersions,
            List<StrandSummary> strands,
            List<FocusTarget> focusTargets,
            List<StrengthTarget> strengthTargets,
            List<BasisItem> validBasisItems,
            Set<UUID> reviewableAttemptIds) {
        public AnalysisBasis {
            examVersions = examVersions == null ? List.of() : List.copyOf(examVersions);
            strands = strands == null ? List.of() : List.copyOf(strands);
            focusTargets = focusTargets == null ? List.of() : List.copyOf(focusTargets);
            strengthTargets = strengthTargets == null ? List.of() : List.copyOf(strengthTargets);
            validBasisItems = validBasisItems == null ? List.of() : List.copyOf(validBasisItems);
            reviewableAttemptIds = reviewableAttemptIds == null ? Set.of() : Set.copyOf(reviewableAttemptIds);
        }
    }
}
