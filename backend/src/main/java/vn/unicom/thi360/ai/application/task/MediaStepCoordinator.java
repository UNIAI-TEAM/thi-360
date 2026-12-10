package vn.unicom.thi360.ai.application.task;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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

    private static final int IMAGE_PREP_VERSION = 2;
    private static final String IMAGE_SYSTEM_PROMPT =
            "Transcribe and describe the educational question image accurately in concise plain text without HTML or URLs. "
                    + "Copy visible text verbatim. Transcribe mathematical and chemical formulas as LaTeX inside $...$. "
                    + "For figures, charts, or diagrams, describe their parts, labels, axes, and values. "
                    + "State that the image is blank only when it truly contains no visible content.";
    private static final String IMAGE_USER_PROMPT =
            "Transcribe all visible text verbatim and all math or chemistry formulas as LaTeX inside $...$. "
                    + "Describe any figures, charts, diagrams, labels, axes, and numbers shown in this image. "
                    + "Only state that the image is blank if there is truly nothing visible.";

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
        Set<MediaAssetRef> seen = new HashSet<>();
        List<StepEnsureSpec> missing = new ArrayList<>();

        for (MediaAssetRef ref : requiredMedia) {
            if (!seen.add(ref)) {
                continue;
            }
            Optional<AssetContent> loaded = safeLoadAsset(ref.assetId());
            if (loaded.isEmpty() || loaded.get().content() == null || loaded.get().content().length == 0) {
                return new Preparation.SourceUnavailable("Asset missing or empty: " + ref.assetId());
            }
            AssetContent asset = loaded.get();
            String digest = mediaDigest(asset.content(), ref.kind());
            Optional<MediaTexts.Entry> existing = mediaTextRepository.find(ref.assetId(), digest, ref.kind());
            if (existing.isPresent()) {
                resolved.put(ref, existing.get());
            } else {
                Map<String, Object> subject = new LinkedHashMap<>();
                subject.put("assetId", ref.assetId().toString());
                subject.put("contentDigest", digest);
                subject.put("kind", ref.kind().name());
                subject.put("mime", asset.mime());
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

    public Optional<MediaTexts.Entry> findExistingMediaText(TaskRow stepRow) {
        Objects.requireNonNull(stepRow, "stepRow must not be null");
        UUID assetId = parseAssetId(stepRow.subject().get("assetId"));
        String digest = stepRow.fingerprint();
        if (assetId == null || digest == null || digest.isBlank()) {
            return Optional.empty();
        }
        return mediaTextRepository.find(assetId, digest, MediaKind.fromTaskFeature(stepRow.feature()));
    }

    public MediaStepPayload loadMediaStepPayload(TaskRow stepRow) {
        Objects.requireNonNull(stepRow, "stepRow must not be null");
        MediaKind kind = MediaKind.fromTaskFeature(stepRow.feature());
        UUID assetId = parseAssetId(stepRow.subject().get("assetId"));
        if (assetId == null) {
            return new MediaStepPayload.SourceUnavailable("Missing or invalid assetId in media step subject");
        }

        Optional<AssetContent> loaded = safeLoadAsset(assetId);
        if (loaded.isEmpty() || loaded.get().content() == null || loaded.get().content().length == 0) {
            return new MediaStepPayload.SourceUnavailable("Asset missing or unreadable: " + assetId);
        }
        AssetContent asset = loaded.get();
        String digest = mediaDigest(asset.content(), kind);

        if (kind == MediaKind.IMAGE_DESCRIPTION) {
            VisionImagePreparer.PreparedImage prepared = VisionImagePreparer.prepare(asset.content(), asset.mime());
            ModelRequest request = new ModelRequest.ImagePrompt(
                    IMAGE_SYSTEM_PROMPT,
                    IMAGE_USER_PROMPT,
                    prepared.bytes(),
                    prepared.mime());
            return new MediaStepPayload.Ready(assetId, digest, kind, request, null);
        }

        AudioSeconds audioSeconds = ModelCallExecutor.boundAudioDuration(
                audioDurationPort.read(asset.content(), asset.mime()));
        ModelRequest request = new ModelRequest.AudioTranscription(
                asset.content(),
                asset.mime(),
                syntheticAudioFileName(asset.mime()));
        return new MediaStepPayload.Ready(assetId, digest, kind, request, audioSeconds);
    }

    static String syntheticAudioFileName(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return "audio.bin";
        }
        String normalized = mimeType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "audio/mpeg", "audio/mp3" -> "audio.mp3";
            case "audio/wav", "audio/x-wav", "audio/wave" -> "audio.wav";
            case "audio/ogg" -> "audio.ogg";
            case "audio/mp4", "audio/m4a", "audio/x-m4a" -> "audio.m4a";
            case "audio/webm" -> "audio.webm";
            case "audio/flac" -> "audio.flac";
            default -> "audio.bin";
        };
    }

    private static UUID parseAssetId(Object rawAssetId) {
        if (rawAssetId == null) {
            return null;
        }
        if (rawAssetId instanceof UUID id) {
            return id;
        }
        try {
            return UUID.fromString(rawAssetId.toString());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public static String mediaResultKey(UUID assetId, String contentDigest, MediaKind kind) {
        return kind.name() + ":" + assetId + ":" + contentDigest;
    }

    public static String mediaDigest(byte[] bytes, MediaKind kind) {
        Objects.requireNonNull(bytes, "bytes must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
        String rawDigest = sha256Hex(bytes);
        if (kind == MediaKind.IMAGE_DESCRIPTION) {
            return "v" + IMAGE_PREP_VERSION + ":" + rawDigest;
        }
        return rawDigest;
    }

    private static String sha256Hex(byte[] bytes) {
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
