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
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.FocusTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.MediaTextKey;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.SelectedQuestion;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisBasis;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisScope;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.BasisItem;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.ExamVersionRef;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingStrand;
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
        CommentaryQuestionLoader.Batch batch = questionLoader.preload(allCandidateItems);

        List<FocusTargetContext> focusContexts = new ArrayList<>(basis.focusTargets().size());
        for (FocusTarget target : basis.focusTargets()) {
            Map<UUID, SelectedQuestion> resolvedCache = new HashMap<>();
            List<BasisItem> chosen = BasisSelection.select(target.basisItems(), item -> {
                Optional<SelectedQuestion> resolved = batch.resolve(item);
                resolved.ifPresent(sq -> resolvedCache.put(item.itemId(), sq));
                return resolved.isPresent();
            });
            List<SelectedQuestion> selectedQuestions = chosen.stream()
                    .map(item -> resolvedCache.get(item.itemId()))
                    .filter(Objects::nonNull)
                    .toList();
            focusContexts.add(new FocusTargetContext(target, selectedQuestions));
        }

        String scopeKey = CommentaryContext.scopeKeyOf(ownerId, scope, normalizedLocale);
        String fingerprint = computeFingerprint(
                normalizedLocale,
                basis,
                focusContexts,
                basis.strengthTargets());
        String resultKey = CommentaryContext.resultKeyOf(scopeKey, fingerprint);

        return new CommentaryContext(
                ownerId,
                scope,
                normalizedLocale,
                basis,
                focusContexts,
                basis.strengthTargets(),
                scopeKey,
                fingerprint,
                resultKey);
    }

    static String normalizeLocale(String locale) {
        if (locale != null && locale.trim().toLowerCase(java.util.Locale.ROOT).startsWith("en")) {
            return "en";
        }
        return "vi";
    }

    static String computeFingerprint(
            String locale,
            AnalysisBasis basis,
            List<FocusTargetContext> focusContexts,
            List<StrengthTarget> strengthTargets) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            ByteBuffer buf = ByteBuffer.allocate(24);

            updateInt(md, buf, CommentaryOutput.SCHEMA_VERSION);
            updateInt(md, buf, CommentaryOutput.PROMPT_VERSION);
            updateInt(md, buf, basis.ruleVersion());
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
                updateInt(md, buf, t.sampleQuestionCount());
                updateInt(md, buf, t.sampleAttemptCount());
                updateInt(md, buf, t.correctCount());
                updateInt(md, buf, t.partialCount());
                updateInt(md, buf, t.wrongCount());
                updateDouble(md, buf, t.wilsonUpper());

                updateInt(md, buf, fc.selectedQuestions().size());
                for (SelectedQuestion sq : fc.selectedQuestions()) {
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
                updateInt(md, buf, t.sampleQuestionCount());
                updateInt(md, buf, t.sampleAttemptCount());
                updateInt(md, buf, t.correctCount());
                updateDouble(md, buf, t.wilsonLower());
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
