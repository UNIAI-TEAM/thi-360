package vn.unicom.thi360.attempt.analysis.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisBasisItem;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisDifficultyStat;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisExamLevel;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisFilters;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisFocusItem;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisFullScore;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisKindOption;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisLabel;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisLevelView;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisMilestone;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisMissingStrand;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisMissingStrandRef;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisMissingSubject;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisNotice;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisPracticePlan;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisProgressPoint;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisQuestionTypeStat;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisStability;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisStrand;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisStrengthItem;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisSubjectOption;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisSubjectRow;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisSuggestion;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisSuggestions;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisSummary;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisTopicRow;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse.PracticeAnalysisTrend;
import vn.unicom.thi360.attempt.analysis.domain.AnalysisNotice;
import vn.unicom.thi360.attempt.analysis.domain.AnalysisRange;
import vn.unicom.thi360.attempt.analysis.domain.AnswerFact;
import vn.unicom.thi360.attempt.analysis.domain.AttemptFact;
import vn.unicom.thi360.attempt.analysis.domain.AttemptMetrics;
import vn.unicom.thi360.attempt.analysis.domain.DifficultyStats;
import vn.unicom.thi360.attempt.analysis.domain.ExamLevelCalculator;
import vn.unicom.thi360.attempt.analysis.domain.FocusList;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.analysis.domain.Label;
import vn.unicom.thi360.attempt.analysis.domain.LabelRules;
import vn.unicom.thi360.attempt.analysis.domain.LabelSample;
import vn.unicom.thi360.attempt.analysis.domain.LevelView;
import vn.unicom.thi360.attempt.analysis.domain.PracticeAnalysisEngine;
import vn.unicom.thi360.attempt.analysis.domain.PracticePlan;
import vn.unicom.thi360.attempt.analysis.domain.PracticePlanCalculator;
import vn.unicom.thi360.attempt.analysis.domain.PreliminarySelection;
import vn.unicom.thi360.attempt.analysis.domain.ProgressCalculator.SubjectInfo;
import vn.unicom.thi360.attempt.analysis.domain.ProgressPoint;
import vn.unicom.thi360.attempt.analysis.domain.QuestionTypeStats;
import vn.unicom.thi360.attempt.analysis.domain.RequiredGroupDef;
import vn.unicom.thi360.attempt.analysis.domain.Stability;
import vn.unicom.thi360.attempt.analysis.domain.StabilityTrendCalculator;
import vn.unicom.thi360.attempt.analysis.domain.Strand;
import vn.unicom.thi360.attempt.analysis.domain.Trend;
import vn.unicom.thi360.attempt.analysis.infrastructure.PracticeAnalysisRepository;
import vn.unicom.thi360.attempt.analysis.infrastructure.PracticeAnalysisRepository.KindOptionRow;
import vn.unicom.thi360.attempt.analysis.infrastructure.PracticeAnalysisRepository.PersistedRun;
import vn.unicom.thi360.attempt.analysis.suggestion.PracticeSuggestion;
import vn.unicom.thi360.attempt.analysis.suggestion.PracticeSuggestionService;
import vn.unicom.thi360.attempt.application.AttemptAccessGate;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.spi.EntitlementBenefits;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.RequiredGroup;
import vn.unicom.thi360.exam.spi.PublishedExamPort.VersionKey;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup.LevelRef;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.ValidationException;

@Service
public class PracticeAnalysisService implements PracticeAnalysisPort {

    private static final int MAX_HTTP_BASIS_ITEMS = 20;

    private final AttemptAccessGate accessGate;
    private final UserDirectory userDirectory;
    private final PracticeAnalysisRepository repository;
    private final CatalogLookup catalogLookup;
    private final PublishedExamPort publishedExamPort;
    private final EntitlementPort entitlementPort;
    private final QuestionLevelLookup questionLevelLookup;
    private final PracticeSuggestionService suggestionService;
    private final Clock clock;

    public PracticeAnalysisService(
            AttemptAccessGate accessGate,
            UserDirectory userDirectory,
            PracticeAnalysisRepository repository,
            CatalogLookup catalogLookup,
            PublishedExamPort publishedExamPort,
            EntitlementPort entitlementPort,
            QuestionLevelLookup questionLevelLookup,
            PracticeSuggestionService suggestionService,
            Clock clock) {
        this.accessGate = Objects.requireNonNull(accessGate);
        this.userDirectory = Objects.requireNonNull(userDirectory);
        this.repository = Objects.requireNonNull(repository);
        this.catalogLookup = Objects.requireNonNull(catalogLookup);
        this.publishedExamPort = Objects.requireNonNull(publishedExamPort);
        this.entitlementPort = Objects.requireNonNull(entitlementPort);
        this.questionLevelLookup = Objects.requireNonNull(questionLevelLookup);
        this.suggestionService = Objects.requireNonNull(suggestionService);
        this.clock = Objects.requireNonNull(clock);
    }

    public PracticeAnalysisResponse getForCurrentLearner(String kind, UUID subjectItemId, String rangeRaw) {
        UUID ownerId = accessGate.requireLearner();
        return getForOwner(ownerId, kind, subjectItemId, rangeRaw);
    }

    public PracticeAnalysisResponse getForAdminUser(UUID userId, String kind, UUID subjectItemId, String rangeRaw) {
        Objects.requireNonNull(userId, "userId must not be null");
        userDirectory.findDetailById(userId)
                .filter(u -> !u.platformAdmin() && !"PROVISIONING".equals(u.status()))
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        return getForOwner(userId, kind, subjectItemId, rangeRaw);
    }

    private PracticeAnalysisResponse getForOwner(UUID ownerId, String kind, UUID subjectItemId, String rangeRaw) {
        AnalysisRange range = parseRange(rangeRaw);
        Instant now = Instant.now(clock);

        List<KindOptionRow> validKinds = repository.findValidExamKinds(ownerId);
        Map<String, CatalogItemView> examKindsByCode = indexGroupByCode("EXAM");
        List<PracticeAnalysisKindOption> availableKinds = validKinds.stream()
                .map(row -> {
                    CatalogItemView item = examKindsByCode.get(row.examKindCode().trim().toUpperCase(Locale.ROOT));
                    return new PracticeAnalysisKindOption(
                            row.examKindCode(),
                            item != null ? item.nameVi() : row.examKindCode(),
                            item != null && item.nameEn() != null ? item.nameEn() : row.examKindCode(),
                            row.latestFinishedAt());
                })
                .toList();

        boolean explicitKind = kind != null && !kind.isBlank();
        String selectedKind = explicitKind
                ? kind.trim().toUpperCase(Locale.ROOT)
                : (validKinds.isEmpty() ? null : validKinds.getFirst().examKindCode());
        UUID effectiveSubjectId = explicitKind ? subjectItemId : null;

        if (explicitKind
                && !examKindsByCode.containsKey(selectedKind)
                && validKinds.stream().noneMatch(r -> selectedKind.equalsIgnoreCase(r.examKindCode()))) {
            throw new NotFoundException("EXAM_KIND_NOT_FOUND", null);
        }

        if (selectedKind == null) {
            StabilityTrendCalculator.Result emptySt = StabilityTrendCalculator.empty();
            return new PracticeAnalysisResponse(
                    null,
                    LabelRules.RULE_VERSION,
                    now,
                    range.fromInstant(now),
                    new PracticeAnalysisFilters(null, null, range.name(), List.of(), List.of()),
                    new PracticeAnalysisSummary(0, 0, 0, 0, 0, 0, 0, null, null),
                    null,
                    false,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(new PracticeAnalysisNotice(AnalysisNotice.Code.NO_SCORED_ATTEMPTS.name(), Map.of())),
                    null,
                    null,
                    null,
                    null,
                    toStabilityDto(emptySt.stability()),
                    toTrendDto(emptySt.trend()),
                    null);
        }

        Map<UUID, SubjectInfo> subjectDir = loadSubjectDirectory();
        if (effectiveSubjectId != null && !subjectDir.containsKey(effectiveSubjectId)) {
            throw new NotFoundException("SUBJECT_NOT_FOUND", null);
        }

        var scope = new vn.unicom.thi360.attempt.analysis.domain.AnalysisScope(selectedKind, effectiveSubjectId, range);
        ComputedRun computed = computeAndPersist(ownerId, scope, now, subjectDir);

        Set<UUID> availableSubjectIds = new LinkedHashSet<>();
        for (AttemptFact attempt : computed.allAttemptsForKind()) {
            availableSubjectIds.addAll(attempt.inScopeSubjectItemIds());
        }
        if (effectiveSubjectId != null) {
            availableSubjectIds.add(effectiveSubjectId);
        }
        List<PracticeAnalysisSubjectOption> availableSubjects = availableSubjectIds.stream()
                .map(id -> subjectDir.getOrDefault(id, new SubjectInfo(id, "", "", "")))
                .sorted(Comparator.comparing(SubjectInfo::code).thenComparing(SubjectInfo::id))
                .map(info -> new PracticeAnalysisSubjectOption(info.id(), info.code(), info.nameVi(), info.nameEn()))
                .toList();

        PracticeAnalysisEngine.AnalysisResult result = computed.result();
        List<FocusList.FocusItem> focusItems = result.focusResult().focusItems();
        Map<UUID, String> subjectCodeById = new HashMap<>(subjectDir.size() * 2);
        subjectDir.forEach((id, info) -> subjectCodeById.put(id, info.code()));
        List<PracticeSuggestion.Suggestions> suggestionsList =
                suggestionService.suggestForFocusItems(ownerId, selectedKind, focusItems, subjectCodeById);
        List<PracticeAnalysisFocusItem> focusDtos = new ArrayList<>(focusItems.size());
        for (int i = 0; i < focusItems.size(); i++) {
            focusDtos.add(toFocusDto(result.focusItems().get(i), suggestionsList.get(i)));
        }

        return new PracticeAnalysisResponse(
                computed.persisted().id(),
                result.ruleVersion(),
                computed.persisted().computedAt(),
                result.rangeFrom(),
                new PracticeAnalysisFilters(
                        selectedKind,
                        effectiveSubjectId,
                        range.name(),
                        availableKinds,
                        availableSubjects),
                toSummaryDto(result.summary()),
                result.scopeLabel() != null ? toLabelDto(result.scopeLabel()) : null,
                result.focusResult().crossSubjectPriorityEnabled(),
                focusDtos,
                result.strengthItems().stream().map(PracticeAnalysisService::toStrengthDto).toList(),
                result.progressPoints().stream().map(PracticeAnalysisService::toProgressDto).toList(),
                result.fullExamScores().stream().map(PracticeAnalysisService::toFullScoreDto).toList(),
                result.subjectRows().stream().map(PracticeAnalysisService::toSubjectRowDto).toList(),
                result.topicRows().stream().map(PracticeAnalysisService::toTopicRowDto).toList(),
                result.notices().stream()
                        .map(n -> new PracticeAnalysisNotice(n.code().name(), n.params()))
                        .toList(),
                toLevelDto(result.scopeLevel()),
                toExamLevelDto(result.examLevel()),
                result.questionTypeStats() != null
                        ? result.questionTypeStats().stream().map(PracticeAnalysisService::toQuestionTypeDto).toList()
                        : null,
                result.difficultyStats() != null
                        ? result.difficultyStats().stream().map(PracticeAnalysisService::toDifficultyDto).toList()
                        : null,
                toStabilityDto(result.stability()),
                toTrendDto(result.trend()),
                toPracticePlanDto(result.scopePracticePlan()));
    }

    @Override
    public AnalysisBasis basis(UUID ownerId, PracticeAnalysisPort.AnalysisScope spiScope) {
        Objects.requireNonNull(ownerId, "ownerId must not be null");
        Objects.requireNonNull(spiScope, "scope must not be null");
        var domainScope = new vn.unicom.thi360.attempt.analysis.domain.AnalysisScope(
                spiScope.examKindCode().trim().toUpperCase(Locale.ROOT),
                spiScope.subjectItemId(),
                AnalysisRange.valueOf(spiScope.range().name()));
        Instant now = Instant.now(clock);
        ComputedRun computed = computeAndPersist(ownerId, domainScope, now, null);
        PracticeAnalysisEngine.AnalysisResult result = computed.result();

        boolean hasBenefit = hasStrengthWeaknessBenefit(computed.allAttemptsForKind(), result.reviewableAttemptIds());

        List<StrandSummary> allStrands = new ArrayList<>();
        result.strandsBySubject().values().forEach(list -> {
            for (Strand strand : list) {
                allStrands.add(new StrandSummary(
                        strand.strandKey(),
                        strand.name(),
                        strand.source().name(),
                        strand.nodeIds(),
                        strand.sampleCount()));
            }
        });

        return new AnalysisBasis(
                computed.persisted().id(),
                result.ruleVersion(),
                result.inputDigest(),
                spiScope,
                result.rangeFrom(),
                computed.persisted().computedAt(),
                result.summary().attemptCount(),
                result.summary().countableCount(),
                result.summary().answeredCount(),
                result.summary().correctCount(),
                result.summary().partialCount(),
                result.summary().wrongCount(),
                result.summary().blankCount(),
                result.summary().completionRate(),
                result.summary().accuracyRate(),
                hasBenefit,
                result.focusResult().crossSubjectPriorityEnabled(),
                result.scopeLabel() != null ? toSpiLabel(result.scopeLabel()) : null,
                result.examVersions().stream()
                        .map(v -> new ExamVersionRef(v.examId(), v.versionNo()))
                        .toList(),
                allStrands,
                result.focusItems().stream().map(PracticeAnalysisService::toSpiFocus).toList(),
                result.strengthItems().stream().map(PracticeAnalysisService::toSpiStrength).toList(),
                result.validBasisItems().stream().map(PracticeAnalysisService::toSpiBasisItem).toList(),
                result.reviewableAttemptIds(),
                toSpiLevel(result.scopeLevel()),
                toSpiExamLevel(result.examLevel()),
                result.questionTypeStats() != null
                        ? result.questionTypeStats().stream().map(PracticeAnalysisService::toSpiQuestionType).toList()
                        : null,
                result.difficultyStats() != null
                        ? result.difficultyStats().stream().map(PracticeAnalysisService::toSpiDifficulty).toList()
                        : null,
                toSpiStability(result.stability()),
                toSpiTrend(result.trend()),
                toSpiPracticePlan(result.scopePracticePlan()),
                AnalysisMode.valueOf(result.preliminary().mode().name()),
                result.preliminary().targets().stream().map(PracticeAnalysisService::toSpiPreliminaryTarget).toList(),
                result.preliminary().missingUnits().stream().map(PracticeAnalysisService::toSpiMissingUnit).toList());
    }

    private record ComputedRun(
            PracticeAnalysisEngine.AnalysisResult result,
            PersistedRun persisted,
            List<AttemptFact> allAttemptsForKind,
            Map<UUID, SubjectInfo> subjectDirectory) {}

    private ComputedRun computeAndPersist(
            UUID ownerId,
            vn.unicom.thi360.attempt.analysis.domain.AnalysisScope scope,
            Instant now,
            Map<UUID, SubjectInfo> preloadedSubjects) {
        List<AttemptFact> allAttempts = repository.loadValidAttemptsWithItems(ownerId, scope.examKindCode());

        Instant rangeFrom = scope.range().fromInstant(now);
        Set<UUID> allMapidIds = new LinkedHashSet<>();
        Set<VersionKey> allVersionKeys = new LinkedHashSet<>();
        Set<UUID> answeredQuestionIds = new LinkedHashSet<>();
        for (AttemptFact attempt : allAttempts) {
            allVersionKeys.add(new VersionKey(attempt.examId(), attempt.examVersionNo()));
            for (AnswerFact item : attempt.items()) {
                allMapidIds.addAll(item.issuedMapidIds());
                if (item.isAnswered()
                        && (scope.isWholeExam() || scope.subjectItemId().equals(item.subjectItemId()))
                        && (rangeFrom == null || !item.effectiveAnsweredAt().isBefore(rangeFrom))) {
                    answeredQuestionIds.add(item.questionId());
                }
            }
        }

        Map<UUID, LevelRef> questionLevels = questionLevelLookup.levels(answeredQuestionIds);

        Map<UUID, List<CatalogLookup.CatalogNode>> rawAncestry = catalogLookup.ancestry(allMapidIds);
        Map<UUID, List<KnowledgeNode>> domainAncestryMap = new HashMap<>(rawAncestry.size() * 2);
        rawAncestry.forEach((nodeId, chain) -> domainAncestryMap.put(
                nodeId,
                chain.stream()
                        .map(n -> new KnowledgeNode(n.id(), n.code(), n.nameVi(), n.nameEn(), n.depth()))
                        .toList()));
        KnowledgeAncestry ancestry = new KnowledgeAncestry(domainAncestryMap);

        Map<VersionKey, List<RequiredGroup>> groupsByVersion = publishedExamPort.requiredGroups(allVersionKeys);
        List<RequiredGroupDef> requiredGroups = new ArrayList<>();
        groupsByVersion.values().forEach(list -> {
            for (RequiredGroup g : list) {
                requiredGroups.add(new RequiredGroupDef(
                        g.examId(), g.versionNo(), g.subjectCode(), g.name(), g.nodeIds()));
            }
        });

        List<String> mandatorySubjectCodes = publishedExamPort.mandatorySubjectCodes(scope.examKindCode());
        Map<UUID, SubjectInfo> subjectDirectory =
                preloadedSubjects != null ? preloadedSubjects : loadSubjectDirectory();

        PracticeAnalysisEngine.AnalysisResult result = PracticeAnalysisEngine.analyze(
                ownerId,
                scope,
                now,
                allAttempts,
                ancestry,
                requiredGroups,
                mandatorySubjectCodes,
                subjectDirectory,
                questionLevels);

        PersistedRun persisted = persistRun(ownerId, result, now);
        return new ComputedRun(result, persisted, allAttempts, subjectDirectory);
    }

    private PersistedRun persistRun(UUID ownerId, PracticeAnalysisEngine.AnalysisResult result, Instant now) {
        var existing = repository.findRun(
                ownerId,
                result.scope().examKindCode(),
                result.scope().subjectItemId(),
                result.scope().range().name(),
                result.ruleVersion(),
                result.inputDigest());
        if (existing.isPresent()) {
            return existing.get();
        }

        Map<String, Object> thresholds = new LinkedHashMap<>();
        thresholds.put("topicMinQuestions", LabelRules.TOPIC_MIN_QUESTIONS);
        thresholds.put("topicMinAttempts", LabelRules.TOPIC_MIN_ATTEMPTS);
        thresholds.put("subjectMinQuestions", LabelRules.SUBJECT_MIN_QUESTIONS);
        thresholds.put("subjectMinAttempts", LabelRules.SUBJECT_MIN_ATTEMPTS);
        thresholds.put("strandMinQuestions", LabelRules.STRAND_MIN_QUESTIONS);
        thresholds.put("chapterStrandMinShare", LabelRules.CHAPTER_STRAND_MIN_SHARE);
        thresholds.put("questionTypeMinQuestions", LabelRules.QUESTION_TYPE_MIN_QUESTIONS);
        thresholds.put("difficultyMinQuestions", LabelRules.DIFFICULTY_MIN_QUESTIONS);
        thresholds.put("strengthLower", LabelRules.STRENGTH_LOWER_THRESHOLD);
        thresholds.put("needsWorkUpper", LabelRules.NEEDS_WORK_UPPER_THRESHOLD);
        thresholds.put("wilsonZ", 1.959964);
        thresholds.put("stabilityMinAttempts", StabilityTrendCalculator.STABILITY_MIN_ATTEMPTS);
        thresholds.put("stabilitySteadyMax", StabilityTrendCalculator.STABILITY_STEADY_MAX);
        thresholds.put("stabilityVariableMax", StabilityTrendCalculator.STABILITY_VARIABLE_MAX);
        thresholds.put("trendMinAttempts", StabilityTrendCalculator.TREND_MIN_ATTEMPTS);
        thresholds.put("trendDeltaThreshold", StabilityTrendCalculator.TREND_DELTA_THRESHOLD);
        thresholds.put("practicePlanQuestions", PracticePlanCalculator.DEFAULT_PRACTICE_QUESTIONS);
        thresholds.put("practicePlanMaxTypes", PracticePlanCalculator.MAX_PRACTICE_QUESTION_TYPES);
        thresholds.put("practicePlanMinLevelQuestions", PracticePlanCalculator.MIN_LEVEL_SAMPLE_QUESTIONS);

        List<Map<String, Object>> examVersionsPayload = result.examVersions().stream()
                .map(v -> Map.<String, Object>of("examId", v.examId().toString(), "versionNo", v.versionNo()))
                .toList();

        Map<String, Object> strandsPayload = new LinkedHashMap<>();
        result.strandsBySubject().forEach((subjId, strands) -> strandsPayload.put(
                subjId.toString(),
                strands.stream()
                        .map(s -> Map.<String, Object>of(
                                "strandKey", s.strandKey(),
                                "name", s.name(),
                                "source", s.source().name(),
                                "sampleCount", s.sampleCount(),
                                "requiredCount", s.requiredCount()))
                        .toList()));

        List<String> basisPayload = result.validBasisItems().stream()
                .map(item -> item.answer().itemId().toString())
                .toList();

        Map<String, Object> labelsPayload = new LinkedHashMap<>();
        for (PracticeAnalysisEngine.SubjectRow row : result.subjectRows()) {
            labelsPayload.put("subject:" + row.subjectItemId(), row.label().code().name());
        }
        for (PracticeAnalysisEngine.TopicRow row : result.topicRows()) {
            labelsPayload.put("topic:" + row.topicItemId(), row.label().code().name());
        }
        if (result.scopeLevel() != null) {
            labelsPayload.put("scopeLevel", result.scopeLevel().code());
        }
        if (result.examLevel() != null) {
            labelsPayload.put("examLevel", result.examLevel().level().code());
        }
        if (result.stability() != null) {
            labelsPayload.put("stability", result.stability().code());
        }
        if (result.trend() != null) {
            labelsPayload.put("trend", result.trend().code());
        }
        if (result.questionTypeStats() != null) {
            for (QuestionTypeStats.Row row : result.questionTypeStats()) {
                labelsPayload.put("questionType:" + row.questionType().name(), row.level().code());
            }
        }
        if (result.difficultyStats() != null) {
            for (DifficultyStats.Row row : result.difficultyStats()) {
                labelsPayload.put("difficulty:" + row.levelCode(), row.level().code());
            }
        }

        return repository.findOrInsertRun(
                ownerId,
                result.scope().examKindCode(),
                result.scope().subjectItemId(),
                result.scope().range().name(),
                result.ruleVersion(),
                result.inputDigest(),
                thresholds,
                examVersionsPayload,
                strandsPayload,
                basisPayload,
                labelsPayload,
                now);
    }

    private boolean hasStrengthWeaknessBenefit(List<AttemptFact> allAttempts, Set<UUID> scopeAttemptIds) {
        if (scopeAttemptIds.isEmpty()) {
            return false;
        }
        // Check one representative attempt per distinct grantId to avoid redundant lookups.
        Set<UUID> checkedGrants = new LinkedHashSet<>();
        for (AttemptFact attempt : allAttempts) {
            if (!scopeAttemptIds.contains(attempt.attemptId())) {
                continue;
            }
            if (!checkedGrants.add(attempt.grantId())) {
                continue;
            }
            try {
                EntitlementBenefits benefits = entitlementPort.benefitsOf(attempt.attemptId());
                if (benefits != null && Boolean.TRUE.equals(benefits.benefits().get("strengthWeakness"))) {
                    return true;
                }
            } catch (NotFoundException ignored) {
                // Synthetic attempts without entitlement_usage rows carry no AI benefit
            }
        }
        return false;
    }

    private Map<UUID, SubjectInfo> loadSubjectDirectory() {
        Map<UUID, SubjectInfo> map = new HashMap<>();
        for (CatalogItemView item : catalogLookup.listGroupItems("SUBJECT")) {
            map.put(item.id(), new SubjectInfo(item.id(), item.code(), item.nameVi(), item.nameEn()));
        }
        return map;
    }

    private Map<String, CatalogItemView> indexGroupByCode(String groupCode) {
        Map<String, CatalogItemView> map = new HashMap<>();
        for (CatalogItemView item : catalogLookup.listGroupItems(groupCode)) {
            if (item.code() != null) {
                map.put(item.code().trim().toUpperCase(Locale.ROOT), item);
            }
        }
        return map;
    }

    private static AnalysisRange parseRange(String raw) {
        try {
            return AnalysisRange.parseOrDefault(raw);
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("INVALID_ANALYSIS_RANGE", ex.getMessage(), List.of());
        }
    }

    private static PracticeAnalysisSummary toSummaryDto(AttemptMetrics.Totals t) {
        return new PracticeAnalysisSummary(
                t.attemptCount(),
                t.countableCount(),
                t.answeredCount(),
                t.correctCount(),
                t.partialCount(),
                t.wrongCount(),
                t.blankCount(),
                t.completionRate(),
                t.accuracyRate());
    }

    private static PracticeAnalysisLabel toLabelDto(Label label) {
        return switch (label) {
            case Label.NoData ignored -> new PracticeAnalysisLabel(
                    Label.Code.NO_DATA.name(), 0, 0, 0, 0, 0, 0, List.of(), false, null, null);
            case Label.NotEnough ne -> new PracticeAnalysisLabel(
                    Label.Code.NOT_ENOUGH.name(),
                    ne.missing().sampleQuestions(),
                    ne.missing().requiredQuestions(),
                    ne.missing().sampleAttempts(),
                    ne.missing().requiredAttempts(),
                    ne.missing().missingQuestions(),
                    ne.missing().missingAttempts(),
                    ne.missing().missingStrands().stream()
                            .map(ms -> new PracticeAnalysisMissingStrand(
                                    ms.strandKey(), ms.name(), ms.actualCount(), ms.requiredCount(), ms.missingCount()))
                            .toList(),
                    ne.missing().coverageUnknown(),
                    null,
                    null);
            case Label.Strength s -> new PracticeAnalysisLabel(
                    Label.Code.STRENGTH.name(), 0, 0, 0, 0, 0, 0, List.of(), false, s.wilsonLower(), s.wilsonUpper());
            case Label.NeedsWork nw -> new PracticeAnalysisLabel(
                    Label.Code.NEEDS_WORK.name(), 0, 0, 0, 0, 0, 0, List.of(), false, nw.wilsonLower(), nw.wilsonUpper());
            case Label.Neutral neu -> new PracticeAnalysisLabel(
                    Label.Code.NEUTRAL.name(), 0, 0, 0, 0, 0, 0, List.of(), false, neu.wilsonLower(), neu.wilsonUpper());
        };
    }

    private static PracticeAnalysisBasisItem toBasisDto(LabelSample.SampleItem item) {
        return new PracticeAnalysisBasisItem(
                item.answer().itemId(),
                item.answer().attemptId(),
                item.answer().questionId(),
                item.answer().outcome().name(),
                item.answer().effectiveAnsweredAt(),
                item.leaves().stream().map(KnowledgeNode::nameVi).filter(Objects::nonNull).toList(),
                item.leaves().stream()
                        .map(n -> n.nameEn() != null ? n.nameEn() : n.nameVi())
                        .filter(Objects::nonNull)
                        .toList());
    }

    private static PracticeAnalysisFocusItem toFocusDto(
            PracticeAnalysisEngine.FocusItemView view, PracticeSuggestion.Suggestions suggestions) {
        FocusList.FocusItem item = view.item();
        return new PracticeAnalysisFocusItem(
                item.kind().name(),
                item.subjectItemId(),
                item.subjectCode(),
                item.subjectNameVi(),
                item.subjectNameEn(),
                item.subjectLabelCode() != null ? item.subjectLabelCode().name() : null,
                item.topicItemId(),
                item.topicCode(),
                item.topicNameVi(),
                item.topicNameEn(),
                toLabelDto(item.label()),
                item.sampleQuestionCount(),
                item.sampleAttemptCount(),
                item.sampleCorrectCount(),
                item.samplePartialCount(),
                item.sampleWrongCount(),
                item.sampleItems().stream()
                        .limit(MAX_HTTP_BASIS_ITEMS)
                        .map(PracticeAnalysisService::toBasisDto)
                        .toList(),
                toSuggestionsDto(suggestions),
                toLevelDto(view.level()),
                toPracticePlanDto(view.practicePlan()));
    }

    private static PracticeAnalysisSuggestions toSuggestionsDto(PracticeSuggestion.Suggestions suggestions) {
        return switch (suggestions) {
            case PracticeSuggestion.Suggestions.Exams exams -> new PracticeAnalysisSuggestions(
                    "EXAMS",
                    exams.items().stream()
                            .map(s -> new PracticeAnalysisSuggestion(
                                    s.entitlementId(),
                                    s.examId(),
                                    s.title(),
                                    s.scope().name(),
                                    s.remainingAttempts(),
                                    s.expiresAt(),
                                    s.attemptsTaken()))
                            .toList(),
                    null);
            case PracticeSuggestion.Suggestions.Storefront sf ->
                    new PracticeAnalysisSuggestions("STOREFRONT", null, sf.storefrontKind());
        };
    }

    private static PracticeAnalysisStrengthItem toStrengthDto(PracticeAnalysisEngine.StrengthItemView view) {
        FocusList.StrengthItem item = view.item();
        return new PracticeAnalysisStrengthItem(
                item.kind().name(),
                item.subjectItemId(),
                item.subjectCode(),
                item.subjectNameVi(),
                item.subjectNameEn(),
                item.topicItemId(),
                item.topicCode(),
                item.topicNameVi(),
                item.topicNameEn(),
                toLabelDto(item.label()),
                item.sampleQuestionCount(),
                item.sampleAttemptCount(),
                item.sampleCorrectCount(),
                toLevelDto(view.level()));
    }

    private static PracticeAnalysisMilestone toMilestoneDto(ProgressPoint.LabelMilestone m) {
        return new PracticeAnalysisMilestone(
                m.targetKind().name(),
                m.targetId(),
                m.targetCode(),
                m.targetNameVi(),
                m.targetNameEn(),
                m.fromLabel().name(),
                m.toLabel().name());
    }

    private static PracticeAnalysisProgressPoint toProgressDto(ProgressPoint p) {
        return new PracticeAnalysisProgressPoint(
                p.attemptId(),
                p.examId(),
                p.examName(),
                p.attemptScope(),
                p.finishedAt(),
                p.countableCount(),
                p.answeredCount(),
                p.correctCount(),
                p.partialCount(),
                p.wrongCount(),
                p.blankCount(),
                p.completionRate(),
                p.accuracyRate(),
                p.noAnsweredItems(),
                p.fullExamScore(),
                p.fullExamScaleMax(),
                p.milestones().stream().map(PracticeAnalysisService::toMilestoneDto).toList(),
                p.topicMilestones().stream().map(PracticeAnalysisService::toMilestoneDto).toList());
    }

    private static PracticeAnalysisFullScore toFullScoreDto(AttemptMetrics.FullExamScore s) {
        return new PracticeAnalysisFullScore(
                s.attemptId(), s.examId(), s.examName(), s.finishedAt(), s.displayScore(), s.scaleMax());
    }

    private static PracticeAnalysisSubjectRow toSubjectRowDto(PracticeAnalysisEngine.SubjectRow row) {
        AttemptMetrics.Totals t = row.attemptTotals();
        return new PracticeAnalysisSubjectRow(
                row.subjectItemId(),
                row.subjectCode(),
                row.subjectNameVi(),
                row.subjectNameEn(),
                row.mandatory(),
                row.practiceStatus().name(),
                t.attemptCount(),
                t.countableCount(),
                t.answeredCount(),
                t.correctCount(),
                t.partialCount(),
                t.wrongCount(),
                t.blankCount(),
                t.completionRate(),
                t.accuracyRate(),
                row.sampleQuestionCount(),
                row.sampleAttemptCount(),
                toLabelDto(row.label()),
                row.strands().stream()
                        .map(s -> new PracticeAnalysisStrand(
                                s.strandKey(), s.name(), s.source().name(), s.sampleCount(), s.requiredCount(), s.isCovered()))
                        .toList(),
                toLevelDto(row.level()),
                toPracticePlanDto(row.practicePlan()));
    }

    private static PracticeAnalysisTopicRow toTopicRowDto(PracticeAnalysisEngine.TopicRow row) {
        AttemptMetrics.Totals t = row.attemptTotals();
        return new PracticeAnalysisTopicRow(
                row.topicItemId(),
                row.topicCode(),
                row.topicNameVi(),
                row.topicNameEn(),
                row.chapterItemId(),
                row.chapterNameVi(),
                row.chapterNameEn(),
                t.attemptCount(),
                t.countableCount(),
                t.answeredCount(),
                t.correctCount(),
                t.partialCount(),
                t.wrongCount(),
                t.blankCount(),
                t.completionRate(),
                t.accuracyRate(),
                row.sampleQuestionCount(),
                row.sampleAttemptCount(),
                toLabelDto(row.label()),
                row.basisItems().stream()
                        .limit(MAX_HTTP_BASIS_ITEMS)
                        .map(PracticeAnalysisService::toBasisDto)
                        .toList(),
                toLevelDto(row.level()),
                toPracticePlanDto(row.practicePlan()));
    }

    private static PracticeAnalysisLevelView toLevelDto(LevelView view) {
        if (view == null) {
            return null;
        }
        return new PracticeAnalysisLevelView(view.code(), view.rate(), view.wilsonLower(), view.wilsonUpper());
    }

    private static PracticeAnalysisExamLevel toExamLevelDto(ExamLevelCalculator.ExamLevel examLevel) {
        if (examLevel == null) {
            return null;
        }
        return new PracticeAnalysisExamLevel(
                toLevelDto(examLevel.level()),
                examLevel.missingSubjects().stream()
                        .map(ms -> new PracticeAnalysisMissingSubject(
                                ms.subjectItemId(), ms.code(), ms.nameVi(), ms.nameEn(), ms.reason()))
                        .toList());
    }

    private static PracticeAnalysisQuestionTypeStat toQuestionTypeDto(QuestionTypeStats.Row row) {
        PracticeAnalysisLabel labelDto = null;
        if (row.label() != null) {
            Double lower = switch (row.label()) {
                case Label.Strength s -> s.wilsonLower();
                case Label.NeedsWork nw -> nw.wilsonLower();
                case Label.Neutral neu -> neu.wilsonLower();
                default -> null;
            };
            Double upper = switch (row.label()) {
                case Label.Strength s -> s.wilsonUpper();
                case Label.NeedsWork nw -> nw.wilsonUpper();
                case Label.Neutral neu -> neu.wilsonUpper();
                default -> null;
            };
            labelDto = new PracticeAnalysisLabel(
                    row.label().code().name(),
                    row.sampleQuestions(),
                    LabelRules.QUESTION_TYPE_MIN_QUESTIONS,
                    row.sampleAttempts(),
                    LabelRules.QUESTION_TYPE_MIN_ATTEMPTS,
                    0,
                    0,
                    List.of(),
                    false,
                    lower,
                    upper);
        }
        return new PracticeAnalysisQuestionTypeStat(
                row.questionType().name(),
                row.sampleQuestions(),
                row.correct(),
                row.partial(),
                row.wrong(),
                row.rate(),
                toLevelDto(row.level()),
                labelDto,
                row.missingQuestions());
    }

    private static PracticeAnalysisDifficultyStat toDifficultyDto(DifficultyStats.Row row) {
        return new PracticeAnalysisDifficultyStat(
                row.levelCode(),
                row.levelItemId(),
                row.nameVi(),
                row.nameEn(),
                row.sampleQuestions(),
                row.correct(),
                row.rate(),
                toLevelDto(row.level()));
    }

    private static PracticeAnalysisStability toStabilityDto(Stability stability) {
        if (stability == null) {
            return null;
        }
        return new PracticeAnalysisStability(stability.code(), stability.stdDevPoints(), stability.attemptCount());
    }

    private static PracticeAnalysisTrend toTrendDto(Trend trend) {
        if (trend == null) {
            return null;
        }
        return new PracticeAnalysisTrend(trend.code(), trend.deltaPoints(), trend.attemptCount());
    }

    private static PracticeAnalysisPracticePlan toPracticePlanDto(PracticePlan plan) {
        if (plan == null) {
            return null;
        }
        List<PracticeAnalysisMissingStrandRef> strands = plan.missingStrands() == null
                ? null
                : plan.missingStrands().stream()
                        .map(ms -> new PracticeAnalysisMissingStrandRef(ms.strandKey(), ms.name(), ms.missingCount()))
                        .toList();
        return new PracticeAnalysisPracticePlan(
                plan.kind(),
                plan.questionCount(),
                plan.levelCode(),
                plan.questionTypes(),
                plan.missingQuestions(),
                plan.missingAttempts(),
                strands,
                plan.coverageUnknown());
    }

    private static LabelSummary toSpiLabel(Label label) {
        LabelCode code = LabelCode.valueOf(label.code().name());
        if (label instanceof Label.NotEnough ne) {
            return new LabelSummary(
                    code,
                    ne.missing().sampleQuestions(),
                    ne.missing().requiredQuestions(),
                    ne.missing().sampleAttempts(),
                    ne.missing().requiredAttempts(),
                    ne.missing().missingQuestions(),
                    ne.missing().missingAttempts(),
                    ne.missing().missingStrands().stream()
                            .map(ms -> new MissingStrand(ms.strandKey(), ms.name(), ms.actualCount(), ms.requiredCount()))
                            .toList(),
                    ne.missing().coverageUnknown());
        }
        return new LabelSummary(code, 0, 0, 0, 0, 0, 0, List.of(), false);
    }

    private static BasisItem toSpiBasisItem(LabelSample.SampleItem item) {
        return new BasisItem(
                item.answer().itemId(),
                item.answer().attemptId(),
                item.answer().questionId(),
                item.answer().questionVersionNo(),
                item.answer().subjectItemId(),
                item.topics().stream().map(KnowledgeNode::id).toList(),
                item.leaves().stream().map(KnowledgeNode::nameVi).filter(Objects::nonNull).toList(),
                item.leaves().stream()
                        .map(n -> n.nameEn() != null ? n.nameEn() : n.nameVi())
                        .filter(Objects::nonNull)
                        .toList(),
                item.answer().outcome().name(),
                item.answer().effectiveAnsweredAt(),
                item.answer().attemptFinishedAt());
    }

    private static LevelSummary toSpiLevel(LevelView view) {
        if (view == null) {
            return null;
        }
        return new LevelSummary(view.code(), view.rate(), view.wilsonLower(), view.wilsonUpper());
    }

    private static ExamLevelSummary toSpiExamLevel(ExamLevelCalculator.ExamLevel examLevel) {
        if (examLevel == null) {
            return null;
        }
        return new ExamLevelSummary(
                toSpiLevel(examLevel.level()),
                examLevel.missingSubjects().stream()
                        .map(ms -> new MissingSubjectSummary(
                                ms.subjectItemId(), ms.code(), ms.nameVi(), ms.nameEn(), ms.reason()))
                        .toList());
    }

    private static QuestionTypeSummary toSpiQuestionType(QuestionTypeStats.Row row) {
        LabelSummary label = row.label() == null
                ? null
                : new LabelSummary(
                        LabelCode.valueOf(row.label().code().name()),
                        row.sampleQuestions(),
                        LabelRules.QUESTION_TYPE_MIN_QUESTIONS,
                        row.sampleAttempts(),
                        LabelRules.QUESTION_TYPE_MIN_ATTEMPTS,
                        0,
                        0,
                        List.of(),
                        false);
        return new QuestionTypeSummary(
                row.questionType().name(),
                row.sampleQuestions(),
                row.correct(),
                row.partial(),
                row.wrong(),
                row.rate(),
                toSpiLevel(row.level()),
                label,
                row.missingQuestions());
    }

    private static DifficultySummary toSpiDifficulty(DifficultyStats.Row row) {
        return new DifficultySummary(
                row.levelCode(),
                row.levelItemId(),
                row.nameVi(),
                row.nameEn(),
                row.sampleQuestions(),
                row.correct(),
                row.rate(),
                toSpiLevel(row.level()));
    }

    private static StabilitySummary toSpiStability(Stability stability) {
        if (stability == null) {
            return null;
        }
        return new StabilitySummary(stability.code(), stability.stdDevPoints(), stability.attemptCount());
    }

    private static TrendSummary toSpiTrend(Trend trend) {
        if (trend == null) {
            return null;
        }
        return new TrendSummary(trend.code(), trend.deltaPoints(), trend.attemptCount());
    }

    private static PracticePlanSummary toSpiPracticePlan(PracticePlan plan) {
        if (plan == null) {
            return null;
        }
        List<MissingStrandRefSummary> strands = plan.missingStrands() == null
                ? null
                : plan.missingStrands().stream()
                        .map(ms -> new MissingStrandRefSummary(ms.strandKey(), ms.name(), ms.missingCount()))
                        .toList();
        return new PracticePlanSummary(
                plan.kind(),
                plan.questionCount(),
                plan.levelCode(),
                plan.questionTypes(),
                plan.missingQuestions(),
                plan.missingAttempts(),
                strands,
                plan.coverageUnknown());
    }

    private static FocusTarget toSpiFocus(PracticeAnalysisEngine.FocusItemView view) {
        FocusList.FocusItem item = view.item();
        return new FocusTarget(
                TargetKind.valueOf(item.kind().name()),
                item.subjectItemId(),
                item.subjectCode(),
                item.subjectNameVi(),
                item.subjectNameEn(),
                item.topicItemId(),
                item.topicCode(),
                item.topicNameVi(),
                item.topicNameEn(),
                toSpiLabel(item.label()),
                item.sampleQuestionCount(),
                item.sampleAttemptCount(),
                item.sampleCorrectCount(),
                item.samplePartialCount(),
                item.sampleWrongCount(),
                item.label().wilsonUpper(),
                item.sampleItems().stream().map(PracticeAnalysisService::toSpiBasisItem).toList(),
                toSpiLevel(view.level()),
                toSpiPracticePlan(view.practicePlan()));
    }

    private static StrengthTarget toSpiStrength(PracticeAnalysisEngine.StrengthItemView view) {
        FocusList.StrengthItem item = view.item();
        return new StrengthTarget(
                TargetKind.valueOf(item.kind().name()),
                item.subjectItemId(),
                item.subjectCode(),
                item.subjectNameVi(),
                item.subjectNameEn(),
                item.topicItemId(),
                item.topicCode(),
                item.topicNameVi(),
                item.topicNameEn(),
                toSpiLabel(item.label()),
                item.sampleQuestionCount(),
                item.sampleAttemptCount(),
                item.sampleCorrectCount(),
                item.label().wilsonLower(),
                toSpiLevel(view.level()));
    }

    private static PreliminaryTarget toSpiPreliminaryTarget(PreliminarySelection.Target target) {
        return new PreliminaryTarget(
                TargetKind.valueOf(target.kind().name()),
                target.subjectItemId(),
                target.subjectCode(),
                target.subjectNameVi(),
                target.subjectNameEn(),
                target.topicItemId(),
                target.topicCode(),
                target.topicNameVi(),
                target.topicNameEn(),
                PreliminaryGroup.valueOf(target.group().name()),
                target.sampleQuestionCount(),
                target.sampleAttemptCount(),
                target.sampleCorrectCount(),
                target.samplePartialCount(),
                target.sampleWrongCount(),
                target.sampleItems().stream().map(PracticeAnalysisService::toSpiBasisItem).toList());
    }

    private static MissingUnit toSpiMissingUnit(PreliminarySelection.MissingUnit unit) {
        return new MissingUnit(
                TargetKind.valueOf(unit.kind().name()),
                unit.targetId(),
                unit.code(),
                unit.nameVi(),
                unit.nameEn(),
                unit.practiceStatus().name(),
                unit.notEnough() != null ? toSpiLabel(unit.notEnough()) : null);
    }
}
