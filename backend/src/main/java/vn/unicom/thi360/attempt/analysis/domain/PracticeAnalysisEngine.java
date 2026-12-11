package vn.unicom.thi360.attempt.analysis.domain;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import vn.unicom.thi360.attempt.analysis.domain.ExamLevelCalculator.ExamLevel;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.analysis.domain.ProgressCalculator.SubjectInfo;
import vn.unicom.thi360.attempt.analysis.domain.RequiredGroupDef.ExamVersionKey;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup.LevelRef;

public final class PracticeAnalysisEngine {

    public enum PracticeStatus {
        PRACTICED,
        NOT_ENOUGH_SAMPLE,
        UNPRACTICED
    }

    public record SubjectRow(
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            boolean mandatory,
            PracticeStatus practiceStatus,
            AttemptMetrics.Totals attemptTotals,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int sampleCorrectCount,
            int samplePartialCount,
            int sampleWrongCount,
            Label label,
            List<Strand> strands,
            boolean coverageUnknown,
            LevelView level,
            PracticePlan practicePlan) {}

    public record TopicRow(
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            UUID chapterItemId,
            String chapterNameVi,
            String chapterNameEn,
            AttemptMetrics.Totals attemptTotals,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int sampleCorrectCount,
            int samplePartialCount,
            int sampleWrongCount,
            Label label,
            List<LabelSample.SampleItem> basisItems,
            LevelView level,
            PracticePlan practicePlan) {}

    public record FocusItemView(
            FocusList.FocusItem item,
            LevelView level,
            PracticePlan practicePlan) {}

    public record StrengthItemView(
            FocusList.StrengthItem item,
            LevelView level) {}

    public record AnalysisResult(
            AnalysisScope scope,
            Instant rangeFrom,
            int ruleVersion,
            String inputDigest,
            AttemptMetrics.Totals summary,
            Label scopeLabel,
            List<AttemptMetrics.FullExamScore> fullExamScores,
            List<SubjectRow> subjectRows,
            List<TopicRow> topicRows,
            FocusList.Result focusResult,
            List<FocusItemView> focusItems,
            List<StrengthItemView> strengthItems,
            List<ProgressPoint> progressPoints,
            List<AnalysisNotice> notices,
            List<ExamVersionKey> examVersions,
            Map<UUID, List<Strand>> strandsBySubject,
            List<LabelSample.SampleItem> validBasisItems,
            Set<UUID> reviewableAttemptIds,
            LevelView scopeLevel,
            ExamLevel examLevel,
            List<QuestionTypeStats.Row> questionTypeStats,
            List<DifficultyStats.Row> difficultyStats,
            Stability stability,
            Trend trend,
            PracticePlan scopePracticePlan,
            PreliminarySelection.Result preliminary) {}

    private static final Comparator<LabelSample.SampleItem> BASIS_DISPLAY_ORDER = Comparator
            .comparingInt((LabelSample.SampleItem item) -> outcomePriority(item.answer().outcome()))
            .thenComparing(Comparator.comparing((LabelSample.SampleItem item) -> item.answer().effectiveAnsweredAt()).reversed())
            .thenComparing(item -> item.answer().itemId());

    private PracticeAnalysisEngine() {}

    public static AnalysisResult analyze(
            UUID ownerId,
            AnalysisScope scope,
            Instant now,
            List<AttemptFact> allValidAttemptsForKind,
            KnowledgeAncestry ancestry,
            List<RequiredGroupDef> requiredGroups,
            List<String> mandatorySubjectCodes,
            Map<UUID, SubjectInfo> subjectDirectory,
            Map<UUID, LevelRef> questionLevels) {
        Instant rangeFrom = scope.range().fromInstant(now);
        KnowledgeAncestry effectiveAncestry = ancestry == null ? KnowledgeAncestry.empty() : ancestry;
        List<AttemptFact> attempts = allValidAttemptsForKind == null ? List.of() : allValidAttemptsForKind;
        List<RequiredGroupDef> reqGroups = requiredGroups == null ? List.of() : requiredGroups;
        List<String> mandatoryCodes = mandatorySubjectCodes == null ? List.of() : mandatorySubjectCodes;
        Map<UUID, SubjectInfo> subjects = subjectDirectory == null ? Map.of() : subjectDirectory;
        Map<UUID, LevelRef> levels = questionLevels == null ? Map.of() : questionLevels;

        Map<String, SubjectInfo> subjectByNormCode = new HashMap<>();
        subjects.values().forEach(info -> {
            if (info.code() != null) {
                subjectByNormCode.put(info.code().trim().toUpperCase(Locale.ROOT), info);
            }
        });

        AttemptMetrics.Snapshot metrics = AttemptMetrics.compute(attempts, scope.subjectItemId(), rangeFrom, effectiveAncestry);
        LabelSample labelSample = LabelSample.build(attempts, rangeFrom, effectiveAncestry);

        Map<UUID, Set<ExamVersionKey>> versionsBySubject = new HashMap<>();
        Map<UUID, AttemptFact> attemptById = new HashMap<>(attempts.size() * 2);
        for (AttemptFact attempt : attempts) {
            attemptById.put(attempt.attemptId(), attempt);
        }
        Set<ExamVersionKey> scopeVersions = new TreeSet<>();
        for (AttemptFact attempt : metrics.attemptsInScope()) {
            ExamVersionKey vk = new ExamVersionKey(attempt.examId(), attempt.examVersionNo());
            scopeVersions.add(vk);
            for (UUID subjId : attempt.inScopeSubjectItemIds()) {
                if (scope.isWholeExam() || scope.subjectItemId().equals(subjId)) {
                    versionsBySubject.computeIfAbsent(subjId, ignored -> new TreeSet<>()).add(vk);
                }
            }
        }
        for (LabelSample.SampleItem sampleItem : labelSample.allItems()) {
            UUID subjId = sampleItem.answer().subjectItemId();
            if (subjId == null || (!scope.isWholeExam() && !scope.subjectItemId().equals(subjId))) {
                continue;
            }
            AttemptFact origin = attemptById.get(sampleItem.answer().attemptId());
            if (origin != null) {
                ExamVersionKey vk = new ExamVersionKey(origin.examId(), origin.examVersionNo());
                scopeVersions.add(vk);
                versionsBySubject.computeIfAbsent(subjId, ignored -> new TreeSet<>()).add(vk);
            }
        }

        Set<UUID> mandatorySubjectIds = new LinkedHashSet<>();
        for (String code : mandatoryCodes) {
            if (code == null || code.isBlank()) {
                continue;
            }
            SubjectInfo info = subjectByNormCode.get(code.trim().toUpperCase(Locale.ROOT));
            if (info != null) {
                mandatorySubjectIds.add(info.id());
            }
        }

        Set<UUID> subjectIds = new LinkedHashSet<>();
        if (scope.isWholeExam()) {
            subjectIds.addAll(mandatorySubjectIds);
            metrics.bySubject().keySet().stream().sorted().forEach(subjectIds::add);
            for (LabelSample.SampleItem item : labelSample.allItems()) {
                if (item.answer().subjectItemId() != null) {
                    subjectIds.add(item.answer().subjectItemId());
                }
            }
        } else {
            subjectIds.add(scope.subjectItemId());
        }

        List<SubjectRow> subjectRows = new ArrayList<>();
        List<FocusList.EvaluatedSubject> evaluatedSubjects = new ArrayList<>();
        Map<UUID, List<Strand>> strandsBySubject = new LinkedHashMap<>();
        Map<UUID, List<QuestionTypeStats.Row>> questionTypeStatsBySubject = new HashMap<>();
        List<TopicRow> singleSubjectTopicRows = new ArrayList<>();

        for (UUID subjId : subjectIds) {
            SubjectInfo info = subjects.getOrDefault(subjId, new SubjectInfo(subjId, "", "", ""));
            boolean mandatory = mandatorySubjectIds.contains(subjId);
            AttemptMetrics.Totals subjTotals = scope.isWholeExam()
                    ? metrics.bySubject().getOrDefault(subjId, AttemptMetrics.Totals.EMPTY)
                    : metrics.overall();

            List<LabelSample.SampleItem> subjSample = labelSample.forSubject(subjId);
            SampleCounts subjCounts = countSample(subjSample);
            questionTypeStatsBySubject.put(subjId, QuestionTypeStats.compute(subjSample));

            StrandResolver.Resolution strandRes = StrandResolver.resolve(
                    info.code(),
                    versionsBySubject.getOrDefault(subjId, Set.of()),
                    reqGroups,
                    subjSample);
            strandsBySubject.put(subjId, strandRes.strands());

            Label subjLabel = LabelRules.evaluateSubject(
                    subjTotals.attemptCount(),
                    subjCounts.questions,
                    subjCounts.attempts,
                    subjCounts.correct,
                    subjCounts.partial,
                    strandRes.strands(),
                    strandRes.coverageUnknown());

            PracticeStatus practiceStatus;
            if (subjTotals.attemptCount() == 0) {
                practiceStatus = PracticeStatus.UNPRACTICED;
            } else if (subjLabel.isEligible()) {
                practiceStatus = PracticeStatus.PRACTICED;
            } else {
                practiceStatus = PracticeStatus.NOT_ENOUGH_SAMPLE;
            }

            boolean subjLevelEligible = LabelRules.isSubjectLevelEligible(
                    subjTotals.attemptCount(), subjCounts.questions, subjCounts.attempts);
            LevelView subjLevel = ExamLevelCalculator.levelView(
                    subjLevelEligible, subjCounts.correct, subjCounts.questions);
            PracticePlan subjPlan = PracticePlanCalculator.forLabel(subjLabel);

            subjectRows.add(new SubjectRow(
                    subjId,
                    info.code(),
                    info.nameVi(),
                    info.nameEn(),
                    mandatory,
                    practiceStatus,
                    subjTotals,
                    subjCounts.questions,
                    subjCounts.attempts,
                    subjCounts.correct,
                    subjCounts.partial,
                    subjCounts.wrong,
                    subjLabel,
                    strandRes.strands(),
                    strandRes.coverageUnknown(),
                    subjLevel,
                    subjPlan));

            Map<UUID, List<LabelSample.SampleItem>> topicsSampleMap = labelSample.topicsForSubject(subjId);
            Set<UUID> allTopicIds = new TreeSet<>(topicsSampleMap.keySet());
            if (!scope.isWholeExam() && subjId.equals(scope.subjectItemId())) {
                allTopicIds.addAll(metrics.byTopicInSubject().keySet());
            }

            List<FocusList.EvaluatedTopic> evaluatedTopics = new ArrayList<>();
            for (UUID topicId : allTopicIds) {
                List<LabelSample.SampleItem> tSample = topicsSampleMap.getOrDefault(topicId, List.of());
                SampleCounts tCounts = countSample(tSample);
                KnowledgeNode tNode = labelSample.topicNode(topicId);
                if (tNode == null) {
                    tNode = metrics.discoveredTopicNodes().get(topicId);
                }
                KnowledgeNode chapterNode = labelSample.chapterOfTopic(topicId);
                if (chapterNode == null) {
                    chapterNode = metrics.discoveredTopicChapters().get(topicId);
                }

                AttemptMetrics.Totals tTotals = !scope.isWholeExam()
                        ? metrics.byTopicInSubject().getOrDefault(topicId, AttemptMetrics.Totals.EMPTY)
                        : AttemptMetrics.Totals.EMPTY;
                int topicAttemptPresence = !scope.isWholeExam()
                        ? Math.max(tTotals.attemptCount(), tCounts.attempts)
                        : tCounts.attempts;

                Label tLabel = LabelRules.evaluateTopic(
                        topicAttemptPresence, tCounts.questions, tCounts.attempts, tCounts.correct, tCounts.partial);

                List<LabelSample.SampleItem> sortedBasis = sortBasis(tSample);
                evaluatedTopics.add(new FocusList.EvaluatedTopic(
                        subjId,
                        info.code(),
                        info.nameVi(),
                        info.nameEn(),
                        topicId,
                        tNode != null ? tNode.code() : null,
                        tNode != null ? tNode.nameVi() : null,
                        tNode != null ? tNode.nameEn() : null,
                        tLabel,
                        tCounts.questions,
                        tCounts.attempts,
                        tCounts.correct,
                        tCounts.partial,
                        tCounts.wrong,
                        sortedBasis));

                if (!scope.isWholeExam() && subjId.equals(scope.subjectItemId())) {
                    LevelView tLevel = ExamLevelCalculator.levelView(
                            tLabel.isEligible(), tCounts.correct, tCounts.questions);
                    PracticePlan tPlan = PracticePlanCalculator.forLabel(tLabel);
                    singleSubjectTopicRows.add(new TopicRow(
                            topicId,
                            tNode != null ? tNode.code() : null,
                            tNode != null ? tNode.nameVi() : null,
                            tNode != null ? tNode.nameEn() : null,
                            chapterNode != null ? chapterNode.id() : null,
                            chapterNode != null ? chapterNode.nameVi() : null,
                            chapterNode != null ? chapterNode.nameEn() : null,
                            tTotals,
                            tCounts.questions,
                            tCounts.attempts,
                            tCounts.correct,
                            tCounts.partial,
                            tCounts.wrong,
                            tLabel,
                            sortedBasis,
                            tLevel,
                            tPlan));
                }
            }

            evaluatedSubjects.add(new FocusList.EvaluatedSubject(
                    subjId,
                    info.code(),
                    info.nameVi(),
                    info.nameEn(),
                    subjLabel,
                    subjCounts.questions,
                    subjCounts.attempts,
                    subjCounts.correct,
                    subjCounts.partial,
                    subjCounts.wrong,
                    sortBasis(subjSample),
                    evaluatedTopics));
        }

        FocusList.Result focusResult = scope.isWholeExam()
                ? FocusList.buildWholeExam(evaluatedSubjects)
                : FocusList.buildSingleSubject(evaluatedSubjects.getFirst());

        List<FocusItemView> focusItemViews = focusResult.focusItems().stream()
                .map(fi -> new FocusItemView(
                        fi,
                        ExamLevelCalculator.levelView(true, fi.sampleCorrectCount(), fi.sampleQuestionCount()),
                        PracticePlanCalculator.forFocusItem(
                                fi.sampleItems(),
                                levels,
                                questionTypeStatsBySubject.getOrDefault(fi.subjectItemId(), List.of()))))
                .toList();

        List<StrengthItemView> strengthItemViews = focusResult.strengthItems().stream()
                .map(si -> new StrengthItemView(
                        si,
                        ExamLevelCalculator.levelView(true, si.sampleCorrectCount(), si.sampleQuestionCount())))
                .toList();

        Label scopeLabel = scope.isWholeExam() ? null : subjectRows.getFirst().label();

        List<ProgressPoint> progressPoints = ProgressCalculator.compute(
                attempts, scope.subjectItemId(), rangeFrom, effectiveAncestry, reqGroups, subjects);
        StabilityTrendCalculator.Result stabilityTrend = StabilityTrendCalculator.compute(progressPoints);

        List<AnalysisNotice> notices = buildNotices(scope, metrics.overall(), subjectRows, scopeLabel, focusResult);

        List<LabelSample.SampleItem> validBasisItems = scope.isWholeExam()
                ? sortBasis(labelSample.allItems())
                : sortBasis(labelSample.forSubject(scope.subjectItemId()));

        Set<UUID> reviewableAttemptIds = new LinkedHashSet<>();
        for (AttemptFact attempt : metrics.attemptsInScope()) {
            reviewableAttemptIds.add(attempt.attemptId());
        }
        for (LabelSample.SampleItem item : validBasisItems) {
            reviewableAttemptIds.add(item.answer().attemptId());
        }

        LevelView scopeLevel = scope.isWholeExam() ? null : subjectRows.getFirst().level();
        ExamLevel examLevel = scope.isWholeExam() ? ExamLevelCalculator.compute(subjectRows) : null;
        List<QuestionTypeStats.Row> scopeQuestionTypeStats = scope.isWholeExam()
                ? null
                : questionTypeStatsBySubject.getOrDefault(scope.subjectItemId(), List.of());
        List<DifficultyStats.Row> scopeDifficultyStats = scope.isWholeExam()
                ? null
                : DifficultyStats.compute(labelSample.forSubject(scope.subjectItemId()), levels);
        PracticePlan scopePracticePlan = scope.isWholeExam() ? null : subjectRows.getFirst().practicePlan();

        Map<UUID, List<LabelSample.SampleItem>> subjectBasisById = new HashMap<>(evaluatedSubjects.size() * 2);
        for (FocusList.EvaluatedSubject es : evaluatedSubjects) {
            subjectBasisById.put(es.subjectItemId(), es.sampleItems());
        }
        PreliminarySelection.Result preliminary = scope.isWholeExam()
                ? PreliminarySelection.selectWholeExam(
                        metrics.overall().attemptCount(), subjectRows, subjectBasisById, focusResult)
                : PreliminarySelection.selectSingleSubject(
                        metrics.overall().attemptCount(), subjectRows.getFirst(), singleSubjectTopicRows, focusResult);

        String inputDigest = computeInputDigest(
                ownerId,
                scope,
                rangeFrom,
                attempts,
                effectiveAncestry,
                scopeVersions,
                reqGroups,
                mandatoryCodes,
                validBasisItems,
                levels);

        return new AnalysisResult(
                scope,
                rangeFrom,
                LabelRules.RULE_VERSION,
                inputDigest,
                metrics.overall(),
                scopeLabel,
                metrics.fullExamScores(),
                List.copyOf(subjectRows),
                List.copyOf(singleSubjectTopicRows),
                focusResult,
                focusItemViews,
                strengthItemViews,
                progressPoints,
                notices,
                List.copyOf(scopeVersions),
                strandsBySubject,
                validBasisItems,
                Set.copyOf(reviewableAttemptIds),
                scopeLevel,
                examLevel,
                scopeQuestionTypeStats,
                scopeDifficultyStats,
                stabilityTrend.stability(),
                stabilityTrend.trend(),
                scopePracticePlan,
                preliminary);
    }

    private static List<AnalysisNotice> buildNotices(
            AnalysisScope scope,
            AttemptMetrics.Totals overall,
            List<SubjectRow> subjectRows,
            Label scopeLabel,
            FocusList.Result focusResult) {
        List<AnalysisNotice> notices = new ArrayList<>();
        if (overall.attemptCount() == 0) {
            notices.add(new AnalysisNotice(AnalysisNotice.Code.NO_SCORED_ATTEMPTS, Map.of()));
            return List.copyOf(notices);
        }

        if (scope.isWholeExam()) {
            List<SubjectRow> unpracticedMandatory = subjectRows.stream()
                    .filter(r -> r.mandatory() && r.practiceStatus() == PracticeStatus.UNPRACTICED)
                    .toList();
            List<SubjectRow> practiced = subjectRows.stream()
                    .filter(r -> r.practiceStatus() != PracticeStatus.UNPRACTICED)
                    .toList();
            if (!unpracticedMandatory.isEmpty() && !practiced.isEmpty()) {
                notices.add(new AnalysisNotice(
                        AnalysisNotice.Code.PARTIAL_SUBJECTS_PRACTICED,
                        Map.of(
                                "examKindCode", scope.examKindCode(),
                                "practicedSubjectCodes", practiced.stream().map(SubjectRow::subjectCode).toList(),
                                "practicedSubjectNamesVi", practiced.stream().map(SubjectRow::subjectNameVi).toList(),
                                "practicedSubjectNamesEn", practiced.stream().map(r -> r.subjectNameEn() != null ? r.subjectNameEn() : r.subjectNameVi()).toList(),
                                "unpracticedMandatoryCodes", unpracticedMandatory.stream().map(SubjectRow::subjectCode).toList())));
            }
            boolean anyEligible = subjectRows.stream().anyMatch(r -> r.label().isEligible());
            if (!anyEligible) {
                notices.add(new AnalysisNotice(
                        AnalysisNotice.Code.NOT_ENOUGH_DATA,
                        Map.of("eligibleSubjectCount", 0)));
            } else if (focusResult.focusItems().isEmpty()) {
                notices.add(new AnalysisNotice(AnalysisNotice.Code.NO_HIGHLIGHT_NEEDS_WORK, Map.of()));
            }
        } else {
            if (scopeLabel instanceof Label.NotEnough notEnough) {
                Label.MissingReason m = notEnough.missing();
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("sampleQuestions", m.sampleQuestions());
                params.put("requiredQuestions", m.requiredQuestions());
                params.put("missingQuestions", m.missingQuestions());
                params.put("sampleAttempts", m.sampleAttempts());
                params.put("requiredAttempts", m.requiredAttempts());
                params.put("missingAttempts", m.missingAttempts());
                params.put("coverageUnknown", m.coverageUnknown());
                params.put("missingStrandCount", m.missingStrands().size());
                notices.add(new AnalysisNotice(AnalysisNotice.Code.NOT_ENOUGH_DATA, params));
            } else if (focusResult.focusItems().isEmpty()) {
                notices.add(new AnalysisNotice(AnalysisNotice.Code.NO_HIGHLIGHT_NEEDS_WORK, Map.of()));
            }
        }

        return List.copyOf(notices);
    }

    private static List<LabelSample.SampleItem> sortBasis(List<LabelSample.SampleItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<LabelSample.SampleItem> copy = new ArrayList<>(items);
        copy.sort(BASIS_DISPLAY_ORDER);
        return List.copyOf(copy);
    }

    private static int outcomePriority(ItemOutcome outcome) {
        return switch (outcome) {
            case WRONG -> 0;
            case PARTIAL -> 1;
            case BLANK -> 2;
            case CORRECT -> 3;
            case PENDING_REVIEW -> 4;
        };
    }

    private record SampleCounts(int questions, int attempts, int correct, int partial, int wrong) {}

    private static SampleCounts countSample(List<LabelSample.SampleItem> items) {
        if (items == null || items.isEmpty()) {
            return new SampleCounts(0, 0, 0, 0, 0);
        }
        int correct = 0;
        int partial = 0;
        int wrong = 0;
        Set<UUID> attempts = new HashSet<>();
        for (LabelSample.SampleItem item : items) {
            attempts.add(item.answer().attemptId());
            switch (item.answer().outcome()) {
                case CORRECT -> correct++;
                case PARTIAL -> partial++;
                case WRONG -> wrong++;
                case BLANK, PENDING_REVIEW -> {}
            }
        }
        return new SampleCounts(items.size(), attempts.size(), correct, partial, wrong);
    }

    private static String computeInputDigest(
            UUID ownerId,
            AnalysisScope scope,
            Instant rangeFrom,
            List<AttemptFact> attempts,
            KnowledgeAncestry ancestry,
            Set<ExamVersionKey> scopeVersions,
            List<RequiredGroupDef> requiredGroups,
            List<String> mandatoryCodes,
            List<LabelSample.SampleItem> validBasisItems,
            Map<UUID, LevelRef> questionLevels) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            ByteBuffer buf = ByteBuffer.allocate(24);
            updateInt(md, buf, LabelRules.RULE_VERSION);
            updateUuid(md, buf, ownerId);
            updateStr(md, scope.examKindCode());
            updateUuid(md, buf, scope.subjectItemId());
            updateStr(md, scope.range().name());
            updateLong(md, buf, rangeFrom != null ? rangeFrom.toEpochMilli() : Long.MIN_VALUE);

            List<AttemptFact> sortedAttempts = new ArrayList<>(attempts);
            sortedAttempts.sort(Comparator.comparing(AttemptFact::attemptId));
            for (AttemptFact a : sortedAttempts) {
                updateUuid(md, buf, a.attemptId());
                updateUuid(md, buf, a.examId());
                updateInt(md, buf, a.examVersionNo());
                updateStr(md, a.scope());
                updateUuid(md, buf, a.subjectItemId());
                updateInt(md, buf, a.state().ordinal());
                updateLong(md, buf, a.finishedAt().toEpochMilli());
                updateStr(md, a.displayScore() != null ? a.displayScore().toPlainString() : "");
                updateStr(md, a.scaleMax() != null ? a.scaleMax().toPlainString() : "");
                List<AnswerFact> sortedItems = new ArrayList<>(a.items());
                sortedItems.sort(Comparator.comparing(AnswerFact::itemId));
                for (AnswerFact i : sortedItems) {
                    updateUuid(md, buf, i.itemId());
                    updateUuid(md, buf, i.questionId());
                    updateInt(md, buf, i.questionVersionNo());
                    updateInt(md, buf, QuestionTypeStats.tieBreakRank(i.questionType()));
                    updateUuid(md, buf, i.subjectItemId());
                    updateInt(md, buf, i.outcome().ordinal());
                    updateLong(md, buf, i.effectiveAnsweredAt().toEpochMilli());
                    List<UUID> mapids = i.issuedMapidIds();
                    if (mapids.size() == 1) {
                        updateUuid(md, buf, mapids.getFirst());
                    } else if (mapids.size() > 1) {
                        List<UUID> copy = new ArrayList<>(mapids);
                        copy.sort(Comparator.naturalOrder());
                        for (UUID m : copy) {
                            updateUuid(md, buf, m);
                        }
                    }
                    md.update((byte) 0x1F);
                }
                md.update((byte) 0x1E);
            }

            Map<UUID, List<KnowledgeNode>> sortedAncestry = new TreeMap<>(ancestry.asMap());
            for (Map.Entry<UUID, List<KnowledgeNode>> e : sortedAncestry.entrySet()) {
                updateUuid(md, buf, e.getKey());
                for (KnowledgeNode n : e.getValue()) {
                    updateUuid(md, buf, n.id());
                    updateInt(md, buf, n.depth());
                }
                md.update((byte) 0x1D);
            }

            List<RequiredGroupDef> sortedGroups = requiredGroups.stream()
                    .filter(g -> scopeVersions.contains(g.examVersionKey()))
                    .sorted(Comparator
                            .comparing(RequiredGroupDef::examVersionKey)
                            .thenComparing(RequiredGroupDef::subjectCode)
                            .thenComparing(g -> StrandResolver.canonicalKey(g.nodeIds())))
                    .toList();
            for (RequiredGroupDef g : sortedGroups) {
                updateUuid(md, buf, g.examId());
                updateInt(md, buf, g.versionNo());
                updateStr(md, g.subjectCode());
                updateStr(md, StrandResolver.canonicalKey(g.nodeIds()));
            }

            mandatoryCodes.stream().sorted().forEach(c -> updateStr(md, c));

            if (!questionLevels.isEmpty() && !validBasisItems.isEmpty()) {
                List<UUID> leveledQuestionIds = new ArrayList<>();
                Set<UUID> seen = new HashSet<>();
                for (LabelSample.SampleItem item : validBasisItems) {
                    UUID qid = item.answer().questionId();
                    if (questionLevels.containsKey(qid) && seen.add(qid)) {
                        leveledQuestionIds.add(qid);
                    }
                }
                leveledQuestionIds.sort(Comparator.naturalOrder());
                for (UUID questionId : leveledQuestionIds) {
                    LevelRef ref = questionLevels.get(questionId);
                    updateUuid(md, buf, questionId);
                    updateUuid(md, buf, ref.itemId());
                    updateStr(md, DifficultyStats.normalizeLevelCode(ref));
                    md.update((byte) 0x1C);
                }
            }

            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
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

    private static void updateStr(MessageDigest md, String s) {
        if (s != null && !s.isEmpty()) {
            md.update(s.getBytes(StandardCharsets.UTF_8));
        }
        md.update((byte) 0);
    }
}
