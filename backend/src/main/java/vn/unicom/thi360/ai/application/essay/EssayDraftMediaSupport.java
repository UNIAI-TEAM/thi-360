package vn.unicom.thi360.ai.application.essay;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.explanation.ExplanationEligibilityEvaluator;
import vn.unicom.thi360.ai.application.task.MediaStepCoordinator;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.infrastructure.AiMediaTextRepository;
import vn.unicom.thi360.attempt.spi.SourceMedia;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetContent;

@Component
public class EssayDraftMediaSupport {

    private final QuestionAssetContentPort assetContentPort;
    private final AiMediaTextRepository mediaTextRepository;

    public EssayDraftMediaSupport(
            QuestionAssetContentPort assetContentPort,
            AiMediaTextRepository mediaTextRepository) {
        this.assetContentPort = Objects.requireNonNull(assetContentPort);
        this.mediaTextRepository = Objects.requireNonNull(mediaTextRepository);
    }

    public boolean areMediaReadable(List<SourceMedia> mediaList, StoredAiConfig config) {
        if (mediaList == null || mediaList.isEmpty()) {
            return true;
        }
        boolean visionConfigured = ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.VISION);
        boolean sttConfigured = ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.STT);
        for (SourceMedia media : mediaList) {
            Optional<MediaKind> kindOpt = parseMediaKind(media.kind());
            if (kindOpt.isEmpty()) {
                return false;
            }
            MediaKind kind = kindOpt.get();
            if (kind == MediaKind.IMAGE_DESCRIPTION && !visionConfigured && !hasCachedText(media.assetId(), kind)) {
                return false;
            }
            if (kind == MediaKind.AUDIO_TRANSCRIPT && !sttConfigured && !hasCachedText(media.assetId(), kind)) {
                return false;
            }
        }
        return true;
    }

    public static List<MediaAssetRef> toRequiredMedia(List<SourceMedia> mediaList) {
        if (mediaList == null || mediaList.isEmpty()) {
            return List.of();
        }
        Set<MediaAssetRef> refs = new LinkedHashSet<>();
        for (SourceMedia media : mediaList) {
            parseMediaKind(media.kind()).ifPresent(kind -> refs.add(new MediaAssetRef(media.assetId(), kind)));
        }
        return List.copyOf(refs);
    }

    public static Optional<MediaKind> parseMediaKind(String rawKind) {
        if (rawKind == null || rawKind.isBlank()) {
            return Optional.empty();
        }
        return switch (rawKind.trim().toUpperCase(Locale.ROOT)) {
            case "IMAGE", "IMAGE_DESCRIPTION" -> Optional.of(MediaKind.IMAGE_DESCRIPTION);
            case "AUDIO", "AUDIO_TRANSCRIPT" -> Optional.of(MediaKind.AUDIO_TRANSCRIPT);
            default -> Optional.empty();
        };
    }

    private boolean hasCachedText(UUID assetId, MediaKind kind) {
        try {
            Optional<AssetContent> loaded = assetContentPort.loadContent(assetId);
            if (loaded.isEmpty() || loaded.get().content() == null || loaded.get().content().length == 0) {
                return false;
            }
            String digest = MediaStepCoordinator.mediaDigest(loaded.get().content(), kind);
            return mediaTextRepository.find(assetId, digest, kind).isPresent();
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
