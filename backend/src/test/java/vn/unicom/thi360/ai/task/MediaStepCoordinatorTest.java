package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.application.task.MediaStepCoordinator;
import vn.unicom.thi360.ai.application.task.MediaStepCoordinator.MediaStepPayload;
import vn.unicom.thi360.ai.application.task.MediaStepCoordinator.Preparation;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.TaskState;
import vn.unicom.thi360.ai.infrastructure.AiMediaTextRepository;
import vn.unicom.thi360.attempt.spi.AudioDurationPort;
import vn.unicom.thi360.attempt.spi.AudioDurationPort.Duration;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetContent;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetKind;

class MediaStepCoordinatorTest {

    @Test
    void mediaDigestVersionsImagesWhilePreservingLegacyDigestForAudio() throws Exception {
        byte[] sample = "sample-media-bytes".getBytes(StandardCharsets.UTF_8);
        String legacyHex = legacySha256Hex(sample);

        String audioDigest = MediaStepCoordinator.mediaDigest(sample, MediaKind.AUDIO_TRANSCRIPT);
        String imageDigest = MediaStepCoordinator.mediaDigest(sample, MediaKind.IMAGE_DESCRIPTION);

        assertThat(audioDigest).isEqualTo(legacyHex);
        assertThat(imageDigest).isNotEqualTo(legacyHex);
        assertThat(MediaStepCoordinator.mediaDigest(sample, MediaKind.IMAGE_DESCRIPTION)).isEqualTo(imageDigest);
        assertThat(MediaStepCoordinator.mediaDigest("other".getBytes(StandardCharsets.UTF_8), MediaKind.IMAGE_DESCRIPTION))
                .isNotEqualTo(imageDigest);
    }

    @Test
    void loadMediaStepPayloadFlattensTransparentPngAndUsesLatexPrompt() throws Exception {
        UUID assetId = UUID.randomUUID();
        byte[] raw = AiTaskTestSupport.readTestResource("ai/vision/06f5d04d-c604-46b3-889a-dbba64d30b14.png");
        QuestionAssetContentPort assetPort = mock(QuestionAssetContentPort.class);
        AudioDurationPort audioPort = mock(AudioDurationPort.class);
        AiMediaTextRepository mediaRepo = mock(AiMediaTextRepository.class);
        when(assetPort.loadContent(assetId))
                .thenReturn(Optional.of(new AssetContent(assetId, AssetKind.IMAGE, "formula.png", "image/png", raw)));

        MediaStepCoordinator coordinator = new MediaStepCoordinator(assetPort, audioPort, mediaRepo);
        TaskRow stepRow = mediaStepRow(TaskFeature.IMAGE_DESCRIPTION, assetId);

        MediaStepPayload payload = coordinator.loadMediaStepPayload(stepRow);

        assertThat(payload).isInstanceOf(MediaStepPayload.Ready.class);
        MediaStepPayload.Ready ready = (MediaStepPayload.Ready) payload;
        assertThat(ready.contentDigest()).isEqualTo(MediaStepCoordinator.mediaDigest(raw, MediaKind.IMAGE_DESCRIPTION));
        assertThat(ready.contentDigest()).isNotEqualTo(legacySha256Hex(raw));
        assertThat(ready.request()).isInstanceOf(ModelRequest.ImagePrompt.class);

        ModelRequest.ImagePrompt prompt = (ModelRequest.ImagePrompt) ready.request();
        assertThat(prompt.mimeType()).isEqualTo("image/png");
        BufferedImage prepared = ImageIO.read(new ByteArrayInputStream(prompt.imageBytes()));
        assertThat(prepared.getColorModel().hasAlpha()).isFalse();
        assertThat(prepared.getRGB(0, 0) & 0xFFFFFF).isEqualTo(0xFFFFFF);

        assertThat(prompt.systemPrompt()).containsIgnoringCase("LaTeX").contains("$").contains("HTML").contains("URL");
        assertThat(prompt.userPrompt()).containsIgnoringCase("LaTeX").contains("$").containsIgnoringCase("blank");
    }

    @Test
    void loadMediaStepPayloadKeepsAudioBytesAndLegacyDigestUnchanged() throws Exception {
        UUID assetId = UUID.randomUUID();
        byte[] raw = AiTaskTestSupport.readTestResource("ai/audio/silence-3s.wav");
        QuestionAssetContentPort assetPort = mock(QuestionAssetContentPort.class);
        AudioDurationPort audioPort = mock(AudioDurationPort.class);
        AiMediaTextRepository mediaRepo = mock(AiMediaTextRepository.class);
        when(assetPort.loadContent(assetId))
                .thenReturn(Optional.of(new AssetContent(assetId, AssetKind.ATTACHMENT, "clip.wav", "audio/wav", raw)));
        when(audioPort.read(raw, "audio/wav")).thenReturn(new Duration(BigDecimal.valueOf(3), true));

        MediaStepCoordinator coordinator = new MediaStepCoordinator(assetPort, audioPort, mediaRepo);
        MediaStepPayload payload = coordinator.loadMediaStepPayload(mediaStepRow(TaskFeature.AUDIO_TRANSCRIPT, assetId));

        assertThat(payload).isInstanceOf(MediaStepPayload.Ready.class);
        MediaStepPayload.Ready ready = (MediaStepPayload.Ready) payload;
        assertThat(ready.contentDigest()).isEqualTo(legacySha256Hex(raw));
        assertThat(ready.request()).isInstanceOf(ModelRequest.AudioTranscription.class);
        ModelRequest.AudioTranscription req = (ModelRequest.AudioTranscription) ready.request();
        assertThat(req.audioBytes()).isEqualTo(raw);
        assertThat(req.mimeType()).isEqualTo("audio/wav");
    }

    @Test
    void prepareForMainTaskLooksUpAndQueuesWithMediaDigest() {
        UUID assetId = UUID.randomUUID();
        byte[] raw = AiTaskTestSupport.readTestResource("ai/vision/301f18f3-2e25-4376-a414-cd4c33c6d2a0.png");
        QuestionAssetContentPort assetPort = mock(QuestionAssetContentPort.class);
        AudioDurationPort audioPort = mock(AudioDurationPort.class);
        AiMediaTextRepository mediaRepo = mock(AiMediaTextRepository.class);
        when(assetPort.loadContent(assetId))
                .thenReturn(Optional.of(new AssetContent(assetId, AssetKind.IMAGE, "f.png", "image/png", raw)));
        when(mediaRepo.find(any(), any(), any())).thenReturn(Optional.empty());

        MediaStepCoordinator coordinator = new MediaStepCoordinator(assetPort, audioPort, mediaRepo);
        Preparation prep = coordinator.prepareForMainTask(
                List.of(new MediaAssetRef(assetId, MediaKind.IMAGE_DESCRIPTION)));

        String expectedDigest = MediaStepCoordinator.mediaDigest(raw, MediaKind.IMAGE_DESCRIPTION);
        verify(mediaRepo).find(assetId, expectedDigest, MediaKind.IMAGE_DESCRIPTION);
        assertThat(prep).isInstanceOf(Preparation.NeedsSteps.class);
        Preparation.NeedsSteps needs = (Preparation.NeedsSteps) prep;
        assertThat(needs.missingSteps()).hasSize(1);
        assertThat(needs.missingSteps().getFirst().contentDigest()).isEqualTo(expectedDigest);
    }

    private static TaskRow mediaStepRow(TaskFeature feature, UUID assetId) {
        return new TaskRow(
                UUID.randomUUID(),
                feature,
                feature.name() + ":" + assetId + ":fp",
                null,
                Map.of("assetId", assetId.toString()),
                null,
                "fp",
                TaskState.RUNNING,
                null,
                1L,
                0,
                1L,
                Instant.now().plusSeconds(30),
                Instant.now(),
                Instant.now(),
                null);
    }

    private static String legacySha256Hex(byte[] bytes) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(md.digest(bytes));
    }
}
