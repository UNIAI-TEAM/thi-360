package vn.unicom.thi360.ai.application.commentary;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisBasis;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisMode;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisScope;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.BasisItem;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.DifficultySummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.ExamLevelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LevelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingUnit;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PracticePlanSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PreliminaryTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.QuestionTypeSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StabilitySummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrengthTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TargetKind;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TrendSummary;

public record CommentaryContext(
        UUID ownerId,
        AnalysisScope scope,
        String locale,
        AnalysisBasis basis,
        List<FocusTargetContext> focusTargets,
        List<StrengthTarget> strengthTargets,
        List<PreliminaryTargetContext> preliminaryTargets,
        String scopeKey,
        String fingerprint,
        String resultKey) {

    public static final String NOT_ENOUGH_CODE = "NOT_ENOUGH";

    public CommentaryContext {
        Objects.requireNonNull(ownerId, "ownerId must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(locale, "locale must not be null");
        Objects.requireNonNull(basis, "basis must not be null");
        focusTargets = focusTargets == null ? List.of() : List.copyOf(focusTargets);
        strengthTargets = strengthTargets == null ? List.of() : List.copyOf(strengthTargets);
        preliminaryTargets = preliminaryTargets == null ? List.of() : List.copyOf(preliminaryTargets);
        Objects.requireNonNull(scopeKey, "scopeKey must not be null");
        Objects.requireNonNull(fingerprint, "fingerprint must not be null");
        Objects.requireNonNull(resultKey, "resultKey must not be null");
    }

    public record TargetKey(TargetKind kind, UUID id) {
        public TargetKey {
            Objects.requireNonNull(kind, "kind must not be null");
            Objects.requireNonNull(id, "id must not be null");
        }
    }

    public record MediaTextKey(UUID assetId, String contentDigest, MediaKind kind) {
        public MediaTextKey {
            Objects.requireNonNull(assetId, "assetId must not be null");
            Objects.requireNonNull(contentDigest, "contentDigest must not be null");
            Objects.requireNonNull(kind, "kind must not be null");
        }
    }

    public record SelectedQuestion(
            BasisItem item,
            String renderedText,
            List<MediaTextKey> mediaTextKeys) {
        public SelectedQuestion {
            Objects.requireNonNull(item, "item must not be null");
            renderedText = renderedText == null ? "" : renderedText;
            mediaTextKeys = mediaTextKeys == null ? List.of() : List.copyOf(mediaTextKeys);
        }
    }

    public record FocusTargetContext(
            FocusTarget target,
            List<SelectedQuestion> selectedQuestions) {
        public FocusTargetContext {
            Objects.requireNonNull(target, "target must not be null");
            selectedQuestions = selectedQuestions == null ? List.of() : List.copyOf(selectedQuestions);
        }

        public TargetKey targetKey() {
            return new TargetKey(target.kind(), targetId(target));
        }
    }

    public record PreliminaryTargetContext(
            PreliminaryTarget target,
            List<SelectedQuestion> selectedQuestions) {
        public PreliminaryTargetContext {
            Objects.requireNonNull(target, "target must not be null");
            selectedQuestions = selectedQuestions == null ? List.of() : List.copyOf(selectedQuestions);
        }

        public TargetKey targetKey() {
            return new TargetKey(target.kind(), targetId(target));
        }
    }

    public record LevelInfo(
            String code,
            String displayName,
            Double rate,
            Double wilsonLower,
            Double wilsonUpper) {}

    public record MissingSubjectInfo(
            UUID subjectItemId,
            String code,
            String displayName,
            String reason) {}

    public record ExamLevelInfo(
            LevelInfo level,
            List<MissingSubjectInfo> missingSubjects) {
        public ExamLevelInfo {
            missingSubjects = missingSubjects == null ? List.of() : List.copyOf(missingSubjects);
        }
    }

    public record QuestionTypeInfo(
            String questionType,
            String displayName,
            int sampleQuestions,
            int correct,
            int partial,
            int wrong,
            Double rate,
            LevelInfo level,
            LabelSummary label,
            int missingQuestions) {}

    public record DifficultyInfo(
            String levelCode,
            UUID levelItemId,
            String displayName,
            int sampleQuestions,
            int correct,
            double rate,
            LevelInfo level) {}

    public record StabilityInfo(
            String code,
            String displayName,
            Double stdDevPoints,
            int attemptCount) {}

    public record TrendInfo(
            String code,
            String displayName,
            Double deltaPoints,
            int attemptCount) {}

    public record MissingStrandInfo(String strandKey, String name, int missingCount) {}

    public record QuestionTypeRef(String code, String displayName) {}

    public record PracticePlanInfo(
            String kind,
            Integer questionCount,
            String levelCode,
            String levelDisplayName,
            List<QuestionTypeRef> questionTypes,
            Integer missingQuestions,
            Integer missingAttempts,
            List<MissingStrandInfo> missingStrands,
            boolean coverageUnknown) {
        public PracticePlanInfo {
            questionTypes = questionTypes == null ? null : List.copyOf(questionTypes);
            missingStrands = missingStrands == null ? null : List.copyOf(missingStrands);
        }
    }

    public static UUID targetId(FocusTarget target) {
        return target.kind() == TargetKind.TOPIC && target.topicItemId() != null
                ? target.topicItemId()
                : target.subjectItemId();
    }

    public static UUID targetId(StrengthTarget target) {
        return target.kind() == TargetKind.TOPIC && target.topicItemId() != null
                ? target.topicItemId()
                : target.subjectItemId();
    }

    public static UUID targetId(PreliminaryTarget target) {
        return target.kind() == TargetKind.TOPIC && target.topicItemId() != null
                ? target.topicItemId()
                : target.subjectItemId();
    }

    public AnalysisMode mode() {
        return basis.mode();
    }

    public List<MissingUnit> missingUnits() {
        return basis.missingUnits();
    }

    public static String scopeKeyOf(UUID ownerId, AnalysisScope scope, String locale) {
        String subjectPart = scope.subjectItemId() == null ? "ALL" : scope.subjectItemId().toString();
        return "commentary:"
                + ownerId
                + ":"
                + scope.examKindCode()
                + ":"
                + subjectPart
                + ":"
                + scope.range().name()
                + ":"
                + locale;
    }

    public static String resultKeyOf(String scopeKey, String fingerprint) {
        return scopeKey + ":" + fingerprint;
    }

    public boolean requiresNotEnoughDataNote() {
        return basis.mode() == AnalysisMode.PRELIMINARY;
    }

    public boolean requiresTrend() {
        boolean stabilityReady = basis.stability() != null && !NOT_ENOUGH_CODE.equals(basis.stability().code());
        boolean trendReady = basis.trend() != null && !NOT_ENOUGH_CODE.equals(basis.trend().code());
        return stabilityReady || trendReady;
    }

    public LevelInfo scopeLevel() {
        return mapLevel(locale, basis.scopeLevel());
    }

    public ExamLevelInfo examLevel() {
        return mapExamLevel(locale, basis.examLevel());
    }

    public List<QuestionTypeInfo> questionTypeStats() {
        return mapQuestionTypeStats(locale, basis.questionTypeStats());
    }

    public List<DifficultyInfo> difficultyStats() {
        return mapDifficultyStats(locale, basis.difficultyStats());
    }

    public StabilityInfo stability() {
        return mapStability(locale, basis.stability());
    }

    public TrendInfo trend() {
        return mapTrend(locale, basis.trend());
    }

    public PracticePlanInfo scopePracticePlan() {
        return mapPracticePlan(locale, basis.practicePlan(), difficultyDisplayNamesByCode(locale, basis.difficultyStats()));
    }

    public LevelInfo levelOf(FocusTarget target) {
        return mapLevel(locale, target.level());
    }

    public PracticePlanInfo practicePlanOf(FocusTarget target) {
        return mapPracticePlan(locale, target.practicePlan(), difficultyDisplayNamesByCode(locale, basis.difficultyStats()));
    }

    public LevelInfo levelOf(StrengthTarget target) {
        return mapLevel(locale, target.level());
    }

    static LevelInfo mapLevel(String locale, LevelSummary summary) {
        if (summary == null) {
            return null;
        }
        return new LevelInfo(
                summary.code(),
                CommentaryDisplayNames.competencyLevelName(locale, summary.code()),
                summary.rate(),
                summary.wilsonLower(),
                summary.wilsonUpper());
    }

    static ExamLevelInfo mapExamLevel(String locale, ExamLevelSummary summary) {
        if (summary == null) {
            return null;
        }
        List<MissingSubjectInfo> missing = summary.missingSubjects().stream()
                .map(ms -> new MissingSubjectInfo(
                        ms.subjectItemId(),
                        ms.code(),
                        CommentaryContextBuilder.pickName(locale, ms.nameVi(), ms.nameEn()),
                        ms.reason()))
                .toList();
        return new ExamLevelInfo(mapLevel(locale, summary.level()), missing);
    }

    static List<QuestionTypeInfo> mapQuestionTypeStats(String locale, List<QuestionTypeSummary> stats) {
        if (stats == null) {
            return null;
        }
        return stats.stream()
                .map(s -> new QuestionTypeInfo(
                        s.questionType(),
                        CommentaryDisplayNames.questionTypeName(locale, s.questionType()),
                        s.sampleQuestions(),
                        s.correct(),
                        s.partial(),
                        s.wrong(),
                        s.rate(),
                        mapLevel(locale, s.level()),
                        s.label(),
                        s.missingQuestions()))
                .toList();
    }

    static List<DifficultyInfo> mapDifficultyStats(String locale, List<DifficultySummary> stats) {
        if (stats == null) {
            return null;
        }
        return stats.stream()
                .map(s -> {
                    String name = CommentaryContextBuilder.pickName(locale, s.nameVi(), s.nameEn());
                    if (name.isBlank()) {
                        name = CommentaryDisplayNames.difficultyName(locale, s.levelCode());
                    }
                    return new DifficultyInfo(
                            s.levelCode(),
                            s.levelItemId(),
                            name,
                            s.sampleQuestions(),
                            s.correct(),
                            s.rate(),
                            mapLevel(locale, s.level()));
                })
                .toList();
    }

    static StabilityInfo mapStability(String locale, StabilitySummary summary) {
        if (summary == null) {
            return null;
        }
        return new StabilityInfo(
                summary.code(),
                CommentaryDisplayNames.stabilityName(locale, summary.code()),
                summary.stdDevPoints(),
                summary.attemptCount());
    }

    static TrendInfo mapTrend(String locale, TrendSummary summary) {
        if (summary == null) {
            return null;
        }
        return new TrendInfo(
                summary.code(),
                CommentaryDisplayNames.trendName(locale, summary.code()),
                summary.deltaPoints(),
                summary.attemptCount());
    }

    static Map<String, String> difficultyDisplayNamesByCode(String locale, List<DifficultySummary> stats) {
        if (stats == null || stats.isEmpty()) {
            return Map.of();
        }
        Map<String, String> map = new HashMap<>(stats.size() * 2);
        for (DifficultySummary s : stats) {
            if (s.levelCode() == null || s.levelCode().isBlank()) {
                continue;
            }
            String name = CommentaryContextBuilder.pickName(locale, s.nameVi(), s.nameEn());
            if (!name.isBlank()) {
                map.putIfAbsent(s.levelCode().trim().toUpperCase(Locale.ROOT), name);
            }
        }
        return map;
    }

    static PracticePlanInfo mapPracticePlan(
            String locale,
            PracticePlanSummary summary,
            Map<String, String> difficultyNamesByCode) {
        if (summary == null) {
            return null;
        }
        String levelDisplayName = null;
        if (summary.levelCode() != null && !summary.levelCode().isBlank()) {
            String key = summary.levelCode().trim().toUpperCase(Locale.ROOT);
            levelDisplayName = difficultyNamesByCode.getOrDefault(
                    key, CommentaryDisplayNames.difficultyName(locale, key));
        }
        List<QuestionTypeRef> types = summary.questionTypes() == null
                ? null
                : summary.questionTypes().stream()
                        .map(t -> new QuestionTypeRef(t, CommentaryDisplayNames.questionTypeName(locale, t)))
                        .toList();
        List<MissingStrandInfo> strands = summary.missingStrands() == null
                ? null
                : summary.missingStrands().stream()
                        .map(ms -> new MissingStrandInfo(ms.strandKey(), ms.name(), ms.missingCount()))
                        .toList();
        return new PracticePlanInfo(
                summary.kind(),
                summary.questionCount(),
                summary.levelCode(),
                levelDisplayName,
                types,
                summary.missingQuestions(),
                summary.missingAttempts(),
                strands,
                summary.coverageUnknown());
    }
}
