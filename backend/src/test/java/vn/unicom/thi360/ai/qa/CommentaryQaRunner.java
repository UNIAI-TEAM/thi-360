package vn.unicom.thi360.ai.qa;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.FocusTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.PreliminaryTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.SelectedQuestion;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput;
import vn.unicom.thi360.ai.application.commentary.CommentaryPromptBuilder;
import vn.unicom.thi360.ai.application.commentary.CommentarySchemaValidator;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaCalibrationRow;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaCaseResult;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaCriterion;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaMustReject;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaRunReport;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaTargetConfig;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisBasis;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisMode;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisScope;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.BasisItem;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.DifficultySummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.ExamLevelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelCode;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LevelSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingStrand;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingStrandRefSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingSubjectSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingUnit;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PracticePlanSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PreliminaryGroup;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PreliminaryTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.QuestionTypeSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.Range;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StabilitySummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrengthTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TargetKind;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TrendSummary;

@Tag("ai-qa")
class CommentaryQaRunner {

    static final String CASES_RESOURCE = "ai/qa/commentary/cases.json";
    static final int PASS_THRESHOLD = 23;

    private static final Instant COMPUTED_AT = Instant.parse("2026-12-10T00:00:00Z");
    private static final Instant D30_FROM = Instant.parse("2026-11-10T00:00:00Z");
    private static final Instant D90_FROM = Instant.parse("2026-09-11T00:00:00Z");

    record MissingStrandSpec(String strandKey, String name, int actualCount, int requiredCount) {}

    record LabelSpec(
            LabelCode code,
            int sampleQuestions,
            int requiredQuestions,
            int sampleAttempts,
            int requiredAttempts,
            int missingQuestions,
            int missingAttempts,
            List<MissingStrandSpec> missingStrands,
            boolean coverageUnknown) {
        LabelSpec {
            missingStrands = missingStrands == null ? List.of() : List.copyOf(missingStrands);
        }

        LabelSummary toLabelSummary() {
            List<MissingStrand> strands = missingStrands.stream()
                    .map(s -> new MissingStrand(s.strandKey(), s.name(), s.actualCount(), s.requiredCount()))
                    .toList();
            return new LabelSummary(
                    code,
                    sampleQuestions,
                    requiredQuestions,
                    sampleAttempts,
                    requiredAttempts,
                    missingQuestions,
                    missingAttempts,
                    strands,
                    coverageUnknown);
        }
    }

    record LevelSpec(String code, Double rate, Double wilsonLower, Double wilsonUpper) {
        LevelSummary toLevelSummary() {
            return new LevelSummary(code, rate, wilsonLower, wilsonUpper);
        }
    }

    record MissingSubjectSpec(
            UUID subjectItemId,
            String code,
            String nameVi,
            String nameEn,
            String reason) {
        MissingSubjectSummary toMissingSubjectSummary() {
            return new MissingSubjectSummary(subjectItemId, code, nameVi, nameEn, reason);
        }
    }

    record ExamLevelSpec(LevelSpec level, List<MissingSubjectSpec> missingSubjects) {
        ExamLevelSpec {
            missingSubjects = missingSubjects == null ? List.of() : List.copyOf(missingSubjects);
        }

        ExamLevelSummary toExamLevelSummary() {
            return new ExamLevelSummary(
                    level == null ? null : level.toLevelSummary(),
                    missingSubjects.stream().map(MissingSubjectSpec::toMissingSubjectSummary).toList());
        }
    }

    record QuestionTypeSpec(
            String questionType,
            int sampleQuestions,
            int correct,
            int partial,
            int wrong,
            Double rate,
            LevelSpec level,
            LabelSpec label,
            int missingQuestions) {
        QuestionTypeSummary toQuestionTypeSummary() {
            return new QuestionTypeSummary(
                    questionType,
                    sampleQuestions,
                    correct,
                    partial,
                    wrong,
                    rate,
                    level == null ? null : level.toLevelSummary(),
                    label == null ? null : label.toLabelSummary(),
                    missingQuestions);
        }
    }

    record DifficultySpec(
            String levelCode,
            UUID levelItemId,
            String nameVi,
            String nameEn,
            int sampleQuestions,
            int correct,
            double rate,
            LevelSpec level) {
        DifficultySummary toDifficultySummary() {
            return new DifficultySummary(
                    levelCode,
                    levelItemId,
                    nameVi,
                    nameEn,
                    sampleQuestions,
                    correct,
                    rate,
                    level == null ? null : level.toLevelSummary());
        }
    }

    record StabilitySpec(String code, Double stdDevPoints, int attemptCount) {
        StabilitySummary toStabilitySummary() {
            return new StabilitySummary(code, stdDevPoints, attemptCount);
        }
    }

    record TrendSpec(String code, Double deltaPoints, int attemptCount) {
        TrendSummary toTrendSummary() {
            return new TrendSummary(code, deltaPoints, attemptCount);
        }
    }

    record MissingStrandRefSpec(String strandKey, String name, int missingCount) {
        MissingStrandRefSummary toSummary() {
            return new MissingStrandRefSummary(strandKey, name, missingCount);
        }
    }

    record PracticePlanSpec(
            String kind,
            Integer questionCount,
            String levelCode,
            List<String> questionTypes,
            Integer missingQuestions,
            Integer missingAttempts,
            List<MissingStrandRefSpec> missingStrands,
            boolean coverageUnknown) {
        PracticePlanSpec {
            questionTypes = questionTypes == null ? null : List.copyOf(questionTypes);
            missingStrands = missingStrands == null ? null : List.copyOf(missingStrands);
        }

        PracticePlanSummary toPracticePlanSummary() {
            return new PracticePlanSummary(
                    kind,
                    questionCount,
                    levelCode,
                    questionTypes,
                    missingQuestions,
                    missingAttempts,
                    missingStrands == null
                            ? null
                            : missingStrands.stream().map(MissingStrandRefSpec::toSummary).toList(),
                    coverageUnknown);
        }
    }

    record BasisQuestionSpec(
            String outcome,
            List<String> leafNamesVi,
            List<String> leafNamesEn,
            String renderedText) {
        BasisQuestionSpec {
            leafNamesVi = leafNamesVi == null ? List.of() : List.copyOf(leafNamesVi);
            leafNamesEn = leafNamesEn == null ? List.of() : List.copyOf(leafNamesEn);
        }
    }

    record FocusTargetSpec(
            TargetKind kind,
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            LabelSpec label,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            double wilsonUpper,
            List<BasisQuestionSpec> basisQuestions,
            LevelSpec level,
            PracticePlanSpec practicePlan) {
        FocusTargetSpec {
            basisQuestions = basisQuestions == null ? List.of() : List.copyOf(basisQuestions);
        }

        UUID targetId() {
            return kind == TargetKind.TOPIC && topicItemId != null ? topicItemId : subjectItemId;
        }
    }

    record StrengthTargetSpec(
            TargetKind kind,
            UUID subjectItemId,
            String subjectCode,
            String subjectNameVi,
            String subjectNameEn,
            UUID topicItemId,
            String topicCode,
            String topicNameVi,
            String topicNameEn,
            LabelSpec label,
            int sampleQuestionCount,
            int sampleAttemptCount,
            int correctCount,
            double wilsonLower,
            LevelSpec level) {
        UUID targetId() {
            return kind == TargetKind.TOPIC && topicItemId != null ? topicItemId : subjectItemId;
        }
    }

    record PreliminaryTargetSpec(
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
            List<BasisQuestionSpec> basisQuestions) {
        PreliminaryTargetSpec {
            basisQuestions = basisQuestions == null ? List.of() : List.copyOf(basisQuestions);
        }

        UUID targetId() {
            return kind == TargetKind.TOPIC && topicItemId != null ? topicItemId : subjectItemId;
        }
    }

    record MissingUnitSpec(
            TargetKind kind,
            UUID targetId,
            String code,
            String nameVi,
            String nameEn,
            String practiceStatus,
            LabelSpec label) {
        MissingUnit toMissingUnit() {
            return new MissingUnit(
                    kind,
                    targetId,
                    code,
                    nameVi,
                    nameEn,
                    practiceStatus,
                    label == null ? null : label.toLabelSummary());
        }
    }

    record ContextSpec(
            String examKindCode,
            UUID subjectItemId,
            String subjectName,
            Range range,
            int attemptCount,
            int countableCount,
            int answeredCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            int blankCount,
            boolean crossSubjectPriorityEnabled,
            LabelSpec scopeLabel,
            List<FocusTargetSpec> focusTargets,
            List<StrengthTargetSpec> strengthTargets,
            LevelSpec scopeLevel,
            ExamLevelSpec examLevel,
            List<QuestionTypeSpec> questionTypeStats,
            List<DifficultySpec> difficultyStats,
            StabilitySpec stability,
            TrendSpec trend,
            PracticePlanSpec practicePlan,
            AnalysisMode mode,
            List<PreliminaryTargetSpec> preliminaryTargets,
            List<MissingUnitSpec> missingUnits) {
        ContextSpec {
            focusTargets = focusTargets == null ? List.of() : List.copyOf(focusTargets);
            strengthTargets = strengthTargets == null ? List.of() : List.copyOf(strengthTargets);
            questionTypeStats = questionTypeStats == null ? null : List.copyOf(questionTypeStats);
            difficultyStats = difficultyStats == null ? null : List.copyOf(difficultyStats);
            if (mode == null) {
                mode = (subjectItemId != null && scopeLabel != null && scopeLabel.code() == LabelCode.NOT_ENOUGH)
                        ? AnalysisMode.PRELIMINARY
                        : AnalysisMode.STANDARD;
            }
            preliminaryTargets = preliminaryTargets == null ? List.of() : List.copyOf(preliminaryTargets);
            missingUnits = missingUnits == null ? List.of() : List.copyOf(missingUnits);
        }
    }

    record CommentaryQaCase(
            String id,
            String locale,
            ContextSpec context,
            List<QaCriterion> criteria,
            List<QaMustReject> mustReject,
            JsonNode sample) {
        CommentaryQaCase {
            criteria = criteria == null ? List.of() : List.copyOf(criteria);
            mustReject = mustReject == null ? List.of() : List.copyOf(mustReject);
        }

        CommentaryContext toContext() {
            UUID ownerId = stableUuid("qa-owner:" + id);
            UUID attemptId = stableUuid("qa-attempt:" + id);
            AnalysisScope scope = new AnalysisScope(context.examKindCode(), context.subjectItemId(), context.range());
            LabelSummary scopeLabel = context.scopeLabel() == null ? null : context.scopeLabel().toLabelSummary();

            List<FocusTarget> focusTargets = new ArrayList<>(context.focusTargets().size());
            List<FocusTargetContext> focusContexts = new ArrayList<>(context.focusTargets().size());
            List<BasisItem> allBasisItems = new ArrayList<>();

            for (FocusTargetSpec ft : context.focusTargets()) {
                List<BasisItem> targetItems = new ArrayList<>(ft.basisQuestions().size());
                List<SelectedQuestion> selectedQuestions = new ArrayList<>(ft.basisQuestions().size());
                for (int i = 0; i < ft.basisQuestions().size(); i++) {
                    BasisQuestionSpec q = ft.basisQuestions().get(i);
                    UUID itemId = stableUuid(id + ":" + ft.targetId() + ":item:" + i);
                    UUID questionId = stableUuid(id + ":" + ft.targetId() + ":question:" + i);
                    List<UUID> topicIds = ft.topicItemId() == null ? List.of() : List.of(ft.topicItemId());
                    Instant answeredAt = COMPUTED_AT.minusSeconds(3600L * (i + 1));
                    BasisItem basisItem = new BasisItem(
                            itemId,
                            attemptId,
                            questionId,
                            1,
                            ft.subjectItemId(),
                            topicIds,
                            q.leafNamesVi(),
                            q.leafNamesEn(),
                            q.outcome(),
                            answeredAt,
                            answeredAt.plusSeconds(600));
                    targetItems.add(basisItem);
                    allBasisItems.add(basisItem);
                    selectedQuestions.add(new SelectedQuestion(basisItem, q.renderedText(), List.of()));
                }
                FocusTarget focusTarget = new FocusTarget(
                        ft.kind(),
                        ft.subjectItemId(),
                        ft.subjectCode(),
                        ft.subjectNameVi(),
                        ft.subjectNameEn(),
                        ft.topicItemId(),
                        ft.topicCode(),
                        ft.topicNameVi(),
                        ft.topicNameEn(),
                        ft.label().toLabelSummary(),
                        ft.sampleQuestionCount(),
                        ft.sampleAttemptCount(),
                        ft.correctCount(),
                        ft.partialCount(),
                        ft.wrongCount(),
                        ft.wilsonUpper(),
                        targetItems,
                        ft.level() == null ? null : ft.level().toLevelSummary(),
                        ft.practicePlan() == null ? null : ft.practicePlan().toPracticePlanSummary());
                focusTargets.add(focusTarget);
                focusContexts.add(new FocusTargetContext(focusTarget, selectedQuestions));
            }

            List<StrengthTarget> strengthTargets = context.strengthTargets().stream()
                    .map(st -> new StrengthTarget(
                            st.kind(),
                            st.subjectItemId(),
                            st.subjectCode(),
                            st.subjectNameVi(),
                            st.subjectNameEn(),
                            st.topicItemId(),
                            st.topicCode(),
                            st.topicNameVi(),
                            st.topicNameEn(),
                            st.label().toLabelSummary(),
                            st.sampleQuestionCount(),
                            st.sampleAttemptCount(),
                            st.correctCount(),
                            st.wilsonLower(),
                            st.level() == null ? null : st.level().toLevelSummary()))
                    .toList();

            List<PreliminaryTarget> preliminaryTargets = new ArrayList<>(context.preliminaryTargets().size());
            List<PreliminaryTargetContext> preliminaryContexts = new ArrayList<>(context.preliminaryTargets().size());
            for (PreliminaryTargetSpec pt : context.preliminaryTargets()) {
                List<BasisItem> targetItems = new ArrayList<>(pt.basisQuestions().size());
                List<SelectedQuestion> selectedQuestions = new ArrayList<>(pt.basisQuestions().size());
                for (int i = 0; i < pt.basisQuestions().size(); i++) {
                    BasisQuestionSpec q = pt.basisQuestions().get(i);
                    UUID itemId = stableUuid(id + ":prelim:" + pt.targetId() + ":item:" + i);
                    UUID questionId = stableUuid(id + ":prelim:" + pt.targetId() + ":question:" + i);
                    List<UUID> topicIds = pt.topicItemId() == null ? List.of() : List.of(pt.topicItemId());
                    Instant answeredAt = COMPUTED_AT.minusSeconds(3600L * (i + 1));
                    BasisItem basisItem = new BasisItem(
                            itemId,
                            attemptId,
                            questionId,
                            1,
                            pt.subjectItemId(),
                            topicIds,
                            q.leafNamesVi(),
                            q.leafNamesEn(),
                            q.outcome(),
                            answeredAt,
                            answeredAt.plusSeconds(600));
                    targetItems.add(basisItem);
                    allBasisItems.add(basisItem);
                    selectedQuestions.add(new SelectedQuestion(basisItem, q.renderedText(), List.of()));
                }
                PreliminaryTarget preliminaryTarget = new PreliminaryTarget(
                        pt.kind(),
                        pt.subjectItemId(),
                        pt.subjectCode(),
                        pt.subjectNameVi(),
                        pt.subjectNameEn(),
                        pt.topicItemId(),
                        pt.topicCode(),
                        pt.topicNameVi(),
                        pt.topicNameEn(),
                        pt.group(),
                        pt.sampleQuestionCount(),
                        pt.sampleAttemptCount(),
                        pt.correctCount(),
                        pt.partialCount(),
                        pt.wrongCount(),
                        targetItems);
                preliminaryTargets.add(preliminaryTarget);
                preliminaryContexts.add(new PreliminaryTargetContext(preliminaryTarget, selectedQuestions));
            }

            List<MissingUnit> missingUnits = context.missingUnits().stream()
                    .map(MissingUnitSpec::toMissingUnit)
                    .toList();

            Double completionRate = context.countableCount() > 0
                    ? (double) context.answeredCount() / context.countableCount()
                    : null;
            Double accuracyRate = context.answeredCount() > 0
                    ? (double) context.correctCount() / context.answeredCount()
                    : null;
            Instant rangeFrom = switch (context.range()) {
                case D30 -> D30_FROM;
                case D90 -> D90_FROM;
                case ALL -> null;
            };

            AnalysisBasis basis = new AnalysisBasis(
                    stableUuid("qa-run:" + id),
                    3,
                    "qa-digest-" + id,
                    scope,
                    rangeFrom,
                    COMPUTED_AT,
                    context.attemptCount(),
                    context.countableCount(),
                    context.answeredCount(),
                    context.correctCount(),
                    context.partialCount(),
                    context.wrongCount(),
                    context.blankCount(),
                    completionRate,
                    accuracyRate,
                    true,
                    context.crossSubjectPriorityEnabled(),
                    scopeLabel,
                    List.of(),
                    List.of(),
                    focusTargets,
                    strengthTargets,
                    allBasisItems,
                    Set.of(attemptId),
                    context.scopeLevel() == null ? null : context.scopeLevel().toLevelSummary(),
                    context.examLevel() == null ? null : context.examLevel().toExamLevelSummary(),
                    context.questionTypeStats() == null
                            ? null
                            : context.questionTypeStats().stream().map(QuestionTypeSpec::toQuestionTypeSummary).toList(),
                    context.difficultyStats() == null
                            ? null
                            : context.difficultyStats().stream().map(DifficultySpec::toDifficultySummary).toList(),
                    context.stability() == null ? null : context.stability().toStabilitySummary(),
                    context.trend() == null ? null : context.trend().toTrendSummary(),
                    context.practicePlan() == null ? null : context.practicePlan().toPracticePlanSummary(),
                    context.mode(),
                    preliminaryTargets,
                    missingUnits);

            String scopeKey = CommentaryContext.scopeKeyOf(ownerId, scope, locale);
            String fingerprint = "qa-fp-" + id;
            return new CommentaryContext(
                    ownerId,
                    scope,
                    locale,
                    basis,
                    focusContexts,
                    strengthTargets,
                    preliminaryContexts,
                    scopeKey,
                    fingerprint,
                    CommentaryContext.resultKeyOf(scopeKey, fingerprint));
        }

        private static UUID stableUuid(String seed) {
            return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test
    void runCommentaryQaSuiteAndExportGradingSheet() throws IOException {
        List<CommentaryQaCase> cases = QaRunnerSupport.loadCases(CASES_RESOURCE, CommentaryQaCase.class);
        assertThat(cases).hasSize(25);

        boolean fakeMode = QaRunnerSupport.isFakeMode();
        CommentaryPromptBuilder promptBuilder = new CommentaryPromptBuilder(QaRunnerSupport.objectMapper());
        CommentarySchemaValidator validator = new CommentarySchemaValidator(QaRunnerSupport.objectMapper());
        Path outputDir = QaRunnerSupport.outputDirectory();

        QaRunReport report;
        QaTargetConfig targets;
        if (fakeMode) {
            try (FakeAiProvider fakeProvider = new FakeAiProvider()) {
                fakeProvider.expectKey(QaRunnerSupport.FAKE_API_KEY);
                targets = QaRunnerSupport.resolveFakeTargets(fakeProvider);
                ModelGateway gateway = QaRunnerSupport.createGateway(targets.timeout());
                report = executeSuite(cases, promptBuilder, gateway, targets, validator, fakeProvider);
                assertThat(fakeProvider.requestCount()).isEqualTo(cases.size());
            }
        } else {
            targets = QaRunnerSupport.resolveRealTargets();
            ModelGateway gateway = QaRunnerSupport.createGateway(targets.timeout());
            report = executeSuite(cases, promptBuilder, gateway, targets, validator, null);
        }

        Path sheetPath = QaRunnerSupport.writeGradingSheet(report, outputDir, "commentary");
        Path jsonPath = outputDir.resolve("commentary-results.json");
        assertThat(sheetPath).exists();
        assertThat(jsonPath).exists();

        String markdown = Files.readString(sheetPath, StandardCharsets.UTF_8);
        String jsonReport = Files.readString(jsonPath, StandardCharsets.UTF_8);

        for (String col : QaRunnerSupport.collectCriterionColumns(report.results())) {
            assertThat(markdown).contains("| " + col + " |");
        }
        for (CommentaryQaCase qaCase : cases) {
            assertThat(markdown).contains("| " + qaCase.id() + " |");
        }
        assertThat(markdown)
                .contains("CAUSE_SPECULATION_SYNONYM")
                .contains("WRONG_TOPIC_METRIC")
                .contains("INSUFFICIENT_SAMPLE_RECOMMENDATION")
                .contains("TREND_DIRECTION_REVERSAL")
                .contains("WRONG_PRACTICE_PLAN_METRIC")
                .contains("LEVEL_STATED_FOR_NOT_ENOUGH")
                .contains("TREND_NON_NOT_ENOUGH_CLAIM")
                .contains("SUMMARY_LEVEL_MISMATCH")
                .contains("PRELIMINARY_LABEL_CLAIM")
                .contains("PRELIMINARY_INVERTED_COUNTS");
        assertNoSecretLeaked(markdown, jsonReport, targets);

        if (fakeMode) {
            assertThat(report.results())
                    .allSatisfy(r -> assertThat(r.schemaValid())
                            .as("case %s schema error: %s", r.caseId(), r.schemaError())
                            .isTrue());
        }
    }

    private static QaRunReport executeSuite(
            List<CommentaryQaCase> cases,
            CommentaryPromptBuilder promptBuilder,
            ModelGateway gateway,
            QaTargetConfig targets,
            CommentarySchemaValidator validator,
            FakeAiProvider fakeProvider) {
        List<QaCaseResult> results = new ArrayList<>(cases.size());
        List<QaCalibrationRow> calibrationRows = new ArrayList<>();

        for (CommentaryQaCase qaCase : cases) {
            CommentaryContext context = qaCase.toContext();
            ModelRequest.TextPrompt prompt = promptBuilder.build(context);
            if (fakeProvider != null) {
                fakeProvider.chatReply(writeJsonCompact(qaCase.sample()), targets.mainTarget().model(), 320, 180);
            }

            CallOutcome outcome = QaRunnerSupport.callWithRetry(
                    gateway, targets.mainTarget(), prompt, targets.timeout());

            boolean schemaValid = false;
            String schemaError = null;
            String modelReturned = null;
            String rawResponse = "";

            if (outcome instanceof CallOutcome.Ok ok) {
                modelReturned = ok.modelReturned();
                rawResponse = ok.text();
                ParseResult<CommentaryOutput> parsed = validator.parse(context, ok.text());
                if (parsed instanceof ParseResult.Valid<CommentaryOutput>) {
                    schemaValid = true;
                } else if (parsed instanceof ParseResult.Invalid<CommentaryOutput> invalid) {
                    schemaError = invalid.reason();
                }
            } else if (outcome instanceof CallOutcome.Retryable retryable) {
                schemaError = "CALL_FAILED: " + retryable.outcome() + " (" + retryable.detail() + ")";
            } else if (outcome instanceof CallOutcome.Fatal fatal) {
                schemaError = "CALL_FAILED: " + fatal.outcome() + " (" + fatal.detail() + ")";
            } else {
                schemaError = "CALL_FAILED: unknown";
            }

            results.add(new QaCaseResult(
                    qaCase.id(),
                    qaCase.locale(),
                    buildCategorySummary(qaCase, context),
                    schemaValid,
                    schemaError,
                    modelReturned,
                    rawResponse,
                    Map.of(),
                    qaCase.criteria()));

            for (QaMustReject mr : qaCase.mustReject()) {
                calibrationRows.add(new QaCalibrationRow(
                        qaCase.id(),
                        qaCase.locale(),
                        mr.type(),
                        mr.failedCriteria(),
                        mr.reason(),
                        writeJsonPretty(mr.output())));
            }
        }

        return new QaRunReport(
                "Nhận xét phân tích luyện thi (R-10, R-21, R-25 / AC-61, AC-100, AC-118)",
                Instant.now(),
                targets.fakeMode(),
                targets.mainTarget().model(),
                PASS_THRESHOLD,
                cases.size(),
                results,
                calibrationRows);
    }

    private static String buildCategorySummary(CommentaryQaCase qaCase, CommentaryContext context) {
        ContextSpec spec = qaCase.context();
        String scopePart = spec.subjectItemId() == null ? "WHOLE_EXAM" : "SUBJECT:" + spec.subjectName();
        StringBuilder sb = new StringBuilder();
        sb.append(spec.examKindCode())
                .append(" / ")
                .append(scopePart)
                .append(" / ")
                .append(spec.range().name());
        if (context.requiresNotEnoughDataNote()) {
            sb.append(" / NOT_ENOUGH");
        } else {
            sb.append(" / P:")
                    .append(spec.focusTargets().size())
                    .append(" S:")
                    .append(spec.strengthTargets().size());
        }
        return sb.toString();
    }

    private static void assertNoSecretLeaked(String markdown, String jsonReport, QaTargetConfig targets) {
        Set<String> keys = new LinkedHashSet<>();
        keys.add(QaRunnerSupport.FAKE_API_KEY);
        if (targets.mainTarget() != null && targets.mainTarget().key() != null) {
            keys.add(targets.mainTarget().key().expose());
        }
        if (targets.visionTarget() != null && targets.visionTarget().key() != null) {
            keys.add(targets.visionTarget().key().expose());
        }
        if (targets.sttTarget() != null && targets.sttTarget().key() != null) {
            keys.add(targets.sttTarget().key().expose());
        }
        for (String key : keys) {
            if (key != null && !key.isBlank()) {
                assertThat(markdown.contains(key)).as("grading sheet must not contain API key").isFalse();
                assertThat(jsonReport.contains(key)).as("JSON report must not contain API key").isFalse();
            }
        }
    }

    private static String writeJsonCompact(JsonNode node) {
        try {
            return QaRunnerSupport.objectMapper().writeValueAsString(node);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize sample JSON", ex);
        }
    }

    private static String writeJsonPretty(JsonNode node) {
        try {
            return QaRunnerSupport.objectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize mustReject JSON", ex);
        }
    }
}
