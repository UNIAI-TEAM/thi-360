package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.unicom.thi360.attempt.api.AttemptPrepareResponse;
import vn.unicom.thi360.attempt.api.AttemptPrepareResponse.ExamKindView;
import vn.unicom.thi360.attempt.api.AttemptResultResponse;
import vn.unicom.thi360.attempt.api.AttemptReviewResponse;
import vn.unicom.thi360.attempt.api.AttemptReviewResponse.ReviewItemView;
import vn.unicom.thi360.attempt.api.AttemptReviewResponse.ReviewMatchingPairResult;
import vn.unicom.thi360.attempt.api.AttemptStateResponse;
import vn.unicom.thi360.attempt.api.PreviewTrialPaperResponse;
import vn.unicom.thi360.attempt.api.ScoringPresentation;
import vn.unicom.thi360.attempt.api.ScoringPresentation.MatchingLabel;
import vn.unicom.thi360.attempt.application.AnswerValueValidator;
import vn.unicom.thi360.attempt.application.AttemptAccessGate;
import vn.unicom.thi360.attempt.application.AttemptGuard;
import vn.unicom.thi360.attempt.application.AttemptPathResolver;
import vn.unicom.thi360.attempt.application.AttemptPathResolver.PrepareStructure;
import vn.unicom.thi360.attempt.application.AttemptPrepareService;
import vn.unicom.thi360.attempt.application.AttemptQuestionSanitizer;
import vn.unicom.thi360.attempt.application.AttemptResultService;
import vn.unicom.thi360.attempt.application.AttemptSegmentResultBuilder;
import vn.unicom.thi360.attempt.application.AttemptStateService;
import vn.unicom.thi360.attempt.application.OverdueAttemptCloser;
import vn.unicom.thi360.attempt.application.PreviewGradingService;
import vn.unicom.thi360.attempt.domain.AbortReason;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.AttemptTiming;
import vn.unicom.thi360.attempt.domain.EndReason;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.NavigationMode;
import vn.unicom.thi360.attempt.domain.PartCloseReason;
import vn.unicom.thi360.attempt.domain.grading.GradingPolicies;
import vn.unicom.thi360.attempt.domain.grading.GradingPolicy;
import vn.unicom.thi360.attempt.domain.grading.ItemGradeResult;
import vn.unicom.thi360.attempt.domain.grading.ItemGrader;
import vn.unicom.thi360.attempt.infrastructure.AttemptAudioPlayRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.spi.EntitlementBenefits;
import vn.unicom.thi360.commerce.spi.EntitlementDescription;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.commerce.spi.GrantSource;
import vn.unicom.thi360.exam.spi.PreviewPaperPort;
import vn.unicom.thi360.exam.spi.PreviewPaperPort.PreviewPaper;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PublishedVersion;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.questionbank.spi.QuestionAttachmentPort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Version;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.support.ForbiddenKeysAssert;

class ScoringPresentationTest {

    private static final Instant NOW = Instant.parse("2026-12-01T08:00:00Z");
    private static final List<String> NINE_EXISTING_KINDS =
            List.of("HSA", "QDA", "BCA", "VACT", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT");

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void forKindDerivesTsaAndReturnsNullForAllNineExistingKindsNullAndUnknown() throws Exception {
        ScoringPresentation tsa = ScoringPresentation.forKind("TSA");
        assertThat(tsa).isNotNull();
        assertThat(tsa.wholeItem()).containsExactly(QuestionType.TRUE_FALSE, QuestionType.MATCHING);
        assertThat(tsa.matchingLabel()).isEqualTo(MatchingLabel.DRAG_DROP);

        ScoringPresentation tsaNormalized = ScoringPresentation.forKind(" tsa ");
        assertThat(tsaNormalized).isEqualTo(tsa);

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(tsa));
        assertThat(json.path("wholeItem").get(0).asText()).isEqualTo("TRUE_FALSE");
        assertThat(json.path("wholeItem").get(1).asText()).isEqualTo("MATCHING");
        assertThat(json.path("matchingLabel").asText()).isEqualTo("DRAG_DROP");

        for (String existingKind : NINE_EXISTING_KINDS) {
            assertThat(ScoringPresentation.forKind(existingKind))
                    .as("scoringPresentation for existing exam kind %s", existingKind)
                    .isNull();
        }
        assertThat(ScoringPresentation.forKind(null)).isNull();
        assertThat(ScoringPresentation.forKind("")).isNull();
        assertThat(ScoringPresentation.forKind("   ")).isNull();
        assertThat(ScoringPresentation.forKind("UNKNOWN")).isNull();
    }

    @Test
    void forKindDerivesOnlyFromGradingPoliciesWithoutComparingKindCode() throws Exception {
        try (MockedStatic<GradingPolicies> policies = mockStatic(GradingPolicies.class)) {
            policies.when(() -> GradingPolicies.forKind("CUSTOM_BOTH"))
                    .thenReturn(new GradingPolicy(
                            GradingPolicy.MultipleChoicePartialMode.PROPORTIONAL,
                            Set.of(QuestionType.MATCHING, QuestionType.TRUE_FALSE)));
            policies.when(() -> GradingPolicies.forKind("CUSTOM_TF_ONLY"))
                    .thenReturn(new GradingPolicy(
                            GradingPolicy.MultipleChoicePartialMode.PROPORTIONAL,
                            Set.of(QuestionType.TRUE_FALSE)));
            policies.when(() -> GradingPolicies.forKind("TSA"))
                    .thenReturn(GradingPolicy.standard());

            ScoringPresentation customBoth = ScoringPresentation.forKind("CUSTOM_BOTH");
            assertThat(customBoth).isNotNull();
            assertThat(customBoth.wholeItem()).containsExactly(QuestionType.TRUE_FALSE, QuestionType.MATCHING);
            assertThat(customBoth.matchingLabel()).isEqualTo(MatchingLabel.DRAG_DROP);

            ScoringPresentation tfOnly = ScoringPresentation.forKind("CUSTOM_TF_ONLY");
            assertThat(tfOnly).isNotNull();
            assertThat(tfOnly.wholeItem()).containsExactly(QuestionType.TRUE_FALSE);
            assertThat(tfOnly.matchingLabel()).isNull();
            JsonNode tfOnlyJson = objectMapper.readTree(objectMapper.writeValueAsString(tfOnly));
            assertThat(tfOnlyJson.has("matchingLabel")).isFalse();

            assertThat(ScoringPresentation.forKind("TSA")).isNull();
        }
    }

    @Test
    void attemptPrepareResponseOmitsScoringPresentationWhenNullAndPreservesOtherNullKeys() throws Exception {
        AttemptPrepareResponse withoutPres = new AttemptPrepareResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "HSA-01",
                "HSA Test",
                new ExamKindView(UUID.randomUUID(), "HSA", "HSA", "HSA"),
                "FULL",
                null,
                null,
                "STANDARD",
                null,
                null,
                AttemptTiming.SHARED,
                null,
                NavigationMode.SEQUENTIAL,
                1,
                "PUBLISHED",
                null,
                List.of(),
                List.of(),
                null,
                List.of(),
                List.of(),
                null,
                null,
                null);

        JsonNode nullRoot = objectMapper.readTree(objectMapper.writeValueAsString(withoutPres));
        assertThat(nullRoot.has("scoringPresentation")).isFalse();
        assertExistingNullFieldsSerialized(
                nullRoot,
                "partCode",
                "subject",
                "grantSource",
                "instructions",
                "durationMinutes",
                "openAttempt",
                "preChoice",
                "listeningPolicy");

        AttemptPrepareResponse withPres = new AttemptPrepareResponse(
                withoutPres.entitlementId(),
                withoutPres.examId(),
                "TSA-01",
                "TSA Test",
                new ExamKindView(UUID.randomUUID(), "TSA", "TSA", "TSA"),
                "FULL",
                null,
                null,
                "STANDARD",
                null,
                null,
                AttemptTiming.PER_PART,
                null,
                NavigationMode.SEQUENTIAL,
                1,
                "PUBLISHED",
                null,
                List.of(),
                List.of(),
                null,
                List.of(),
                List.of(),
                null,
                ScoringPresentation.forKind("TSA"),
                "prepare-ticket");

        JsonNode setRoot = objectMapper.readTree(objectMapper.writeValueAsString(withPres));
        assertTsaScoringPresentationJson(setRoot);
        assertThat(setRoot.path("preparationToken").asText()).isEqualTo("prepare-ticket");
        assertExistingNullFieldsSerialized(
                setRoot,
                "partCode",
                "subject",
                "grantSource",
                "instructions",
                "durationMinutes",
                "openAttempt",
                "preChoice",
                "listeningPolicy");
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(setRoot);
    }

    @Test
    void attemptStateResponseOmitsScoringPresentationWhenNullStartingOrAbortedAndIncludesForTsa()
            throws Exception {
        AttemptStateResponse starting = AttemptStateResponse.starting(UUID.randomUUID(), NOW);
        assertThat(starting.scoringPresentation()).isNull();
        assertThat(objectMapper.readTree(objectMapper.writeValueAsString(starting))
                        .has("scoringPresentation"))
                .isFalse();

        AttemptStateResponse aborted =
                AttemptStateResponse.aborted(UUID.randomUUID(), NOW, AbortReason.GENERATION_FAILED);
        assertThat(aborted.scoringPresentation()).isNull();
        assertThat(objectMapper.readTree(objectMapper.writeValueAsString(aborted))
                        .has("scoringPresentation"))
                .isFalse();

        AttemptStateResponse nonTsaState = new AttemptStateResponse(
                NOW,
                UUID.randomUUID(),
                AttemptState.IN_PROGRESS,
                null,
                null,
                UUID.randomUUID(),
                1,
                "HSA Test",
                "HSA",
                "FULL",
                null,
                AttemptTiming.SHARED,
                NavigationMode.SEQUENTIAL,
                1,
                Map.of(),
                NOW,
                NOW.plusSeconds(3600),
                null,
                BigDecimal.TEN,
                null,
                List.of(),
                List.of(),
                null);
        JsonNode nonTsaRoot = objectMapper.readTree(objectMapper.writeValueAsString(nonTsaState));
        assertThat(nonTsaRoot.has("scoringPresentation")).isFalse();

        AttemptStateResponse tsaState = new AttemptStateResponse(
                NOW,
                UUID.randomUUID(),
                AttemptState.IN_PROGRESS,
                null,
                null,
                UUID.randomUUID(),
                1,
                "TSA Test",
                "TSA",
                "FULL",
                null,
                AttemptTiming.PER_PART,
                NavigationMode.SEQUENTIAL,
                1,
                Map.of(),
                NOW,
                NOW.plusSeconds(3600),
                null,
                BigDecimal.TEN,
                null,
                List.of(),
                List.of(),
                ScoringPresentation.forKind("TSA"));
        JsonNode tsaRoot = objectMapper.readTree(objectMapper.writeValueAsString(tsaState));
        assertTsaScoringPresentationJson(tsaRoot);
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(tsaRoot);
    }

    @Test
    void attemptResultResponseOmitsScoringPresentationWhenNullAndIncludesWhenSet() throws Exception {
        AttemptResultResponse withoutPres = new AttemptResultResponse(
                UUID.randomUUID(),
                null,
                UUID.randomUUID(),
                1,
                "HSA Test",
                "HSA",
                "FULL",
                null,
                null,
                null,
                Map.of(),
                1,
                AttemptState.SCORED,
                false,
                null,
                null,
                null,
                EndReason.SUBMITTED,
                NOW,
                NOW.plusSeconds(100),
                NOW.plusSeconds(105),
                "RAW",
                BigDecimal.TEN,
                BigDecimal.TEN,
                BigDecimal.TEN,
                BigDecimal.TEN,
                null,
                null,
                "SCORE",
                false,
                null,
                null,
                false,
                null,
                null,
                List.of(),
                List.of(),
                null,
                null,
                null);
        JsonNode withoutRoot = objectMapper.readTree(objectMapper.writeValueAsString(withoutPres));
        assertThat(withoutRoot.has("scoringPresentation")).isFalse();

        UUID officialRevisionId = UUID.randomUUID();
        AttemptResultResponse withPres = new AttemptResultResponse(
                withoutPres.attemptId(),
                officialRevisionId,
                withoutPres.examId(),
                1,
                "TSA Test",
                "TSA",
                "FULL",
                null,
                null,
                null,
                Map.of(),
                1,
                AttemptState.GRADING,
                false,
                null,
                null,
                null,
                EndReason.SUBMITTED,
                NOW,
                NOW.plusSeconds(100),
                null,
                "RAW",
                null,
                null,
                null,
                null,
                null,
                null,
                "SCORE_AND_ANSWERS",
                false,
                null,
                null,
                false,
                null,
                null,
                List.of(),
                List.of(),
                null,
                null,
                ScoringPresentation.forKind("TSA"));
        JsonNode withRoot = objectMapper.readTree(objectMapper.writeValueAsString(withPres));
        assertTsaScoringPresentationJson(withRoot);
        assertThat(withRoot.path("officialRevisionId").asText()).isEqualTo(officialRevisionId.toString());
    }

    @Test
    void attemptReviewResponseOmitsScoringPresentationWhenNullAndPreservesSelectedPartCodeNullKey()
            throws Exception {
        AttemptReviewResponse withoutPres = new AttemptReviewResponse(
                UUID.randomUUID(),
                AttemptState.SCORED,
                "SCORE_AND_ANSWERS",
                null,
                List.of(),
                List.of(),
                null);
        JsonNode withoutRoot = objectMapper.readTree(objectMapper.writeValueAsString(withoutPres));
        assertThat(withoutRoot.has("scoringPresentation")).isFalse();
        assertExistingNullFieldsSerialized(withoutRoot, "selectedPartCode");

        AttemptReviewResponse withPres = new AttemptReviewResponse(
                withoutPres.attemptId(),
                AttemptState.SCORED,
                "SCORE_AND_ANSWERS",
                null,
                List.of(),
                List.of(),
                ScoringPresentation.forKind("TSA"));
        JsonNode withRoot = objectMapper.readTree(objectMapper.writeValueAsString(withPres));
        assertTsaScoringPresentationJson(withRoot);
        assertExistingNullFieldsSerialized(withRoot, "selectedPartCode");
    }

    @Test
    void previewTrialPaperResponseOmitsScoringPresentationWhenNullAndPreservesOtherNullKeys()
            throws Exception {
        PreviewTrialPaperResponse withoutPres = new PreviewTrialPaperResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                "HSA",
                null,
                60,
                List.of(),
                null);
        JsonNode withoutRoot = objectMapper.readTree(objectMapper.writeValueAsString(withoutPres));
        assertThat(withoutRoot.has("scoringPresentation")).isFalse();
        assertExistingNullFieldsSerialized(withoutRoot, "versionNo", "timing");

        PreviewTrialPaperResponse withPres = new PreviewTrialPaperResponse(
                withoutPres.examId(),
                withoutPres.previewId(),
                null,
                "TSA",
                null,
                60,
                List.of(),
                ScoringPresentation.forKind("TSA"));
        JsonNode withRoot = objectMapper.readTree(objectMapper.writeValueAsString(withPres));
        assertTsaScoringPresentationJson(withRoot);
        assertExistingNullFieldsSerialized(withRoot, "versionNo", "timing");
    }

    @Test
    void reviewMatchingPairResultOmitsPointsEarnedOnlyWhenNullAndKeepsOtherNullKeys() throws Exception {
        ReviewMatchingPairResult wholeItemPair = new ReviewMatchingPairResult("l1", true, null);
        JsonNode wholeItemJson = objectMapper.readTree(objectMapper.writeValueAsString(wholeItemPair));
        assertThat(wholeItemJson.has("pointsEarned")).isFalse();
        assertThat(wholeItemJson.path("leftId").asText()).isEqualTo("l1");
        assertThat(wholeItemJson.path("matched").asBoolean()).isTrue();

        ReviewMatchingPairResult nullLeftPair = new ReviewMatchingPairResult(null, false, null);
        JsonNode nullLeftJson = objectMapper.readTree(objectMapper.writeValueAsString(nullLeftPair));
        assertThat(nullLeftJson.has("pointsEarned")).isFalse();
        assertExistingNullFieldsSerialized(nullLeftJson, "leftId");

        ReviewMatchingPairResult partialPair =
                new ReviewMatchingPairResult("l1", true, new BigDecimal("0.5000"));
        JsonNode partialJson = objectMapper.readTree(objectMapper.writeValueAsString(partialPair));
        assertThat(partialJson.has("pointsEarned")).isTrue();
        assertThat(partialJson.get("pointsEarned").decimalValue()).isEqualByComparingTo("0.5000");
    }

    @Test
    void servicesWireScoringPresentationForTsaAndLeaveNullForOtherKinds() throws Exception {
        verifyAttemptPrepareServiceWiring();
        verifyAttemptStateServiceWiring();
        verifyAttemptResultAndReviewServiceWiring();
        verifyPreviewGradingServiceWiring();
    }

    private void verifyAttemptPrepareServiceWiring() {
        UUID userId = UUID.randomUUID();
        UUID entitlementId = UUID.randomUUID();
        UUID examId = UUID.randomUUID();

        AttemptAccessGate accessGate = mock(AttemptAccessGate.class);
        EntitlementPort entitlementPort = mock(EntitlementPort.class);
        PublishedExamPort publishedExamPort = mock(PublishedExamPort.class);
        AttemptRepository attemptRepository = mock(AttemptRepository.class);
        OverdueAttemptCloser closer = mock(OverdueAttemptCloser.class);
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        AttemptPathResolver pathResolver = mock(AttemptPathResolver.class);
        EntityManager entityManager = mock(EntityManager.class);

        when(accessGate.requireLearner()).thenReturn(userId);
        when(entitlementPort.describe(userId, entitlementId))
                .thenReturn(new EntitlementDescription(
                        examId, 1, UUID.randomUUID(), GrantSource.PURCHASE, "ORD-1", NOW, List.of()));
        when(attemptRepository.findByUserIdAndExamIdAndStateIn(eq(userId), eq(examId), anyList()))
                .thenReturn(Optional.empty());

        PublishedVersion tsaVersion = publishedVersion(examId, "TSA", "PER_PART");
        ServingExam tsaServing = new ServingExam(examId, "PUBLISHED", tsaVersion, List.of());
        when(publishedExamPort.findServing(examId)).thenReturn(Optional.of(tsaServing));
        when(pathResolver.buildPrepareStructure(eq(tsaServing), anyList(), anyBoolean()))
                .thenReturn(new PrepareStructure(tsaVersion, 150, List.of(), null, List.of()));

        AttemptPrepareService service = new AttemptPrepareService(
                accessGate,
                entitlementPort,
                publishedExamPort,
                attemptRepository,
                closer,
                catalogLookup,
                pathResolver,
                entityManager,
                Clock.fixed(NOW, ZoneOffset.UTC));

        AttemptPrepareResponse tsaPrep = service.prepare(entitlementId);
        assertThat(tsaPrep.scoringPresentation()).isEqualTo(ScoringPresentation.forKind("TSA"));

        PublishedVersion hsaVersion = publishedVersion(examId, "HSA", "SHARED");
        ServingExam hsaServing = new ServingExam(examId, "PUBLISHED", hsaVersion, List.of());
        when(publishedExamPort.findServing(examId)).thenReturn(Optional.of(hsaServing));
        when(pathResolver.buildPrepareStructure(eq(hsaServing), anyList(), anyBoolean()))
                .thenReturn(new PrepareStructure(hsaVersion, 195, List.of(), null, List.of()));

        AttemptPrepareResponse hsaPrep = service.prepare(entitlementId);
        assertThat(hsaPrep.scoringPresentation()).isNull();
    }

    private void verifyAttemptStateServiceWiring() {
        UUID userId = UUID.randomUUID();
        UUID examId = UUID.randomUUID();
        UUID tsaAttemptId = UUID.randomUUID();
        UUID hsaAttemptId = UUID.randomUUID();
        UUID startingAttemptId = UUID.randomUUID();
        UUID abortedAttemptId = UUID.randomUUID();

        AttemptAccessGate accessGate = mock(AttemptAccessGate.class);
        AttemptGuard guard = mock(AttemptGuard.class);
        AttemptPartRepository partRepo = mock(AttemptPartRepository.class);
        AttemptItemRepository itemRepo = mock(AttemptItemRepository.class);
        AttemptAudioPlayRepository audioRepo = mock(AttemptAudioPlayRepository.class);
        QuestionSourcePort sourcePort = mock(QuestionSourcePort.class);
        QuestionAttachmentPort attachmentPort = mock(QuestionAttachmentPort.class);
        PublishedExamPort publishedExamPort = mock(PublishedExamPort.class);
        EntityManager entityManager = mock(EntityManager.class);

        when(accessGate.requireLearner()).thenReturn(userId);
        when(partRepo.findByAttemptIdOrderByOrdAsc(any())).thenReturn(List.of());
        when(audioRepo.findByAttemptIdOrderByAssetIdAsc(any())).thenReturn(List.of());

        Attempt tsaOpen = newAttempt(tsaAttemptId, userId, examId, "TSA", "SCORE_AND_ANSWERS");
        tsaOpen.open(1, NOW, NOW.plusSeconds(3600));
        when(guard.requireOwnedAttempt(tsaAttemptId, userId)).thenReturn(tsaOpen);

        Attempt hsaOpen = newAttempt(hsaAttemptId, userId, examId, "HSA", "SCORE_AND_ANSWERS");
        hsaOpen.open(1, NOW, NOW.plusSeconds(3600));
        when(guard.requireOwnedAttempt(hsaAttemptId, userId)).thenReturn(hsaOpen);

        Attempt tsaStarting = newAttempt(startingAttemptId, userId, examId, "TSA", "SCORE_AND_ANSWERS");
        when(guard.requireOwnedAttempt(startingAttemptId, userId)).thenReturn(tsaStarting);

        Attempt tsaAborted = newAttempt(abortedAttemptId, userId, examId, "TSA", "SCORE_AND_ANSWERS");
        tsaAborted.abort(AbortReason.GENERATION_FAILED, NOW);
        when(guard.requireOwnedAttempt(abortedAttemptId, userId)).thenReturn(tsaAborted);

        AttemptStateService service = new AttemptStateService(
                accessGate,
                guard,
                partRepo,
                itemRepo,
                audioRepo,
                sourcePort,
                attachmentPort,
                publishedExamPort,
                new AttemptQuestionSanitizer(),
                entityManager,
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(service.getState(tsaAttemptId).scoringPresentation())
                .isEqualTo(ScoringPresentation.forKind("TSA"));
        assertThat(service.getState(hsaAttemptId).scoringPresentation()).isNull();
        assertThat(service.getState(startingAttemptId).scoringPresentation()).isNull();
        assertThat(service.getState(abortedAttemptId).scoringPresentation()).isNull();
    }

    private void verifyAttemptResultAndReviewServiceWiring() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID examId = UUID.randomUUID();
        AttemptAccessGate accessGate = mock(AttemptAccessGate.class);
        AttemptGuard guard = mock(AttemptGuard.class);
        AttemptPartRepository partRepo = mock(AttemptPartRepository.class);
        AttemptItemRepository itemRepo = mock(AttemptItemRepository.class);
        AttemptEventRepository eventRepo = mock(AttemptEventRepository.class);
        EntitlementPort entitlementPort = mock(EntitlementPort.class);
        QuestionSourcePort sourcePort = mock(QuestionSourcePort.class);
        QuestionAttachmentPort attachmentPort = mock(QuestionAttachmentPort.class);
        PublishedExamPort publishedExamPort = mock(PublishedExamPort.class);
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(accessGate.requireLearner()).thenReturn(userId);
        when(catalogLookup.listGroupItems("SUBJECT")).thenReturn(List.of());
        when(attachmentPort.attachments(any(), anyBoolean())).thenReturn(Map.of());

        StaticMessageSource messages = new StaticMessageSource();
        messages.addMessage(
                "attempt.result.grading_error.status",
                Locale.forLanguageTag("vi"),
                "Bài làm đã được ghi nhận, kết quả đang được xử lý");

        AttemptResultService service = new AttemptResultService(
                accessGate,
                guard,
                mock(AttemptRepository.class),
                partRepo,
                itemRepo,
                eventRepo,
                entitlementPort,
                sourcePort,
                attachmentPort,
                publishedExamPort,
                catalogLookup,
                new AttemptQuestionSanitizer(),
                messages,
                txManager,
                new AttemptSegmentResultBuilder());

        UUID tsaGradingId = UUID.randomUUID();
        Attempt tsaGrading = newAttempt(tsaGradingId, userId, examId, "TSA", "SCORE_AND_ANSWERS");
        tsaGrading.open(1, NOW, NOW.plusSeconds(3600));
        tsaGrading.close(EndReason.SUBMITTED, NOW.plusSeconds(60), NOW.plusSeconds(60));
        when(guard.requireOwnedAttempt(tsaGradingId, userId)).thenReturn(tsaGrading);
        when(entitlementPort.benefitsOf(tsaGradingId))
                .thenReturn(new EntitlementBenefits(
                        UUID.randomUUID(), examId, Map.of(), "SCORE_AND_ANSWERS", List.of(), 1));
        when(partRepo.findByAttemptIdOrderByOrdAsc(tsaGradingId)).thenReturn(List.of());
        assertThat(service.getResult(tsaGradingId).scoringPresentation())
                .isEqualTo(ScoringPresentation.forKind("TSA"));

        UUID tsaGradingErrorId = UUID.randomUUID();
        Attempt tsaGradingError = newAttempt(tsaGradingErrorId, userId, examId, "TSA", "SCORE_AND_ANSWERS");
        tsaGradingError.open(1, NOW, NOW.plusSeconds(3600));
        tsaGradingError.close(EndReason.SUBMITTED, NOW.plusSeconds(60), NOW.plusSeconds(60));
        tsaGradingError.markGradingError("ERR", NOW.plusSeconds(70));
        when(guard.requireOwnedAttempt(tsaGradingErrorId, userId)).thenReturn(tsaGradingError);
        when(entitlementPort.benefitsOf(tsaGradingErrorId))
                .thenReturn(new EntitlementBenefits(
                        UUID.randomUUID(), examId, Map.of(), "SCORE_AND_ANSWERS", List.of(), 1));
        when(partRepo.findByAttemptIdOrderByOrdAsc(tsaGradingErrorId)).thenReturn(List.of());
        assertThat(service.getResult(tsaGradingErrorId).scoringPresentation())
                .isEqualTo(ScoringPresentation.forKind("TSA"));

        UUID hsaGradingId = UUID.randomUUID();
        Attempt hsaGrading = newAttempt(hsaGradingId, userId, examId, "HSA", "SCORE_AND_ANSWERS");
        hsaGrading.open(1, NOW, NOW.plusSeconds(3600));
        hsaGrading.close(EndReason.SUBMITTED, NOW.plusSeconds(60), NOW.plusSeconds(60));
        when(guard.requireOwnedAttempt(hsaGradingId, userId)).thenReturn(hsaGrading);
        when(entitlementPort.benefitsOf(hsaGradingId))
                .thenReturn(new EntitlementBenefits(
                        UUID.randomUUID(), examId, Map.of(), "SCORE_AND_ANSWERS", List.of(), 1));
        when(partRepo.findByAttemptIdOrderByOrdAsc(hsaGradingId)).thenReturn(List.of());
        assertThat(service.getResult(hsaGradingId).scoringPresentation()).isNull();

        JsonNode matchSnap = objectMapper.readTree("""
                {
                  "content": "<p>Match</p>",
                  "body": {
                    "type": "MATCHING",
                    "reuseRight": false,
                    "left": [{"id": "l1", "content": "L1"}, {"id": "l2", "content": "L2"}],
                    "right": [{"id": "r1", "content": "R1"}, {"id": "r2", "content": "R2"}],
                    "pairs": [{"leftId": "l1", "rightId": "r1"}, {"leftId": "l2", "rightId": "r2"}]
                  }
                }
                """);
        AnswerValue matchAns = new AnswerValue.Matching(Map.of("l1", "r1", "l2", "r1"));

        UUID tsaScoredId = UUID.randomUUID();
        UUID tsaPartId = UUID.randomUUID();
        UUID matchQuestionId = UUID.randomUUID();
        Attempt tsaScored = newAttempt(tsaScoredId, userId, examId, "TSA", "SCORE_AND_ANSWERS");
        tsaScored.open(1, NOW, NOW.plusSeconds(3600));
        tsaScored.close(EndReason.SUBMITTED, NOW.plusSeconds(60), NOW.plusSeconds(60));
        tsaScored.applyGradingResult(false, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, Map.of(), NOW.plusSeconds(65), NOW.plusSeconds(65));
        AttemptPart tsaPart = AttemptPart.createPending(
                tsaPartId, tsaScoredId, "P1", "Phần 1", 0, 60, 1, BigDecimal.ONE, 1L);
        tsaPart.open(NOW, NOW.plusSeconds(3600));
        tsaPart.close(PartCloseReason.ATTEMPT_SUBMITTED, NOW.plusSeconds(60));
        AttemptItem tsaMatchItem = AttemptItem.create(
                UUID.randomUUID(), tsaScoredId, tsaPartId, null, "sec-1", null, "blk-1",
                null, 0, 1, 1, matchQuestionId, 1, QuestionType.MATCHING, BigDecimal.ONE, List.of("r1", "r2"));
        tsaMatchItem.recordAnswer(matchAns, 1L, NOW);
        ItemGradeResult tsaMatchRes = ItemGrader.grade(
                QuestionType.MATCHING, matchSnap, matchAns, BigDecimal.ONE, GradingPolicies.forKind("TSA"));
        tsaMatchItem.recordGrading(tsaMatchRes.earnedPoints(), tsaMatchRes.outcome(), tsaMatchRes.gradingDetail());

        when(guard.requireOwnedAttempt(tsaScoredId, userId)).thenReturn(tsaScored);
        when(entitlementPort.benefitsOf(tsaScoredId))
                .thenReturn(new EntitlementBenefits(
                        UUID.randomUUID(), examId, Map.of(), "SCORE_AND_ANSWERS", List.of(), 1));
        when(partRepo.findByAttemptIdOrderByOrdAsc(tsaScoredId)).thenReturn(List.of(tsaPart));
        when(itemRepo.findByAttemptIdOrderByPartIdAscOrdAsc(tsaScoredId)).thenReturn(List.of(tsaMatchItem));
        when(publishedExamPort.loadVersion(examId, 1)).thenReturn(Optional.empty());
        when(sourcePort.loadVersions(anyList()))
                .thenReturn(List.of(new Version(new VersionKey(matchQuestionId, 1), matchSnap)));

        AttemptResultResponse tsaResult = service.getResult(tsaScoredId);
        assertThat(tsaResult.scoringPresentation()).isEqualTo(ScoringPresentation.forKind("TSA"));

        AttemptReviewResponse tsaReview = service.getReview(tsaScoredId, null);
        assertThat(tsaReview.scoringPresentation()).isEqualTo(ScoringPresentation.forKind("TSA"));
        ReviewItemView tsaItemView = tsaReview.items().getFirst();
        assertThat(tsaItemView.outcome()).isEqualTo(ItemOutcome.WRONG);
        assertThat(tsaItemView.earnedPoints()).isEqualByComparingTo("0");
        assertThat(tsaItemView.gradingDetail().pairResults())
                .allSatisfy(pair -> assertThat(pair.pointsEarned()).isNull());
        JsonNode tsaReviewJson = objectMapper.readTree(objectMapper.writeValueAsString(tsaReview));
        JsonNode pairNodes = tsaReviewJson.path("items").get(0).path("gradingDetail").path("pairResults");
        assertThat(pairNodes).hasSize(2);
        for (JsonNode pairNode : pairNodes) {
            assertThat(pairNode.has("pointsEarned")).isFalse();
        }

        UUID hsaScoredId = UUID.randomUUID();
        UUID hsaPartId = UUID.randomUUID();
        Attempt hsaScored = newAttempt(hsaScoredId, userId, examId, "HSA", "SCORE_AND_ANSWERS");
        hsaScored.open(1, NOW, NOW.plusSeconds(3600));
        hsaScored.close(EndReason.SUBMITTED, NOW.plusSeconds(60), NOW.plusSeconds(60));
        hsaScored.applyGradingResult(false, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, Map.of(), NOW.plusSeconds(65), NOW.plusSeconds(65));
        AttemptPart hsaPart = AttemptPart.createPending(
                hsaPartId, hsaScoredId, "P1", "Phần 1", 0, 60, 1, BigDecimal.ONE, 1L);
        hsaPart.open(NOW, NOW.plusSeconds(3600));
        hsaPart.close(PartCloseReason.ATTEMPT_SUBMITTED, NOW.plusSeconds(60));
        AttemptItem hsaMatchItem = AttemptItem.create(
                UUID.randomUUID(), hsaScoredId, hsaPartId, null, "sec-1", null, "blk-1",
                null, 0, 1, 1, matchQuestionId, 1, QuestionType.MATCHING, BigDecimal.ONE, List.of("r1", "r2"));
        hsaMatchItem.recordAnswer(matchAns, 1L, NOW);
        ItemGradeResult hsaMatchRes = ItemGrader.grade(
                QuestionType.MATCHING, matchSnap, matchAns, BigDecimal.ONE, GradingPolicies.forKind("HSA"));
        hsaMatchItem.recordGrading(hsaMatchRes.earnedPoints(), hsaMatchRes.outcome(), hsaMatchRes.gradingDetail());

        when(guard.requireOwnedAttempt(hsaScoredId, userId)).thenReturn(hsaScored);
        when(entitlementPort.benefitsOf(hsaScoredId))
                .thenReturn(new EntitlementBenefits(
                        UUID.randomUUID(), examId, Map.of(), "SCORE_AND_ANSWERS", List.of(), 1));
        when(partRepo.findByAttemptIdOrderByOrdAsc(hsaScoredId)).thenReturn(List.of(hsaPart));
        when(itemRepo.findByAttemptIdOrderByPartIdAscOrdAsc(hsaScoredId)).thenReturn(List.of(hsaMatchItem));

        AttemptResultResponse hsaResult = service.getResult(hsaScoredId);
        assertThat(hsaResult.scoringPresentation()).isNull();

        AttemptReviewResponse hsaReview = service.getReview(hsaScoredId, null);
        assertThat(hsaReview.scoringPresentation()).isNull();
        JsonNode hsaReviewJson = objectMapper.readTree(objectMapper.writeValueAsString(hsaReview));
        assertThat(hsaReviewJson.has("scoringPresentation")).isFalse();
        assertThat(hsaReviewJson.path("items").get(0).path("gradingDetail").path("pairResults").get(0).has("pointsEarned"))
                .isTrue();
    }

    private void verifyPreviewGradingServiceWiring() {
        UUID examId = UUID.randomUUID();
        UUID tsaPreviewId = UUID.randomUUID();
        UUID vsatPreviewId = UUID.randomUUID();

        PreviewPaperPort previewPaperPort = mock(PreviewPaperPort.class);
        QuestionSourcePort questionSourcePort = mock(QuestionSourcePort.class);
        AnswerValueValidator validator = mock(AnswerValueValidator.class);

        when(previewPaperPort.load(examId, tsaPreviewId))
                .thenReturn(new PreviewPaper(examId, 1, 1L, "TSA", "PER_PART", 150, List.of()));
        when(previewPaperPort.load(examId, vsatPreviewId))
                .thenReturn(new PreviewPaper(examId, 1, 1L, "VSAT", "SHARED", 60, List.of()));

        PreviewGradingService service =
                new PreviewGradingService(previewPaperPort, questionSourcePort, validator);

        PreviewTrialPaperResponse tsaPaper = service.getPaper(examId, tsaPreviewId);
        assertThat(tsaPaper.scoringPresentation()).isEqualTo(ScoringPresentation.forKind("TSA"));

        PreviewTrialPaperResponse vsatPaper = service.getPaper(examId, vsatPreviewId);
        assertThat(vsatPaper.scoringPresentation()).isNull();
    }

    private static Attempt newAttempt(
            UUID attemptId, UUID userId, UUID examId, String kindCode, String resultView) {
        return Attempt.start(
                attemptId,
                userId,
                examId,
                1,
                UUID.randomUUID(),
                UUID.randomUUID(),
                kindCode + " Exam",
                UUID.randomUUID(),
                kindCode,
                "FULL",
                null,
                null,
                AttemptTiming.PER_PART,
                NavigationMode.SEQUENTIAL,
                Map.of(),
                1L,
                UUID.randomUUID(),
                resultView,
                "RAW",
                null,
                BigDecimal.TEN,
                "idem-" + attemptId,
                NOW);
    }

    private static PublishedVersion publishedVersion(UUID examId, String kindCode, String timing) {
        return new PublishedVersion(
                examId,
                1,
                "SERVING",
                "PUBLISHED",
                NOW,
                kindCode + "-01",
                kindCode + " Exam",
                UUID.randomUUID(),
                kindCode,
                "FULL",
                null,
                null,
                "STANDARD",
                timing,
                150,
                BigDecimal.TEN,
                null,
                "RAW",
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null);
    }

    private static void assertTsaScoringPresentationJson(JsonNode root) {
        assertThat(root.has("scoringPresentation")).isTrue();
        JsonNode sp = root.get("scoringPresentation");
        assertThat(sp.path("wholeItem")).hasSize(2);
        assertThat(sp.path("wholeItem").get(0).asText()).isEqualTo("TRUE_FALSE");
        assertThat(sp.path("wholeItem").get(1).asText()).isEqualTo("MATCHING");
        assertThat(sp.path("matchingLabel").asText()).isEqualTo("DRAG_DROP");
    }

    private static void assertExistingNullFieldsSerialized(JsonNode root, String... fields) {
        for (String field : fields) {
            assertThat(root.has(field))
                    .as("Existing null field '%s' must remain serialized in JSON", field)
                    .isTrue();
            assertThat(root.get(field).isNull())
                    .as("Existing null field '%s' must serialize as JSON null", field)
                    .isTrue();
        }
    }
}
