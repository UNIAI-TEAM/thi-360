package vn.unicom.thi360.ai.explanation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Asset;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.AssetCategory;
import vn.unicom.thi360.ai.application.explanation.ExplanationEligibility;
import vn.unicom.thi360.ai.application.explanation.ExplanationEligibilityEvaluator;
import vn.unicom.thi360.ai.application.explanation.ExplanationEligibilityEvaluator.Input;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.domain.StoredConnection;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.AssetPlace;

class ExplanationEligibilityTest {

    @Test
    void hiddenForIneligibleItemsEvenWhenPublishedOrEntitled() {
        ExplanationEligibility result = ExplanationEligibilityEvaluator.evaluate(
                new Input(false, true, true, true, true, true, true, List.of()),
                (id, kind) -> true);
        assertThat(result).isEqualTo(ExplanationEligibility.HIDDEN);
    }

    @Test
    void situation1_publishedOutputIsReadableEvenWhenNoBenefitOrAiAndSubModelsDisabled() {
        Asset uncachedImage = new Asset(
                UUID.randomUUID(), AssetPlace.STEM, null, "image/png", AssetCategory.IMAGE);
        ExplanationEligibility result = ExplanationEligibilityEvaluator.evaluate(
                new Input(true, true, false, false, false, false, false, List.of(uncachedImage)),
                (id, kind) -> false);
        assertThat(result).isEqualTo(ExplanationEligibility.READABLE);
    }

    @Test
    void noBenefitTakesPrecedenceOverPausedAndMediaUnsupportedWhenUnpublished() {
        Asset pdf = new Asset(
                UUID.randomUUID(), AssetPlace.ATTACHMENT, null, "application/pdf", AssetCategory.UNSUPPORTED);
        ExplanationEligibility result = ExplanationEligibilityEvaluator.evaluate(
                new Input(true, false, false, false, false, false, false, List.of(pdf)),
                (id, kind) -> false);
        assertThat(result).isEqualTo(ExplanationEligibility.NO_BENEFIT);
    }

    @Test
    void situation2_allMediaCachedIsCreatableEvenWhenVisionAndSttDisabled() {
        UUID imgId = UUID.randomUUID();
        UUID audioId = UUID.randomUUID();
        List<Asset> assets = List.of(
                new Asset(imgId, AssetPlace.OPTION, "A", "image/png", AssetCategory.IMAGE),
                new Asset(audioId, AssetPlace.PARENT_ATTACHMENT, null, "audio/mpeg", AssetCategory.AUDIO));
        Set<UUID> cached = Set.of(imgId, audioId);

        ExplanationEligibility result = ExplanationEligibilityEvaluator.evaluate(
                new Input(true, false, true, true, true, false, false, assets),
                (id, kind) -> cached.contains(id));
        assertThat(result).isEqualTo(ExplanationEligibility.CREATABLE);
    }

    @Test
    void situation3_uncachedMediaWithRequiredSubModelsConfiguredIsCreatableWithoutCheckingCache() {
        UUID imgId = UUID.randomUUID();
        UUID audioId = UUID.randomUUID();
        List<Asset> assets = List.of(
                new Asset(imgId, AssetPlace.STEM, null, "image/png", AssetCategory.IMAGE),
                new Asset(audioId, AssetPlace.PARENT_ATTACHMENT, null, "audio/mpeg", AssetCategory.AUDIO));

        ExplanationEligibility result = ExplanationEligibilityEvaluator.evaluate(
                new Input(true, false, true, true, true, true, true, assets),
                (id, kind) -> {
                    throw new AssertionError("Should not load bytes when sub-model is configured");
                });
        assertThat(result).isEqualTo(ExplanationEligibility.CREATABLE);
    }

    @Test
    void situation4_partialCachedWithMissingSubModelOrPdfReturnsMediaUnsupported() {
        UUID cachedImgId = UUID.randomUUID();
        UUID uncachedAudioId = UUID.randomUUID();
        List<Asset> mixed = List.of(
                new Asset(cachedImgId, AssetPlace.STEM, null, "image/png", AssetCategory.IMAGE),
                new Asset(uncachedAudioId, AssetPlace.PARENT_ATTACHMENT, null, "audio/mpeg", AssetCategory.AUDIO));

        ExplanationEligibility audioUnsupported = ExplanationEligibilityEvaluator.evaluate(
                new Input(true, false, true, true, true, true, false, mixed),
                (id, kind) -> id.equals(cachedImgId) && kind == MediaKind.IMAGE_DESCRIPTION);
        assertThat(audioUnsupported).isEqualTo(ExplanationEligibility.MEDIA_UNSUPPORTED);

        Asset pdf = new Asset(
                UUID.randomUUID(), AssetPlace.ATTACHMENT, null, "application/pdf", AssetCategory.UNSUPPORTED);
        ExplanationEligibility pdfUnsupported = ExplanationEligibilityEvaluator.evaluate(
                new Input(true, false, true, true, true, true, true, List.of(pdf)),
                (id, kind) -> true);
        assertThat(pdfUnsupported).isEqualTo(ExplanationEligibility.MEDIA_UNSUPPORTED);
    }

    @Test
    void pausedWhenAiDisabledOrMainNotConfigured() {
        ExplanationEligibility aiOff = ExplanationEligibilityEvaluator.evaluate(
                new Input(true, false, true, false, true, true, true, List.of()),
                (id, kind) -> false);
        assertThat(aiOff).isEqualTo(ExplanationEligibility.PAUSED);

        ExplanationEligibility noMain = ExplanationEligibilityEvaluator.evaluate(
                new Input(true, false, true, true, false, true, true, List.of()),
                (id, kind) -> false);
        assertThat(noMain).isEqualTo(ExplanationEligibility.PAUSED);
    }

    @Test
    void connectionConfigurationRespectsSharedMainAndRejectsAnthropicForStt() {
        StoredConnection mainAnthropic = new StoredConnection(
                ConnectionRole.MAIN,
                true,
                ConnectionMode.OWN,
                ProviderKind.ANTHROPIC,
                null,
                "https://api.anthropic.com",
                "enc-key",
                "1234",
                "claude-sonnet-4-5",
                List.of(),
                null);
        StoredConnection sharedVision = new StoredConnection(
                ConnectionRole.VISION,
                true,
                ConnectionMode.SHARED,
                null,
                null,
                null,
                null,
                null,
                "claude-sonnet-4-5",
                List.of(),
                null);
        StoredConnection sharedStt = new StoredConnection(
                ConnectionRole.STT,
                true,
                ConnectionMode.SHARED,
                null,
                null,
                null,
                null,
                null,
                "whisper-1",
                List.of(),
                null);
        StoredAiConfig config = new StoredAiConfig(
                1L,
                false,
                null,
                null,
                Map.of(
                        ConnectionRole.MAIN, mainAnthropic,
                        ConnectionRole.VISION, sharedVision,
                        ConnectionRole.STT, sharedStt));

        assertThat(ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.MAIN)).isTrue();
        assertThat(ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.VISION)).isTrue();
        assertThat(ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.STT)).isFalse();

        StoredConnection ownCustomMain = new StoredConnection(
                ConnectionRole.MAIN,
                true,
                ConnectionMode.OWN,
                ProviderKind.CUSTOM,
                ApiStyle.RESPONSES,
                "https://relay.example.test/v1",
                "enc-key",
                "5678",
                "gpt-6.1-terra",
                List.of(),
                null);
        StoredAiConfig customConfig = new StoredAiConfig(
                2L,
                true,
                null,
                null,
                Map.of(
                        ConnectionRole.MAIN, ownCustomMain,
                        ConnectionRole.VISION, sharedVision,
                        ConnectionRole.STT, sharedStt));
        assertThat(ExplanationEligibilityEvaluator.isConnectionConfigured(customConfig, ConnectionRole.STT)).isTrue();
    }

    @Test
    void mimeClassificationMapsImageAudioAndOther() {
        assertThat(ExplanationContext.classifyMime("image/png")).isEqualTo(AssetCategory.IMAGE);
        assertThat(ExplanationContext.classifyMime("image/jpeg; charset=binary")).isEqualTo(AssetCategory.IMAGE);
        assertThat(ExplanationContext.classifyMime("audio/mpeg")).isEqualTo(AssetCategory.AUDIO);
        assertThat(ExplanationContext.classifyMime("audio/wav")).isEqualTo(AssetCategory.AUDIO);
        assertThat(ExplanationContext.classifyMime("application/pdf")).isEqualTo(AssetCategory.UNSUPPORTED);
        assertThat(ExplanationContext.classifyMime(null)).isEqualTo(AssetCategory.UNSUPPORTED);
    }
}
