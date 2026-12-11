package vn.unicom.thi360.ai.application.commentary;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.DifficultyInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.ExamLevelInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.FocusTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.LevelInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.MediaTextKey;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.MissingStrandInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.MissingSubjectInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.PracticePlanInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.PreliminaryTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.QuestionTypeInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.QuestionTypeRef;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.SelectedQuestion;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.StabilityInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.TrendInfo;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisBasis;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisScope;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.BasisItem;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.ExamVersionRef;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingStrand;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingUnit;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PreliminaryTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrandSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrengthTarget;

@Component
public class CommentaryContextBuilder {

    private final PracticeAnalysisPort practiceAnalysisPort;
    private final CommentaryQuestionLoader questionLoader;

    public CommentaryContextBuilder(
            PracticeAnalysisPort practiceAnalysisPort,
            CommentaryQuestionLoader questionLoader) {
        this.practiceAnalysisPort = Objects.requireNonNull(practiceAnalysisPort);
        this.questionLoader = Objects.requireNonNull(questionLoader);
    }

    public CommentaryContext build(UUID ownerId, AnalysisScope scope, String locale) {
        Objects.requireNonNull(ownerId, "ownerId must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        String normalizedLocale = normalizeLocale(locale);

        AnalysisBasis basis = practiceAnalysisPort.basis(ownerId, scope);

        Set<BasisItem> allCandidateItems = new LinkedHashSet<>();
        for (FocusTarget target : basis.focusTargets()) {
            allCandidateItems.addAll(target.basisItems());
        }
        for (PreliminaryTarget target : basis.preliminaryTargets()) {
            allCandidateItems.addAll(target.basisItems());
        }
        CommentaryQuestionLoader.Batch batch = questionLoader.preload(allCandidateItems);

        List<FocusTargetContext> focusContexts = new ArrayList<>(basis.focusTargets().size());
        for (FocusTarget target : basis.focusTargets()) {
            List<SelectedQuestion> selectedQuestions = selectResolvedQuestions(
                    target.basisItems(), batch, BasisSelection.MAX_ITEMS_PER_TARGET);
            focusContexts.add(new FocusTargetContext(target, selectedQuestions));
        }

        List<PreliminaryTargetContext> preliminaryContexts = new ArrayList<>(basis.preliminaryTargets().size());
        for (PreliminaryTarget target : basis.preliminaryTargets()) {
            List<SelectedQuestion> selectedQuestions = selectResolvedQuestions(
                    target.basisItems(), batch, BasisSelection.MAX_ITEMS_PER_PRELIMINARY_TARGET);
            preliminaryContexts.add(new PreliminaryTargetContext(target, selectedQuestions));
        }

        String scopeKey = CommentaryContext.scopeKeyOf(ownerId, scope, normalizedLocale);
        String fingerprint = computeFingerprint(
                normalizedLocale,
                basis,
                focusContexts,
                basis.strengthTargets(),
                preliminaryContexts);
        String resultKey = CommentaryContext.resultKeyOf(scopeKey, fingerprint);

        return new CommentaryContext(
                ownerId,
                scope,
                normalizedLocale,
                basis,
                focusContexts,
                basis.strengthTargets(),
                preliminaryContexts,
                scopeKey,
                fingerprint,
                resultKey);
    }

    private static List<SelectedQuestion> selectResolvedQuestions(
            List<BasisItem> candidates, CommentaryQuestionLoader.Batch batch, int limit) {
        Map<UUID, SelectedQuestion> resolvedCache = new HashMap<>();
        List<BasisItem> chosen = BasisSelection.select(
                candidates,
                item -> {
                    Optional<SelectedQuestion> resolved = batch.resolve(item);
                    resolved.ifPresent(sq -> resolvedCache.put(item.itemId(), sq));
                    return resolved.isPresent();
                },
                limit);
        return chosen.stream()
                .map(item -> resolvedCache.get(item.itemId()))
                .filter(Objects::nonNull)
                .toList();
    }

    static String normalizeLocale(String locale) {
        if (locale != null && locale.trim().toLowerCase(java.util.Locale.ROOT).startsWith("en")) {
            return "en";
        }
        return "vi";
    }

    public static String computeFingerprint(
            String locale,
            AnalysisBasis basis,
            List<FocusTargetContext> focusContexts,
            List<StrengthTarget> strengthTargets,
            List<PreliminaryTargetContext> preliminaryContexts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            ByteBuffer buf = ByteBuffer.allocate(24);
            Map<String, String> difficultyNamesByCode =
                    CommentaryContext.difficultyDisplayNamesByCode(locale, basis.difficultyStats());

            updateInt(md, buf, CommentaryOutput.SCHEMA_VERSION);
            updateInt(md, buf, CommentaryOutput.PROMPT_VERSION);
            updateInt(md, buf, basis.ruleVersion());
            updateStr(md, basis.mode().name());
            updateStr(md, locale);
            updateStr(md, basis.scope().examKindCode());
            updateUuid(md, buf, basis.scope().subjectItemId());
            updateStr(md, basis.scope().range().name());
            updateLong(md, buf, basis.rangeFrom() != null ? basis.rangeFrom().toEpochMilli() : Long.MIN_VALUE);

            updateInt(md, buf, basis.attemptCount());
            updateInt(md, buf, basis.countableCount());
            updateInt(md, buf, basis.answeredCount());
            updateInt(md, buf, basis.correctCount());
            updateInt(md, buf, basis.partialCount());
            updateInt(md, buf, basis.wrongCount());
            updateInt(md, buf, basis.blankCount());
            updateDouble(md, buf, basis.completionRate());
            updateDouble(md, buf, basis.accuracyRate());
            md.update((byte) (basis.crossSubjectPriorityEnabled() ? 1 : 0));

            updateLabelSummary(md, buf, basis.scopeLabel());
            updateLevelInfo(md, buf, CommentaryContext.mapLevel(locale, basis.scopeLevel()));
            updateExamLevelInfo(md, buf, CommentaryContext.mapExamLevel(locale, basis.examLevel()));
            updateQuestionTypeStats(md, buf, CommentaryContext.mapQuestionTypeStats(locale, basis.questionTypeStats()));
            updateDifficultyStats(md, buf, CommentaryContext.mapDifficultyStats(locale, basis.difficultyStats()));
            updateStabilityInfo(md, buf, CommentaryContext.mapStability(locale, basis.stability()));
            updateTrendInfo(md, buf, CommentaryContext.mapTrend(locale, basis.trend()));
            updatePracticePlanInfo(
                    md, buf, CommentaryContext.mapPracticePlan(locale, basis.practicePlan(), difficultyNamesByCode));

            List<ExamVersionRef> sortedVersions = basis.examVersions().stream()
                    .sorted(Comparator.comparing(ExamVersionRef::examId).thenComparingInt(ExamVersionRef::versionNo))
                    .toList();
            updateInt(md, buf, sortedVersions.size());
            for (ExamVersionRef v : sortedVersions) {
                updateUuid(md, buf, v.examId());
                updateInt(md, buf, v.versionNo());
            }

            List<StrandSummary> sortedStrands = basis.strands().stream()
                    .sorted(Comparator.comparing(StrandSummary::strandKey).thenComparing(StrandSummary::name))
                    .toList();
            updateInt(md, buf, sortedStrands.size());
            for (StrandSummary s : sortedStrands) {
                updateStr(md, s.strandKey());
                updateStr(md, s.name());
                updateStr(md, s.source());
                updateInt(md, buf, s.sampleCount());
            }

            updateInt(md, buf, focusContexts.size());
            for (FocusTargetContext fc : focusContexts) {
                FocusTarget t = fc.target();
                updateStr(md, t.kind().name());
                updateUuid(md, buf, t.subjectItemId());
                updateStr(md, t.subjectCode());
                updateStr(md, pickName(locale, t.subjectNameVi(), t.subjectNameEn()));
                updateUuid(md, buf, t.topicItemId());
                updateStr(md, t.topicCode());
                updateStr(md, pickName(locale, t.topicNameVi(), t.topicNameEn()));
                updateLabelSummary(md, buf, t.label());
                updateLevelInfo(md, buf, CommentaryContext.mapLevel(locale, t.level()));
                updatePracticePlanInfo(
                        md, buf, CommentaryContext.mapPracticePlan(locale, t.practicePlan(), difficultyNamesByCode));
                updateInt(md, buf, t.sampleQuestionCount());
                updateInt(md, buf, t.sampleAttemptCount());
                updateInt(md, buf, t.correctCount());
                updateInt(md, buf, t.partialCount());
                updateInt(md, buf, t.wrongCount());
                updateDouble(md, buf, t.wilsonUpper());
                updateSelectedQuestions(md, buf, locale, fc.selectedQuestions());
            }

            updateInt(md, buf, strengthTargets.size());
            for (StrengthTarget t : strengthTargets) {
                updateStr(md, t.kind().name());
                updateUuid(md, buf, t.subjectItemId());
                updateStr(md, t.subjectCode());
                updateStr(md, pickName(locale, t.subjectNameVi(), t.subjectNameEn()));
                updateUuid(md, buf, t.topicItemId());
                updateStr(md, t.topicCode());
                updateStr(md, pickName(locale, t.topicNameVi(), t.topicNameEn()));
                updateLabelSummary(md, buf, t.label());
                updateLevelInfo(md, buf, CommentaryContext.mapLevel(locale, t.level()));
                updateInt(md, buf, t.sampleQuestionCount());
                updateInt(md, buf, t.sampleAttemptCount());
                updateInt(md, buf, t.correctCount());
                updateDouble(md, buf, t.wilsonLower());
            }

            List<PreliminaryTargetContext> prelims = preliminaryContexts == null ? List.of() : preliminaryContexts;
            updateInt(md, buf, prelims.size());
            for (PreliminaryTargetContext pc : prelims) {
                PreliminaryTarget t = pc.target();
                updateStr(md, t.kind().name());
                updateUuid(md, buf, t.subjectItemId());
                updateStr(md, t.subjectCode());
                updateStr(md, pickName(locale, t.subjectNameVi(), t.subjectNameEn()));
                updateUuid(md, buf, t.topicItemId());
                updateStr(md, t.topicCode());
                updateStr(md, pickName(locale, t.topicNameVi(), t.topicNameEn()));
                updateStr(md, t.group().name());
                updateInt(md, buf, t.sampleQuestionCount());
                updateInt(md, buf, t.sampleAttemptCount());
                updateInt(md, buf, t.correctCount());
                updateInt(md, buf, t.partialCount());
                updateInt(md, buf, t.wrongCount());
                updateSelectedQuestions(md, buf, locale, pc.selectedQuestions());
            }

            List<MissingUnit> missingUnits = basis.missingUnits();
            updateInt(md, buf, missingUnits.size());
            for (MissingUnit mu : missingUnits) {
                updateStr(md, mu.kind().name());
                updateUuid(md, buf, mu.targetId());
                updateStr(md, mu.code());
                updateStr(md, pickName(locale, mu.nameVi(), mu.nameEn()));
                updateStr(md, mu.practiceStatus());
                updateLabelSummary(md, buf, mu.label());
            }

            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    static String pickName(String locale, String nameVi, String nameEn) {
        if ("en".equals(locale) && nameEn != null && !nameEn.isBlank()) {
            return nameEn;
        }
        return nameVi != null ? nameVi : (nameEn != null ? nameEn : "");
    }

    private static void updateSelectedQuestions(
            MessageDigest md, ByteBuffer buf, String locale, List<SelectedQuestion> selectedQuestions) {
        updateInt(md, buf, selectedQuestions.size());
        for (SelectedQuestion sq : selectedQuestions) {
            BasisItem item = sq.item();
            updateUuid(md, buf, item.itemId());
            updateUuid(md, buf, item.questionId());
            updateInt(md, buf, item.questionVersionNo());
            updateStr(md, item.outcome());
            updateLong(md, buf, item.answeredAt() != null ? item.answeredAt().toEpochMilli() : Long.MIN_VALUE);
            List<String> leaves = "en".equals(locale) ? item.leafNamesEn() : item.leafNamesVi();
            updateInt(md, buf, leaves.size());
            for (String leaf : leaves) {
                updateStr(md, leaf);
            }
            updateStr(md, sq.renderedText());
            updateInt(md, buf, sq.mediaTextKeys().size());
            for (MediaTextKey key : sq.mediaTextKeys()) {
                updateUuid(md, buf, key.assetId());
                updateStr(md, key.contentDigest());
                updateStr(md, key.kind().name());
            }
        }
    }

    private static void updateLevelInfo(MessageDigest md, ByteBuffer buf, LevelInfo level) {
        if (level == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        updateStr(md, level.code());
        updateStr(md, level.displayName());
        updateDouble(md, buf, level.rate());
        updateDouble(md, buf, level.wilsonLower());
        updateDouble(md, buf, level.wilsonUpper());
    }

    private static void updateExamLevelInfo(MessageDigest md, ByteBuffer buf, ExamLevelInfo examLevel) {
        if (examLevel == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        updateLevelInfo(md, buf, examLevel.level());
        updateInt(md, buf, examLevel.missingSubjects().size());
        for (MissingSubjectInfo ms : examLevel.missingSubjects()) {
            updateUuid(md, buf, ms.subjectItemId());
            updateStr(md, ms.code());
            updateStr(md, ms.displayName());
            updateStr(md, ms.reason());
        }
    }

    private static void updateQuestionTypeStats(
            MessageDigest md, ByteBuffer buf, List<QuestionTypeInfo> stats) {
        if (stats == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        updateInt(md, buf, stats.size());
        for (QuestionTypeInfo row : stats) {
            updateStr(md, row.questionType());
            updateStr(md, row.displayName());
            updateInt(md, buf, row.sampleQuestions());
            updateInt(md, buf, row.correct());
            updateInt(md, buf, row.partial());
            updateInt(md, buf, row.wrong());
            updateDouble(md, buf, row.rate());
            updateLevelInfo(md, buf, row.level());
            updateLabelSummary(md, buf, row.label());
            updateInt(md, buf, row.missingQuestions());
        }
    }

    private static void updateDifficultyStats(
            MessageDigest md, ByteBuffer buf, List<DifficultyInfo> stats) {
        if (stats == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        updateInt(md, buf, stats.size());
        for (DifficultyInfo row : stats) {
            updateStr(md, row.levelCode());
            updateUuid(md, buf, row.levelItemId());
            updateStr(md, row.displayName());
            updateInt(md, buf, row.sampleQuestions());
            updateInt(md, buf, row.correct());
            updateDouble(md, buf, row.rate());
            updateLevelInfo(md, buf, row.level());
        }
    }

    private static void updateStabilityInfo(MessageDigest md, ByteBuffer buf, StabilityInfo stability) {
        if (stability == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        updateStr(md, stability.code());
        updateStr(md, stability.displayName());
        updateDouble(md, buf, stability.stdDevPoints());
        updateInt(md, buf, stability.attemptCount());
    }

    private static void updateTrendInfo(MessageDigest md, ByteBuffer buf, TrendInfo trend) {
        if (trend == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        updateStr(md, trend.code());
        updateStr(md, trend.displayName());
        updateDouble(md, buf, trend.deltaPoints());
        updateInt(md, buf, trend.attemptCount());
    }

    private static void updatePracticePlanInfo(MessageDigest md, ByteBuffer buf, PracticePlanInfo plan) {
        if (plan == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        updateStr(md, plan.kind());
        updateNullableInt(md, buf, plan.questionCount());
        updateStr(md, plan.levelCode());
        updateStr(md, plan.levelDisplayName());
        if (plan.questionTypes() == null) {
            md.update((byte) 0);
        } else {
            md.update((byte) 1);
            updateInt(md, buf, plan.questionTypes().size());
            for (QuestionTypeRef qt : plan.questionTypes()) {
                updateStr(md, qt.code());
                updateStr(md, qt.displayName());
            }
        }
        updateNullableInt(md, buf, plan.missingQuestions());
        updateNullableInt(md, buf, plan.missingAttempts());
        if (plan.missingStrands() == null) {
            md.update((byte) 0);
        } else {
            md.update((byte) 1);
            updateInt(md, buf, plan.missingStrands().size());
            for (MissingStrandInfo ms : plan.missingStrands()) {
                updateStr(md, ms.strandKey());
                updateStr(md, ms.name());
                updateInt(md, buf, ms.missingCount());
            }
        }
        md.update((byte) (plan.coverageUnknown() ? 1 : 0));
    }

    private static void updateLabelSummary(MessageDigest md, ByteBuffer buf, LabelSummary label) {
        if (label == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        updateStr(md, label.code().name());
        updateInt(md, buf, label.sampleQuestions());
        updateInt(md, buf, label.requiredQuestions());
        updateInt(md, buf, label.sampleAttempts());
        updateInt(md, buf, label.requiredAttempts());
        updateInt(md, buf, label.missingQuestions());
        updateInt(md, buf, label.missingAttempts());
        md.update((byte) (label.coverageUnknown() ? 1 : 0));
        updateInt(md, buf, label.missingStrands().size());
        for (MissingStrand ms : label.missingStrands()) {
            updateStr(md, ms.strandKey());
            updateStr(md, ms.name());
            updateInt(md, buf, ms.actualCount());
            updateInt(md, buf, ms.requiredCount());
        }
    }

    private static void updateNullableInt(MessageDigest md, ByteBuffer buf, Integer value) {
        if (value == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        updateInt(md, buf, value);
    }

    private static void updateInt(MessageDigest md, ByteBuffer buf, int value) {
        buf.clear();
        buf.putInt(value);
        md.update(buf.array(), 0, 4);
    }

    private static void updateLong(MessageDigest md, ByteBuffer buf, long value) {
        buf.clear();
        buf.putLong(value);
        md.update(buf.array(), 0, 8);
    }

    private static void updateDouble(MessageDigest md, ByteBuffer buf, Double value) {
        if (value == null) {
            md.update((byte) 0);
            return;
        }
        md.update((byte) 1);
        updateLong(md, buf, Double.doubleToLongBits(value));
    }

    private static void updateUuid(MessageDigest md, ByteBuffer buf, UUID id) {
        if (id == null) {
            md.update((byte) 0);
            return;
        }
        buf.clear();
        buf.put((byte) 1);
        buf.putLong(id.getMostSignificantBits());
        buf.putLong(id.getLeastSignificantBits());
        md.update(buf.array(), 0, 17);
    }

    private static void updateStr(MessageDigest md, String value) {
        if (value != null && !value.isEmpty()) {
            md.update(value.getBytes(StandardCharsets.UTF_8));
        }
        md.update((byte) 0);
    }
}
