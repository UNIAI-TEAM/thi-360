package vn.unicom.thi360.ai.application.task;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.StepEnsureSpec;
import vn.unicom.thi360.ai.domain.AudioSeconds;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.infrastructure.AiMediaTextRepository;
import vn.unicom.thi360.ai.provider.ModelCallExecutor;
import vn.unicom.thi360.attempt.spi.AudioDurationPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetContent;

@Component
public class MediaStepCoordinator {

    private static final String IMAGE_SYSTEM_PROMPT =
            "Describe the educational question image accurately in concise plain text without HTML or URLs.";
    private static final String IMAGE_USER_PROMPT =
            "Describe all text, labels, numbers, axes, figures, and diagrams shown in this image.";

    public sealed interface Preparation
            permits Preparation.Ready, Preparation.NeedsSteps, Preparation.SourceUnavailable {
        record Ready(MediaTexts mediaTexts) implements Preparation {}

        record NeedsSteps(List<StepEnsureSpec> missingSteps) implements Preparation {}

        record SourceUnavailable(String reason) implements Preparation {}
    }

    public sealed interface MediaStepPayload
            permits MediaStepPayload.Ready, MediaStepPayload.SourceUnavailable {
        record Ready(
                UUID assetId,
                String contentDigest,
                MediaKind kind,
                ModelRequest request,
                AudioSeconds audioSeconds) implements MediaStepPayload {}

        record SourceUnavailable(String reason) implements MediaStepPayload {}
    }

    private final QuestionAssetContentPort assetContentPort;
    private final AudioDurationPort audioDurationPort;
    private final AiMediaTextRepository mediaTextRepository;

    public MediaStepCoordinator(
            QuestionAssetContentPort assetContentPort,
            AudioDurationPort audioDurationPort,
            AiMediaTextRepository mediaTextRepository) {
        this.assetContentPort = Objects.requireNonNull(assetContentPort);
        this.audioDurationPort = Objects.requireNonNull(audioDurationPort);
        this.mediaTextRepository = Objects.requireNonNull(mediaTextRepository);
    }

    public Preparation prepareForMainTask(List<MediaAssetRef> requiredMedia) {
        if (requiredMedia == null || requiredMedia.isEmpty()) {
            return new Preparation.Ready(MediaTexts.empty());
        }

        Map<MediaAssetRef, MediaTexts.Entry> resolved = new LinkedHashMap<>();
        List<StepEnsureSpec> missing = new ArrayList<>();

        for (MediaAssetRef ref : requiredMedia) {
            if (resolved.containsKey(ref)) {
                continue;
            }
            Optional<AssetContent> loaded = safeLoadAsset(ref.assetId());
            if (loaded.isEmpty() || loaded.get().content() == null || loaded.get().content().length == 0) {
                return new Preparation.SourceUnavailable("Asset missing or empty: " + ref.assetId());
            }
            AssetContent asset = loaded.get();
            String digest = sha256Hex(asset.content());
            Optional<MediaTexts.Entry> existing = mediaTextRepository.find(ref.assetId(), digest, ref.kind());
            if (existing.isPresent()) {
                resolved.put(ref, existing.get());
            } else {
                Map<String, Object> subject = new LinkedHashMap<>();
                subject.put("assetId", ref.assetId().toString());
                subject.put("contentDigest", digest);
                subject.put("kind", ref.kind().name());
                subject.put("mime", asset.mime());
                subject.put("fileName", asset.fileName());
                missing.add(new StepEnsureSpec(
                        ref.assetId(),
                        digest,
                        ref.kind(),
                        mediaResultKey(ref.assetId(), digest, ref.kind()),
                        subject));
            }
        }

        if (!missing.isEmpty()) {
            return new Preparation.NeedsSteps(List.copyOf(missing));
        }
        return new Preparation.Ready(new MediaTexts(resolved));
    }

    public MediaStepPayload loadMediaStepPayload(TaskRow stepRow) {
        Objects.requireNonNull(stepRow, "stepRow must not be null");
        MediaKind kind = MediaKind.fromTaskFeature(stepRow.feature());
        Object rawAssetId = stepRow.subject().get("assetId");
        if (rawAssetId == null) {
            return new MediaStepPayload.SourceUnavailable("Missing assetId in media step subject");
        }
        UUID assetId;
        try {
            assetId = rawAssetId instanceof UUID id ? id : UUID.fromString(rawAssetId.toString());
        } catch (IllegalArgumentException ex) {
            return new MediaStepPayload.SourceUnavailable("Invalid assetId in media step subject");
        }

        Optional<AssetContent> loaded = safeLoadAsset(assetId);
        if (loaded.isEmpty() || loaded.get().content() == null || loaded.get().content().length == 0) {
            return new MediaStepPayload.SourceUnavailable("Asset missing or unreadable: " + assetId);
        }
        AssetContent asset = loaded.get();
        String digest = sha256Hex(asset.content());

        if (kind == MediaKind.IMAGE_DESCRIPTION) {
            ModelRequest request = new ModelRequest.ImagePrompt(
                    IMAGE_SYSTEM_PROMPT,
                    IMAGE_USER_PROMPT,
                    asset.content(),
                    asset.mime());
            return new MediaStepPayload.Ready(assetId, digest, kind, request, null);
        }

        AudioSeconds audioSeconds = ModelCallExecutor.boundAudioDuration(
                audioDurationPort.read(asset.content(), asset.mime()));
        ModelRequest request = new ModelRequest.AudioTranscription(
                asset.content(),
                asset.mime(),
                asset.fileName());
        return new MediaStepPayload.Ready(assetId, digest, kind, request, audioSeconds);
    }

    public static String mediaResultKey(UUID assetId, String contentDigest, MediaKind kind) {
        return kind.name() + ":" + assetId + ":" + contentDigest;
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private Optional<AssetContent> safeLoadAsset(UUID assetId) {
        try {
            return assetContentPort.loadContent(assetId);
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
