package vn.unicom.thi360.ai.qa;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Asset;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.ClozeBlank;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.MatchingPair;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.MatchingSide;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Option;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Statement;
import vn.unicom.thi360.ai.application.explanation.ExplanationOutput;
import vn.unicom.thi360.ai.application.explanation.ExplanationPromptBuilder;
import vn.unicom.thi360.ai.application.explanation.ExplanationSchemaValidator;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaCalibrationRow;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaCaseResult;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaCriterion;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaMustReject;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaRunReport;
import vn.unicom.thi360.ai.qa.QaRunnerSupport.QaTargetConfig;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.AssetPlace;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Outcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Tag("ai-qa")
class ExplanationQaRunner {

    static final String CASES_RESOURCE = "ai/qa/explanation/cases.json";
    static final int PASS_THRESHOLD = 27;

    private static final String IMAGE_SYSTEM_PROMPT =
            "Describe the educational question image accurately in concise plain text without HTML or URLs.";
    private static final String IMAGE_USER_PROMPT =
            "Describe all text, labels, numbers, axes, figures, and diagrams shown in this image.";

    record MediaSpec(
            UUID assetId,
            String kind,
            AssetPlace place,
            String placeLabel,
            String mime,
            String resource,
            String fallbackText) {
        MediaKind mediaKind() {
            return "AUDIO".equalsIgnoreCase(kind)
                    ? MediaKind.AUDIO_TRANSCRIPT
                    : MediaKind.IMAGE_DESCRIPTION;
        }
    }

    record PayloadSpec(
            String questionCode,
            String parentPassageHtml,
            String stemHtml,
            String solutionHtml,
            List<Option> options,
            List<Statement> statements,
            List<ClozeBlank> blanks,
            List<MatchingSide> matchingLeft,
            List<MatchingSide> matchingRight,
            List<MatchingPair> matchingPairs,
            List<String> expectedShortAnswers,
            String studentShortAnswer) {}

    record ExplanationQaCase(
            String id,
            String locale,
            QuestionType questionType,
            Outcome outcome,
            boolean shuffled,
            List<MediaSpec> media,
            PayloadSpec payload,
            List<QaCriterion> criteria,
            List<QaMustReject> mustReject,
            JsonNode sample) {

        ExplanationQaCase {
            media = media == null ? List.of() : List.copyOf(media);
            criteria = criteria == null ? List.of() : List.copyOf(criteria);
            mustReject = mustReject == null ? List.of() : List.copyOf(mustReject);
        }

        ExplanationContext toContext() {
            List<Asset> assets = media.stream()
                    .map(m -> new Asset(
                            m.assetId(),
                            m.place(),
                            m.placeLabel(),
                            m.mime(),
                            ExplanationContext.classifyMime(m.mime())))
                    .toList();
            UUID stableId = UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8));
            return new ExplanationContext(
                    stableId,
                    stableId,
                    stableId,
                    locale,
                    stableId,
                    1,
                    payload.questionCode(),
                    questionType,
                    true,
                    outcome,
                    payload.parentPassageHtml(),
                    payload.stemHtml(),
                    payload.solutionHtml(),
                    payload.options(),
                    payload.statements(),
                    payload.blanks(),
                    payload.matchingLeft(),
                    payload.matchingRight(),
                    payload.matchingPairs(),
                    payload.expectedShortAnswers(),
                    payload.studentShortAnswer(),
                    "",
                    "",
                    assets);
        }
    }

    @Test
    void runExplanationQaSuiteAndExportGradingSheet() throws IOException {
        List<ExplanationQaCase> cases = QaRunnerSupport.loadCases(CASES_RESOURCE, ExplanationQaCase.class);
        assertThat(cases).hasSize(30);

        boolean fakeMode = QaRunnerSupport.isFakeMode();
        ExplanationSchemaValidator validator = new ExplanationSchemaValidator(QaRunnerSupport.objectMapper());
        Path outputDir = QaRunnerSupport.outputDirectory();

        QaRunReport report;
        QaTargetConfig targets;
        if (fakeMode) {
            try (FakeAiProvider fakeProvider = new FakeAiProvider()) {
                fakeProvider.expectKey(QaRunnerSupport.FAKE_API_KEY);
                targets = QaRunnerSupport.resolveFakeTargets(fakeProvider);
                ModelGateway gateway = QaRunnerSupport.createGateway(targets.timeout());
                report = executeSuite(cases, gateway, targets, validator, fakeProvider);
                long expectedMediaCalls = cases.stream().mapToLong(c -> c.media().size()).sum();
                assertThat(fakeProvider.requestCount()).isEqualTo((int) (cases.size() + expectedMediaCalls));
            }
        } else {
            targets = QaRunnerSupport.resolveRealTargets();
            ModelGateway gateway = QaRunnerSupport.createGateway(targets.timeout());
            report = executeSuite(cases, gateway, targets, validator, null);
        }

        Path sheetPath = QaRunnerSupport.writeGradingSheet(report, outputDir, "explanation");
        Path jsonPath = outputDir.resolve("explanation-results.json");
        assertThat(sheetPath).exists();
        assertThat(jsonPath).exists();
        String markdown = Files.readString(sheetPath, StandardCharsets.UTF_8);
        String jsonReport = Files.readString(jsonPath, StandardCharsets.UTF_8);

        for (String col : QaRunnerSupport.collectCriterionColumns(report.results())) {
            assertThat(markdown).contains("| " + col + " |");
        }
        for (ExplanationQaCase qaCase : cases) {
            assertThat(markdown).contains("| " + qaCase.id() + " |");
        }
        assertThat(markdown).contains("REPEAT_ANSWER_ONLY");
        assertThat(markdown).contains("SPECULATION");
        assertThat(markdown).contains("WRONG_VERDICT");
        assertNoSecretLeaked(markdown, jsonReport, targets);

        if (fakeMode) {
            assertThat(report.results())
                    .allSatisfy(r -> assertThat(r.schemaValid())
                            .as("case %s schema error: %s", r.caseId(), r.schemaError())
                            .isTrue());
        }
    }

    private static QaRunReport executeSuite(
            List<ExplanationQaCase> cases,
            ModelGateway gateway,
            QaTargetConfig targets,
            ExplanationSchemaValidator validator,
            FakeAiProvider fakeProvider) {
        List<QaCaseResult> results = new ArrayList<>(cases.size());
        List<QaCalibrationRow> calibrationRows = new ArrayList<>();

        for (ExplanationQaCase qaCase : cases) {
            ExplanationContext context = qaCase.toContext();
            Map<String, String> mediaSummary = new LinkedHashMap<>();
            MediaTexts mediaTexts;
            String mediaFailure = null;
            try {
                mediaTexts = resolveMediaTexts(qaCase, gateway, targets, fakeProvider, mediaSummary);
            } catch (IllegalStateException ex) {
                if (targets.fakeMode()) {
                    throw ex;
                }
                mediaTexts = null;
                mediaFailure = ex.getMessage();
            }

            boolean schemaValid = false;
            String schemaError = null;
            String modelReturned = null;
            String rawResponse = "";
            if (mediaFailure != null) {
                schemaError = "MEDIA_FAILED: " + mediaFailure;
            } else {
                ModelRequest.TextPrompt prompt = ExplanationPromptBuilder.build(context, mediaTexts);
                if (fakeProvider != null) {
                    String fakeJson = writeJsonCompact(qaCase.sample());
                    fakeProvider.chatReply(fakeJson, targets.mainTarget().model(), 240, 120);
                }

                CallOutcome outcome = QaRunnerSupport.callWithRetry(
                        gateway, targets.mainTarget(), prompt, targets.timeout());

                if (outcome instanceof CallOutcome.Ok ok) {
                    modelReturned = ok.modelReturned();
                    rawResponse = ok.text();
                    ParseResult<ExplanationOutput> parsed = validator.parse(context, ok.text());
                    if (parsed instanceof ParseResult.Valid<ExplanationOutput>) {
                        schemaValid = true;
                    } else if (parsed instanceof ParseResult.Invalid<ExplanationOutput> invalid) {
                        schemaError = invalid.reason();
                    }
                } else if (outcome instanceof CallOutcome.Retryable retryable) {
                    schemaError = "CALL_FAILED: " + retryable.outcome() + " (" + retryable.detail() + ")";
                } else if (outcome instanceof CallOutcome.Fatal fatal) {
                    schemaError = "CALL_FAILED: " + fatal.outcome() + " (" + fatal.detail() + ")";
                } else {
                    schemaError = "CALL_FAILED: unknown";
                }
            }

            String category = buildCategorySummary(qaCase);
            results.add(new QaCaseResult(
                    qaCase.id(),
                    qaCase.locale(),
                    category,
                    schemaValid,
                    schemaError,
                    modelReturned,
                    rawResponse,
                    mediaSummary,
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
                "Giải thích câu hỏi (R-5 / AC-29)",
                Instant.now(),
                targets.fakeMode(),
                targets.mainTarget().model(),
                PASS_THRESHOLD,
                cases.size(),
                results,
                calibrationRows);
    }

    private static MediaTexts resolveMediaTexts(
            ExplanationQaCase qaCase,
            ModelGateway gateway,
            QaTargetConfig targets,
            FakeAiProvider fakeProvider,
            Map<String, String> mediaSummary) {
        if (qaCase.media().isEmpty()) {
            return MediaTexts.empty();
        }
        Map<MediaAssetRef, MediaTexts.Entry> entries = new LinkedHashMap<>();
        for (MediaSpec media : qaCase.media()) {
            byte[] bytes = QaRunnerSupport.loadResourceBytes(media.resource());
            MediaKind mediaKind = media.mediaKind();
            String resolvedText;
            String modelUsed;

            if (mediaKind == MediaKind.IMAGE_DESCRIPTION) {
                if (fakeProvider != null) {
                    fakeProvider.chatReply(media.fallbackText(), targets.visionTarget().model(), 160, 50);
                }
                ModelRequest.ImagePrompt req = new ModelRequest.ImagePrompt(
                        IMAGE_SYSTEM_PROMPT, IMAGE_USER_PROMPT, bytes, media.mime());
                CallOutcome outcome = QaRunnerSupport.callWithRetry(
                        gateway, targets.visionTarget(), req, targets.timeout());
                if (outcome instanceof CallOutcome.Ok ok) {
                    resolvedText = ok.text();
                    modelUsed = ok.modelReturned();
                } else {
                    throw new IllegalStateException(
                            "Vision step failed for " + qaCase.id() + "/" + media.resource() + ": " + outcome);
                }
            } else {
                if (targets.sttTarget() == null) {
                    throw new IllegalStateException(
                            "Missing STT configuration (ELEVENLABS_API_KEY) required for audio case " + qaCase.id());
                }
                if (fakeProvider != null) {
                    fakeProvider.elevenLabsReply(media.fallbackText(), targets.sttTarget().model(), 8);
                }
                String fileName = Path.of(media.resource()).getFileName().toString();
                ModelRequest.AudioTranscription req = new ModelRequest.AudioTranscription(
                        bytes, media.mime(), fileName);
                CallOutcome outcome = QaRunnerSupport.callWithRetry(
                        gateway, targets.sttTarget(), req, targets.timeout());
                if (outcome instanceof CallOutcome.Ok ok) {
                    resolvedText = ok.text();
                    modelUsed = ok.modelReturned();
                } else {
                    throw new IllegalStateException(
                            "STT step failed for " + qaCase.id() + "/" + media.resource() + ": " + outcome);
                }
            }

            MediaAssetRef ref = new MediaAssetRef(media.assetId(), mediaKind);
            entries.put(ref, new MediaTexts.Entry(media.assetId(), "qa-fixture", mediaKind, resolvedText, modelUsed));
            mediaSummary.put(media.kind() + ":" + Path.of(media.resource()).getFileName(), resolvedText);
        }
        return new MediaTexts(entries);
    }

    private static String buildCategorySummary(ExplanationQaCase qaCase) {
        StringBuilder sb = new StringBuilder();
        sb.append(qaCase.questionType().name()).append(" / ").append(qaCase.outcome().name());
        if (qaCase.shuffled()) {
            sb.append(" / đảo");
        }
        for (MediaSpec media : qaCase.media()) {
            sb.append(" / ").append(media.kind());
        }
        return sb.toString();
    }

    private static void assertNoSecretLeaked(String markdown, String jsonReport, QaTargetConfig targets) {
        List<String> keys = new ArrayList<>();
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
