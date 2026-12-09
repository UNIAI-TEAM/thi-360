package vn.unicom.thi360.ai.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext;
import vn.unicom.thi360.ai.application.explanation.ExplanationOutput;
import vn.unicom.thi360.ai.application.explanation.ExplanationPromptBuilder;
import vn.unicom.thi360.ai.application.explanation.ExplanationSchemaValidator;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.qa.ExplanationQaRunner.ExplanationQaCase;
import vn.unicom.thi360.ai.qa.ExplanationQaRunner.MediaSpec;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaCriterion;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaMustReject;
import vn.unicom.thi360.attempt.application.AudioDurationReader;
import vn.unicom.thi360.attempt.spi.AudioDurationPort;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.AssetPlace;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Outcome;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class ExplanationQaCaseSetTest {

    private static final Set<String> REQUIRED_REJECT_TYPES = Set.of(
            "REPEAT_ANSWER_ONLY", "SPECULATION", "WRONG_VERDICT");
    private static final Set<QuestionType> EXPLAINABLE_TYPES = Set.of(
            QuestionType.SINGLE_CHOICE,
            QuestionType.MULTIPLE_CHOICE,
            QuestionType.TRUE_FALSE,
            QuestionType.SHORT_ANSWER,
            QuestionType.CLOZE,
            QuestionType.MATCHING);
    private static final Set<Outcome> EXPLAINABLE_OUTCOMES = Set.of(
            Outcome.WRONG, Outcome.PARTIAL, Outcome.CORRECT, Outcome.BLANK);

    private final List<ExplanationQaCase> cases =
            QaRunnerSupport.loadCases(ExplanationQaRunner.CASES_RESOURCE, ExplanationQaCase.class);

    @Test
    void hasExactlyThirtyUniqueCasesWithRequiredR5Distribution() {
        assertThat(cases).hasSize(30);

        List<String> ids = cases.stream().map(ExplanationQaCase::id).toList();
        assertThat(ids).doesNotHaveDuplicates().allMatch(id -> id != null && !id.isBlank());

        Set<String> locales = cases.stream().map(ExplanationQaCase::locale).collect(Collectors.toSet());
        assertThat(locales).containsExactlyInAnyOrder("vi", "en");

        Set<QuestionType> types = cases.stream().map(ExplanationQaCase::questionType).collect(Collectors.toSet());
        assertThat(types).containsExactlyInAnyOrderElementsOf(EXPLAINABLE_TYPES);
        assertThat(types).doesNotContain(QuestionType.ESSAY, QuestionType.QUESTION_SET);

        Set<Outcome> outcomes = cases.stream().map(ExplanationQaCase::outcome).collect(Collectors.toSet());
        assertThat(outcomes).containsExactlyInAnyOrderElementsOf(EXPLAINABLE_OUTCOMES);
        assertThat(outcomes).doesNotContain(Outcome.PENDING_REVIEW);

        long shuffledVi = cases.stream().filter(c -> c.shuffled() && "vi".equals(c.locale())).count();
        long shuffledEn = cases.stream().filter(c -> c.shuffled() && "en".equals(c.locale())).count();
        assertThat(shuffledVi).isGreaterThanOrEqualTo(1);
        assertThat(shuffledEn).isGreaterThanOrEqualTo(1);

        long imageCases = cases.stream()
                .filter(c -> c.media().stream().anyMatch(m -> "IMAGE".equalsIgnoreCase(m.kind())))
                .count();
        long audioCases = cases.stream()
                .filter(c -> c.media().stream().anyMatch(m -> "AUDIO".equalsIgnoreCase(m.kind())))
                .count();
        assertThat(imageCases).isGreaterThanOrEqualTo(4);
        assertThat(audioCases).isGreaterThanOrEqualTo(2);
    }

    @Test
    void everyCaseHasCriteriaAndAllThreeMustRejectCategoriesAreCovered() {
        for (ExplanationQaCase qaCase : cases) {
            assertThat(qaCase.criteria()).as("criteria for %s", qaCase.id()).isNotEmpty();

            List<String> codes = qaCase.criteria().stream().map(QaCriterion::code).toList();
            assertThat(codes).as("unique criterion codes for %s", qaCase.id()).doesNotHaveDuplicates();
            assertThat(qaCase.criteria()).allSatisfy(c -> {
                assertThat(c.code()).isNotBlank();
                assertThat(c.label()).isNotBlank();
                assertThat(c.description()).isNotBlank();
            });

            assertThat(codes).as("%s criteria", qaCase.id()).contains("DECISIVE_FACT", "NO_KEY_CONTRADICTION");
            assertThat(qaCase.criteria().stream()
                    .filter(c -> "NO_KEY_CONTRADICTION".equals(c.code()))
                    .findFirst())
                    .isPresent()
                    .get()
                    .extracting(QaCriterion::fatal)
                    .isEqualTo(true);

            if (qaCase.outcome() == Outcome.WRONG) {
                assertThat(codes).as("WRONG case %s", qaCase.id()).contains("CHOSEN_SPECIFICITY");
            }
            if (qaCase.outcome() == Outcome.PARTIAL) {
                assertThat(codes).as("PARTIAL case %s", qaCase.id()).contains("MISSING_PARTS_COMPLETE");
            }
            if (qaCase.shuffled()) {
                assertThat(codes).as("shuffled case %s", qaCase.id()).contains("SHUFFLED_LABEL_ACCURACY");
            }
            if (!qaCase.media().isEmpty()) {
                assertThat(codes).as("media case %s", qaCase.id()).contains("MEDIA_GROUNDING");
            }

            Set<String> codeSet = Set.copyOf(codes);
            for (QaMustReject mr : qaCase.mustReject()) {
                assertThat(REQUIRED_REJECT_TYPES).contains(mr.type());
                assertThat(mr.reason()).isNotBlank();
                assertThat(mr.failedCriteria()).isNotEmpty().allSatisfy(fc -> assertThat(codeSet).contains(fc));
                if ("WRONG_VERDICT".equals(mr.type())) {
                    assertThat(mr.failedCriteria()).contains("NO_KEY_CONTRADICTION");
                }
                assertThat(mr.output()).isNotNull();
            }
        }

        Set<String> presentRejectTypes = cases.stream()
                .flatMap(c -> c.mustReject().stream())
                .map(QaMustReject::type)
                .collect(Collectors.toSet());
        assertThat(presentRejectTypes).containsExactlyInAnyOrderElementsOf(REQUIRED_REJECT_TYPES);
    }

    @Test
    void mediaFixturesExistAndAreValidImagesOrWaveAudio() {
        AudioDurationPort audioDurationReader = new AudioDurationReader(
                mock(JdbcTemplate.class), mock(QuestionAssetContentPort.class), Clock.systemUTC());
        for (ExplanationQaCase qaCase : cases) {
            for (MediaSpec media : qaCase.media()) {
                assertThat(media.assetId()).isNotNull();
                assertThat(media.place()).isNotNull();
                assertThat(media.mime()).isNotBlank();
                assertThat(media.fallbackText()).isNotBlank();

                byte[] bytes = QaRunnerSupport.loadResourceBytes(media.resource());
                assertThat(bytes.length).as("fixture %s", media.resource()).isGreaterThan(16);

                if ("IMAGE".equalsIgnoreCase(media.kind())) {
                    assertThat(media.mime()).startsWith("image/");
                    assertThat(bytes[0]).isEqualTo((byte) 0x89);
                    assertThat(bytes[1]).isEqualTo((byte) 0x50);
                    assertThat(bytes[2]).isEqualTo((byte) 0x4E);
                    assertThat(bytes[3]).isEqualTo((byte) 0x47);
                    if (media.place() == AssetPlace.STEM) {
                        assertThat(qaCase.payload().stemHtml())
                                .contains("data-asset-id=\"" + media.assetId() + "\"");
                    }
                } else if ("AUDIO".equalsIgnoreCase(media.kind())) {
                    assertThat(media.mime()).startsWith("audio/");
                    String riff = new String(bytes, 0, 4, StandardCharsets.US_ASCII);
                    String wave = new String(bytes, 8, 4, StandardCharsets.US_ASCII);
                    assertThat(riff).isEqualTo("RIFF");
                    assertThat(wave).isEqualTo("WAVE");
                    AudioDurationPort.Duration duration = audioDurationReader.read(bytes, media.mime());
                    assertThat(duration.readable())
                            .as("AudioDurationReader readable for %s", media.resource())
                            .isTrue();
                    assertThat(duration.seconds())
                            .as("AudioDurationReader positive duration for %s", media.resource())
                            .isPositive();
                }
            }
        }
    }

    @Test
    void everyCaseBuildsPromptAndReferenceSamplePassesExplanationSchemaValidator() throws Exception {
        ExplanationSchemaValidator validator = new ExplanationSchemaValidator(QaRunnerSupport.objectMapper());
        for (ExplanationQaCase qaCase : cases) {
            ExplanationContext context = qaCase.toContext();
            Map<MediaAssetRef, MediaTexts.Entry> mediaEntries = new LinkedHashMap<>();
            for (MediaSpec media : qaCase.media()) {
                MediaAssetRef ref = new MediaAssetRef(media.assetId(), media.mediaKind());
                mediaEntries.put(
                        ref,
                        new MediaTexts.Entry(
                                media.assetId(), "fixture-digest", media.mediaKind(), media.fallbackText(), "fixture"));
            }
            ModelRequest.TextPrompt prompt = ExplanationPromptBuilder.build(context, new MediaTexts(mediaEntries));
            assertThat(prompt.systemPrompt()).isNotBlank();
            assertThat(prompt.userPrompt()).isNotBlank();
            assertThat(prompt.userPrompt()).doesNotContain("/api/v1/admin/question-assets/");

            for (MediaSpec media : qaCase.media()) {
                assertThat(prompt.userPrompt())
                        .as("media text injected into prompt for %s", qaCase.id())
                        .contains(media.fallbackText());
            }

            assertThat(qaCase.sample()).as("reference sample for %s", qaCase.id()).isNotNull();
            String sampleJson = QaRunnerSupport.objectMapper().writeValueAsString(qaCase.sample());
            ParseResult<ExplanationOutput> parsed = validator.parse(context, sampleJson);
            assertThat(parsed)
                    .as("reference sample schema validation for %s", qaCase.id())
                    .isInstanceOf(ParseResult.Valid.class);

            for (QaMustReject mr : qaCase.mustReject()) {
                String rejectJson = QaRunnerSupport.objectMapper().writeValueAsString(mr.output());
                ParseResult<ExplanationOutput> rejectParsed = validator.parse(context, rejectJson);
                assertThat(rejectParsed)
                        .as("mustReject calibration output must be schema-valid for %s (%s)", qaCase.id(), mr.type())
                        .isInstanceOf(ParseResult.Valid.class);
            }
        }
    }

    @Test
    void caseSetContainsNoApiKeysOrForbiddenBrandReferences() {
        String raw = new String(
                QaRunnerSupport.loadResourceBytes(ExplanationQaRunner.CASES_RESOURCE), StandardCharsets.UTF_8);
        assertThat(raw).doesNotContain("sk-proj-").doesNotContain("sk-live-").doesNotContain("hsavnu.edu.vn");
    }
}
