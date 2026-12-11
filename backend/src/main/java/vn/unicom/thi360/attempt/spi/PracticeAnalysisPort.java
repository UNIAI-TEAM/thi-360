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

    enum AnalysisMode {
        STANDARD,
        PRELIMINARY
    }

    enum PreliminaryGroup {
        LOWER,
        HIGHER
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

    record LevelSummary(String code, Double rate, Double wilsonLower, Double wilsonUpper) {}

    record MissingSubjectSummary(
            UUID subjectItemId,
            String code,
            String nameVi,
            String nameEn,
            String reason) {}

    record ExamLevelSummary(
            LevelSummary level,
            List<MissingSubjectSummary> missingSubjects) {
        public ExamLevelSummary {
            missingSubjects = missingSubjects == null ? List.of() : List.copyOf(missingSubjects);
        }
    }

    record QuestionTypeSummary(
            String questionType,
            int sampleQuestions,
            int correct,
            int partial,
            int wrong,
            Double rate,
            LevelSummary level,
            LabelSummary label,
            int missingQuestions) {}

    record DifficultySummary(
            String levelCode,
            UUID levelItemId,
            String nameVi,
            String nameEn,
            int sampleQuestions,
            int correct,
            double rate,
            LevelSummary level) {}

    record StabilitySummary(String code, Double stdDevPoints, int attemptCount) {}

    record TrendSummary(String code, Double deltaPoints, int attemptCount) {}

    record MissingStrandRefSummary(String strandKey, String name, int missingCount) {}

    record PracticePlanSummary(
            String kind,
            Integer questionCount,
            String levelCode,
            List<String> questionTypes,
            Integer missingQuestions,
            Integer missingAttempts,
            List<MissingStrandRefSummary> missingStrands,
            boolean coverageUnknown) {
        public PracticePlanSummary {
            questionTypes = questionTypes == null ? null : List.copyOf(questionTypes);
            missingStrands = missingStrands == null ? null : List.copyOf(missingStrands);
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
            List<BasisItem> basisItems,
            LevelSummary level,
            PracticePlanSummary practicePlan) {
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
            double wilsonLower,
            LevelSummary level) {}

    record PreliminaryTarget(
            TargetKind kind,
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            PreliminaryGroup group,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            List<BasisItem> basisItems) {
        public PreliminaryTarget {
            Objects.requireNonNull(kind, "kind must not be null");
            Objects.requireNonNull(group, "group must not be null");
            basisItems = basisItems == null ? List.of() : List.copyOf(basisItems);
        }
    }

    record MissingUnit(
            TargetKind kind,
            UUID targetId,
            String code,
            String nameVi,
            String nameEn,
            String practiceStatus,
            LabelSummary label) {
        public MissingUnit {
            Objects.requireNonNull(kind, "kind must not be null");
            Objects.requireNonNull(targetId, "targetId must not be null");
            Objects.requireNonNull(practiceStatus, "practiceStatus must not be null");
        }
    }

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
            Set<UUID> reviewableAttemptIds,
            LevelSummary scopeLevel,
            ExamLevelSummary examLevel,
            List<QuestionTypeSummary> questionTypeStats,
            List<DifficultySummary> difficultyStats,
            StabilitySummary stability,
            TrendSummary trend,
            PracticePlanSummary practicePlan,
            AnalysisMode mode,
            List<PreliminaryTarget> preliminaryTargets,
            List<MissingUnit> missingUnits) {
        public AnalysisBasis {
            examVersions = examVersions == null ? List.of() : List.copyOf(examVersions);
            strands = strands == null ? List.of() : List.copyOf(strands);
            focusTargets = focusTargets == null ? List.of() : List.copyOf(focusTargets);
            strengthTargets = strengthTargets == null ? List.of() : List.copyOf(strengthTargets);
            validBasisItems = validBasisItems == null ? List.of() : List.copyOf(validBasisItems);
            reviewableAttemptIds = reviewableAttemptIds == null ? Set.of() : Set.copyOf(reviewableAttemptIds);
            questionTypeStats = questionTypeStats == null ? null : List.copyOf(questionTypeStats);
            difficultyStats = difficultyStats == null ? null : List.copyOf(difficultyStats);
            mode = mode == null ? AnalysisMode.STANDARD : mode;
            preliminaryTargets = preliminaryTargets == null ? List.of() : List.copyOf(preliminaryTargets);
            missingUnits = missingUnits == null ? List.of() : List.copyOf(missingUnits);
        }
    }
}
