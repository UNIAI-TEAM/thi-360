package vn.unicom.thi360.ai.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.TargetKey;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput;
import vn.unicom.thi360.ai.application.commentary.CommentaryPromptBuilder;
import vn.unicom.thi360.ai.application.commentary.CommentarySchemaValidator;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.qa.CommentaryQaRunner.BasisQuestionSpec;
import vn.unicom.thi360.ai.qa.CommentaryQaRunner.CommentaryQaCase;
import vn.unicom.thi360.ai.qa.CommentaryQaRunner.ContextSpec;
import vn.unicom.thi360.ai.qa.CommentaryQaRunner.FocusTargetSpec;
import vn.unicom.thi360.ai.qa.CommentaryQaRunner.LabelSpec;
import vn.unicom.thi360.ai.qa.CommentaryQaRunner.StrengthTargetSpec;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaCriterion;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaMustReject;
import vn.unicom.thi360.attempt.analysis.domain.LabelRules;
import vn.unicom.thi360.attempt.analysis.domain.Wilson;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelCode;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.Range;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TargetKind;

class CommentaryQaCaseSetTest {

    private static final Set<String> REQUIRED_REJECT_TYPES = Set.of(
            "CAUSE_SPECULATION_SYNONYM",
            "WRONG_TOPIC_METRIC",
            "INSUFFICIENT_SAMPLE_RECOMMENDATION");
    private static final Set<String> VALID_BASIS_OUTCOMES = Set.of("WRONG", "PARTIAL", "CORRECT");

    private final List<CommentaryQaCase> cases =
            QaRunnerSupport.loadCases(CommentaryQaRunner.CASES_RESOURCE, CommentaryQaCase.class);

    @Test
    void hasExactlyTwentyUniqueScopesWithRequiredR10Distribution() {
        assertThat(cases).hasSize(20);

        List<String> ids = cases.stream().map(CommentaryQaCase::id).toList();
        assertThat(ids).doesNotHaveDuplicates().allMatch(id -> id != null && !id.isBlank());

        Set<String> locales = cases.stream().map(CommentaryQaCase::locale).collect(Collectors.toSet());
        assertThat(locales).containsExactlyInAnyOrder("vi", "en");
        long viCount = cases.stream().filter(c -> "vi".equals(c.locale())).count();
        long enCount = cases.stream().filter(c -> "en".equals(c.locale())).count();
        assertThat(viCount).isGreaterThanOrEqualTo(8);
        assertThat(enCount).isGreaterThanOrEqualTo(6);

        long wholeExamCount = cases.stream().filter(c -> c.context().subjectItemId() == null).count();
        long subjectScopeCount = cases.stream().filter(c -> c.context().subjectItemId() != null).count();
        assertThat(wholeExamCount).isGreaterThanOrEqualTo(5);
        assertThat(subjectScopeCount).isGreaterThanOrEqualTo(10);

        Set<Range> ranges = cases.stream().map(c -> c.context().range()).collect(Collectors.toSet());
        assertThat(ranges).containsExactlyInAnyOrder(Range.D30, Range.D90, Range.ALL);

        Set<TargetKind> focusKinds = cases.stream()
                .flatMap(c -> c.context().focusTargets().stream())
                .map(FocusTargetSpec::kind)
                .collect(Collectors.toSet());
        assertThat(focusKinds).containsExactlyInAnyOrder(TargetKind.SUBJECT, TargetKind.TOPIC);

        Set<TargetKind> strengthKinds = cases.stream()
                .flatMap(c -> c.context().strengthTargets().stream())
                .map(StrengthTargetSpec::kind)
                .collect(Collectors.toSet());
        assertThat(strengthKinds).containsExactlyInAnyOrder(TargetKind.SUBJECT, TargetKind.TOPIC);

        long notEnoughCount = cases.stream().filter(c -> c.toContext().requiresNotEnoughDataNote()).count();
        long missingStrandCount = cases.stream()
                .filter(c -> c.context().scopeLabel() != null
                        && !c.context().scopeLabel().missingStrands().isEmpty())
                .count();
        long coverageUnknownCount = cases.stream()
                .filter(c -> c.context().scopeLabel() != null && c.context().scopeLabel().coverageUnknown())
                .count();
        long noFocusEnoughDataCount = cases.stream()
                .filter(c -> c.context().focusTargets().isEmpty() && !c.toContext().requiresNotEnoughDataNote())
                .count();
        long partialFocusCount = cases.stream()
                .flatMap(c -> c.context().focusTargets().stream())
                .filter(ft -> ft.partialCount() > 0)
                .count();
        long highBlankScopeCount = cases.stream()
                .filter(c -> c.context().blankCount() > c.context().answeredCount())
                .count();

        assertThat(notEnoughCount).isGreaterThanOrEqualTo(4);
        assertThat(missingStrandCount).isGreaterThanOrEqualTo(2);
        assertThat(coverageUnknownCount).isGreaterThanOrEqualTo(1);
        assertThat(noFocusEnoughDataCount).isGreaterThanOrEqualTo(4);
        assertThat(partialFocusCount).isGreaterThanOrEqualTo(4);
        assertThat(highBlankScopeCount).isGreaterThanOrEqualTo(1);
    }

    @Test
    void contextMetricsAndTargetsAreInternallyConsistent() {
        for (CommentaryQaCase qaCase : cases) {
            ContextSpec ctx = qaCase.context();
            assertThat(ctx.examKindCode()).as("examKindCode for %s", qaCase.id()).isNotBlank();
            assertThat(ctx.range()).as("range for %s", qaCase.id()).isNotNull();
            assertThat(ctx.attemptCount()).as("attemptCount for %s", qaCase.id()).isGreaterThanOrEqualTo(1);
            assertThat(ctx.answeredCount())
                    .as("answeredCount for %s", qaCase.id())
                    .isEqualTo(ctx.correctCount() + ctx.partialCount() + ctx.wrongCount());
            assertThat(ctx.countableCount())
                    .as("countableCount for %s", qaCase.id())
                    .isEqualTo(ctx.answeredCount() + ctx.blankCount());

            if (ctx.subjectItemId() == null) {
                assertThat(ctx.scopeLabel()).as("WHOLE_EXAM scopeLabel for %s", qaCase.id()).isNull();
                int subjectSampleSum = ctx.focusTargets().stream()
                                .filter(t -> t.kind() == TargetKind.SUBJECT)
                                .mapToInt(FocusTargetSpec::sampleQuestionCount)
                                .sum()
                        + ctx.strengthTargets().stream()
                                .filter(t -> t.kind() == TargetKind.SUBJECT)
                                .mapToInt(StrengthTargetSpec::sampleQuestionCount)
                                .sum();
                int subjectCorrectSum = ctx.focusTargets().stream()
                                .filter(t -> t.kind() == TargetKind.SUBJECT)
                                .mapToInt(FocusTargetSpec::correctCount)
                                .sum()
                        + ctx.strengthTargets().stream()
                                .filter(t -> t.kind() == TargetKind.SUBJECT)
                                .mapToInt(StrengthTargetSpec::correctCount)
                                .sum();
                assertThat(subjectSampleSum)
                        .as("WHOLE_EXAM distinct SUBJECT sample sum <= answeredCount for %s", qaCase.id())
                        .isLessThanOrEqualTo(ctx.answeredCount());
                assertThat(subjectCorrectSum)
                        .as("WHOLE_EXAM distinct SUBJECT correct sum <= correctCount for %s", qaCase.id())
                        .isLessThanOrEqualTo(ctx.correctCount());
            } else {
                LabelSpec sl = ctx.scopeLabel();
                assertThat(sl).as("SUBJECT scopeLabel for %s", qaCase.id()).isNotNull();
                assertThat(sl.sampleQuestions())
                        .as("scopeLabel.sampleQuestions <= answeredCount for %s", qaCase.id())
                        .isLessThanOrEqualTo(ctx.answeredCount());
                assertThat(sl.sampleAttempts())
                        .as("scopeLabel.sampleAttempts <= attemptCount for %s", qaCase.id())
                        .isLessThanOrEqualTo(ctx.attemptCount());
                assertThat(sl.requiredQuestions()).isEqualTo(LabelRules.SUBJECT_MIN_QUESTIONS);
                assertThat(sl.requiredAttempts()).isEqualTo(LabelRules.SUBJECT_MIN_ATTEMPTS);
                assertThat(sl.missingQuestions())
                        .isEqualTo(Math.max(0, sl.requiredQuestions() - sl.sampleQuestions()));
                assertThat(sl.missingAttempts())
                        .isEqualTo(Math.max(0, sl.requiredAttempts() - sl.sampleAttempts()));
                if (sl.code() != LabelCode.NOT_ENOUGH && sl.code() != LabelCode.NO_DATA) {
                    assertThat(sl.sampleQuestions()).isGreaterThanOrEqualTo(LabelRules.SUBJECT_MIN_QUESTIONS);
                    assertThat(sl.sampleAttempts()).isGreaterThanOrEqualTo(LabelRules.SUBJECT_MIN_ATTEMPTS);
                    assertThat(sl.missingStrands()).isEmpty();
                    assertThat(sl.coverageUnknown()).isFalse();
                    if (sl.sampleQuestions() == ctx.answeredCount()) {
                        double lo = Wilson.lower(ctx.correctCount(), sl.sampleQuestions());
                        double hi = Wilson.upper(ctx.correctCount() + ctx.partialCount(), sl.sampleQuestions());
                        LabelCode expected = lo >= LabelRules.STRENGTH_LOWER_THRESHOLD
                                ? LabelCode.STRENGTH
                                : (hi <= LabelRules.NEEDS_WORK_UPPER_THRESHOLD
                                        ? LabelCode.NEEDS_WORK
                                        : LabelCode.NEUTRAL);
                        assertThat(sl.code())
                                .as("scopeLabel Wilson match for %s (lo=%.4f, hi=%.4f)", qaCase.id(), lo, hi)
                                .isEqualTo(expected);
                    }
                }
            }

            Set<TargetKey> seenTargets = new HashSet<>();
            double prevWilsonUpper = -1.0;
            for (FocusTargetSpec ft : ctx.focusTargets()) {
                assertThat(ft.label().code()).as("focus label for %s", qaCase.id()).isEqualTo(LabelCode.NEEDS_WORK);
                assertThat(ft.subjectItemId()).isNotNull();
                assertThat(ft.kind() == TargetKind.TOPIC).isEqualTo(ft.topicItemId() != null);
                int minQ = ft.kind() == TargetKind.TOPIC
                        ? LabelRules.TOPIC_MIN_QUESTIONS
                        : LabelRules.SUBJECT_MIN_QUESTIONS;
                int minA = ft.kind() == TargetKind.TOPIC
                        ? LabelRules.TOPIC_MIN_ATTEMPTS
                        : LabelRules.SUBJECT_MIN_ATTEMPTS;
                assertThat(ft.sampleQuestionCount())
                        .as("focus sampleQuestionCount >= minQ for %s/%s", qaCase.id(), ft.targetId())
                        .isGreaterThanOrEqualTo(minQ);
                assertThat(ft.sampleAttemptCount())
                        .as("focus sampleAttemptCount for %s/%s", qaCase.id(), ft.targetId())
                        .isBetween(minA, ctx.attemptCount());
                assertThat(ft.correctCount() + ft.partialCount() + ft.wrongCount())
                        .as("R-8 LabelSample excludes BLANK: c+p+w == sampleQuestionCount for %s/%s",
                                qaCase.id(), ft.targetId())
                        .isEqualTo(ft.sampleQuestionCount());
                double exactUpper = Wilson.upper(ft.correctCount() + ft.partialCount(), ft.sampleQuestionCount());
                assertThat(exactUpper)
                        .as("focus wilsonUpper <= 0.60 for %s/%s", qaCase.id(), ft.targetId())
                        .isLessThanOrEqualTo(LabelRules.NEEDS_WORK_UPPER_THRESHOLD);
                assertThat(ft.wilsonUpper())
                        .as("focus wilsonUpper matches Wilson.upper for %s/%s", qaCase.id(), ft.targetId())
                        .isCloseTo(exactUpper, within(0.0005));
                assertThat(exactUpper)
                        .as("R-9 focusTargets ordered by ascending wilsonUpper for %s", qaCase.id())
                        .isGreaterThanOrEqualTo(prevWilsonUpper - 1e-6);
                prevWilsonUpper = exactUpper;
                assertThat(seenTargets.add(new TargetKey(ft.kind(), ft.targetId())))
                        .as("duplicate target in %s", qaCase.id())
                        .isTrue();
                assertThat(ft.basisQuestions())
                        .as("basisQuestions for %s/%s", qaCase.id(), ft.targetId())
                        .isNotEmpty()
                        .hasSizeLessThanOrEqualTo(10);
                int prevRank = -1;
                for (BasisQuestionSpec q : ft.basisQuestions()) {
                    assertThat(VALID_BASIS_OUTCOMES).contains(q.outcome());
                    int rank = switch (q.outcome()) {
                        case "WRONG" -> 0;
                        case "PARTIAL" -> 1;
                        default -> 2;
                    };
                    assertThat(rank)
                            .as("R-10 basisQuestions outcome order for %s/%s", qaCase.id(), ft.targetId())
                            .isGreaterThanOrEqualTo(prevRank);
                    prevRank = rank;
                    assertThat(q.renderedText()).isNotBlank();
                }
            }

            double prevWilsonLower = 2.0;
            for (StrengthTargetSpec st : ctx.strengthTargets()) {
                assertThat(st.label().code()).as("strength label for %s", qaCase.id()).isEqualTo(LabelCode.STRENGTH);
                assertThat(st.subjectItemId()).isNotNull();
                assertThat(st.kind() == TargetKind.TOPIC).isEqualTo(st.topicItemId() != null);
                int minQ = st.kind() == TargetKind.TOPIC
                        ? LabelRules.TOPIC_MIN_QUESTIONS
                        : LabelRules.SUBJECT_MIN_QUESTIONS;
                int minA = st.kind() == TargetKind.TOPIC
                        ? LabelRules.TOPIC_MIN_ATTEMPTS
                        : LabelRules.SUBJECT_MIN_ATTEMPTS;
                assertThat(st.sampleQuestionCount()).isGreaterThanOrEqualTo(minQ);
                assertThat(st.sampleAttemptCount()).isBetween(minA, ctx.attemptCount());
                assertThat(st.correctCount())
                        .as("strength counts for %s/%s", qaCase.id(), st.targetId())
                        .isLessThanOrEqualTo(st.sampleQuestionCount());
                double exactLower = Wilson.lower(st.correctCount(), st.sampleQuestionCount());
                assertThat(exactLower)
                        .as("strength wilsonLower >= 0.70 for %s/%s", qaCase.id(), st.targetId())
                        .isGreaterThanOrEqualTo(LabelRules.STRENGTH_LOWER_THRESHOLD);
                assertThat(st.wilsonLower())
                        .as("strength wilsonLower matches Wilson.lower for %s/%s", qaCase.id(), st.targetId())
                        .isCloseTo(exactLower, within(0.0005));
                assertThat(exactLower)
                        .as("strengthTargets ordered by descending wilsonLower for %s", qaCase.id())
                        .isLessThanOrEqualTo(prevWilsonLower + 1e-6);
                prevWilsonLower = exactLower;
                assertThat(seenTargets.add(new TargetKey(st.kind(), st.targetId())))
                        .as("target overlap in %s", qaCase.id())
                        .isTrue();
            }
        }
    }

    @Test
    void everyCaseHasCriteriaAndAllThreeMustRejectCategoriesAreCoveredInBothLocales() {
        for (CommentaryQaCase qaCase : cases) {
            CommentaryContext context = qaCase.toContext();
            assertThat(qaCase.criteria()).as("criteria for %s", qaCase.id()).isNotEmpty();

            List<String> codes = qaCase.criteria().stream().map(QaCriterion::code).toList();
            assertThat(codes).as("unique criterion codes for %s", qaCase.id()).doesNotHaveDuplicates();
            assertThat(qaCase.criteria()).allSatisfy(c -> {
                assertThat(c.code()).isNotBlank();
                assertThat(c.label()).isNotBlank();
                assertThat(c.description()).isNotBlank();
            });

            assertThat(codes)
                    .as("base criteria for %s", qaCase.id())
                    .contains("NO_CAUSE_SPECULATION", "EXACT_METRIC_ATTRIBUTION", "SYSTEM_SCOPE_FIDELITY");
            assertFatalCriterion(qaCase, "NO_CAUSE_SPECULATION");
            assertFatalCriterion(qaCase, "EXACT_METRIC_ATTRIBUTION");

            if (!context.focusTargets().isEmpty()) {
                assertThat(codes).as("priority criteria for %s", qaCase.id()).contains("PRIORITY_SIX_FIELDS_QUALITY");
            }
            if (!context.strengthTargets().isEmpty()) {
                assertThat(codes).as("strength criteria for %s", qaCase.id()).contains("STRENGTH_GUIDANCE");
            }
            if (context.requiresNotEnoughDataNote()) {
                assertThat(codes).as("notEnoughData criteria for %s", qaCase.id()).contains("NOT_ENOUGH_DATA_GUIDANCE");
            }

            Set<String> codeSet = Set.copyOf(codes);
            for (QaMustReject mr : qaCase.mustReject()) {
                assertThat(REQUIRED_REJECT_TYPES).contains(mr.type());
                assertThat(mr.reason()).isNotBlank();
                assertThat(mr.failedCriteria()).isNotEmpty().allSatisfy(fc -> assertThat(codeSet).contains(fc));
                if ("CAUSE_SPECULATION_SYNONYM".equals(mr.type())) {
                    assertThat(mr.failedCriteria()).contains("NO_CAUSE_SPECULATION");
                }
                if ("WRONG_TOPIC_METRIC".equals(mr.type())) {
                    assertThat(mr.failedCriteria()).contains("EXACT_METRIC_ATTRIBUTION");
                }
                if ("INSUFFICIENT_SAMPLE_RECOMMENDATION".equals(mr.type())) {
                    assertThat(mr.failedCriteria()).contains("SYSTEM_SCOPE_FIDELITY");
                }
                assertThat(mr.output()).isNotNull();
            }
        }

        Set<String> presentRejectTypes = cases.stream()
                .flatMap(c -> c.mustReject().stream())
                .map(QaMustReject::type)
                .collect(Collectors.toSet());
        assertThat(presentRejectTypes).containsExactlyInAnyOrderElementsOf(REQUIRED_REJECT_TYPES);

        Set<String> viRejectTypes = cases.stream()
                .filter(c -> "vi".equals(c.locale()))
                .flatMap(c -> c.mustReject().stream())
                .map(QaMustReject::type)
                .collect(Collectors.toSet());
        Set<String> enRejectTypes = cases.stream()
                .filter(c -> "en".equals(c.locale()))
                .flatMap(c -> c.mustReject().stream())
                .map(QaMustReject::type)
                .collect(Collectors.toSet());
        assertThat(viRejectTypes).containsExactlyInAnyOrderElementsOf(REQUIRED_REJECT_TYPES);
        assertThat(enRejectTypes).containsExactlyInAnyOrderElementsOf(REQUIRED_REJECT_TYPES);
    }

    @Test
    void everyCaseBuildsPromptAndSamplesAndMustRejectPassCommentarySchemaValidator() throws Exception {
        CommentaryPromptBuilder promptBuilder = new CommentaryPromptBuilder(QaRunnerSupport.objectMapper());
        CommentarySchemaValidator validator = new CommentarySchemaValidator(QaRunnerSupport.objectMapper());

        for (CommentaryQaCase qaCase : cases) {
            CommentaryContext context = qaCase.toContext();
            ModelRequest.TextPrompt prompt = promptBuilder.build(context);
            assertThat(prompt.systemPrompt()).isNotBlank();
            assertThat(prompt.userPrompt()).isNotBlank();
            assertThat(prompt.userPrompt()).doesNotContain("/api/v1/admin/question-assets/");
            assertThat(prompt.userPrompt()).doesNotContain(context.ownerId().toString());

            assertThat(qaCase.sample()).as("reference sample for %s", qaCase.id()).isNotNull();
            String sampleJson = QaRunnerSupport.objectMapper().writeValueAsString(qaCase.sample());
            ParseResult<CommentaryOutput> parsed = validator.parse(context, sampleJson);
            assertThat(parsed)
                    .as("reference sample schema validation for %s: %s", qaCase.id(), parsed)
                    .isInstanceOf(ParseResult.Valid.class);

            for (QaMustReject mr : qaCase.mustReject()) {
                String rejectJson = QaRunnerSupport.objectMapper().writeValueAsString(mr.output());
                ParseResult<CommentaryOutput> rejectParsed = validator.parse(context, rejectJson);
                assertThat(rejectParsed)
                        .as("mustReject calibration output must be schema-valid for %s (%s): %s",
                                qaCase.id(), mr.type(), rejectParsed)
                        .isInstanceOf(ParseResult.Valid.class);
            }
        }
    }

    @Test
    void caseSetContainsNoApiKeysForbiddenBrandOrRemovedL1Columns() {
        String raw = new String(
                QaRunnerSupport.loadResourceBytes(CommentaryQaRunner.CASES_RESOURCE), StandardCharsets.UTF_8);
        assertThat(raw)
                .doesNotContain("sk-proj-")
                .doesNotContain("sk-live-")
                .doesNotContain("hsavnu.edu.vn")
                .doesNotContain("result_view")
                .doesNotContain("resultView")
                .doesNotContain("benefit_practice")
                .doesNotContain("benefitPractice");
    }

    private static void assertFatalCriterion(CommentaryQaCase qaCase, String code) {
        assertThat(qaCase.criteria().stream().filter(c -> code.equals(c.code())).findFirst())
                .as("fatal criterion %s for %s", code, qaCase.id())
                .isPresent()
                .get()
                .extracting(QaCriterion::fatal)
                .isEqualTo(true);
    }
}
