package vn.unicom.thi360.ai.application.explanation;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Asset;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.AssetCategory;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.domain.StoredConnection;

public final class ExplanationEligibilityEvaluator {

    @FunctionalInterface
    public interface CachedMediaChecker {
        boolean hasCachedText(UUID assetId, MediaKind kind);
    }

    public record Input(
            boolean itemEligible,
            boolean hasPublishedOutput,
            boolean hasBenefit,
            boolean aiEnabled,
            boolean mainConfigured,
            boolean visionConfigured,
            boolean sttConfigured,
            List<Asset> assets) {
        public Input {
            assets = assets == null ? List.of() : List.copyOf(assets);
        }
    }

    private ExplanationEligibilityEvaluator() {}

    public static ExplanationEligibility evaluate(Input input, CachedMediaChecker cachedMediaChecker) {
        Objects.requireNonNull(input, "input must not be null");
        Objects.requireNonNull(cachedMediaChecker, "cachedMediaChecker must not be null");

        if (!input.itemEligible()) {
            return ExplanationEligibility.HIDDEN;
        }
        if (input.hasPublishedOutput()) {
            return ExplanationEligibility.READABLE;
        }
        if (!input.hasBenefit()) {
            return ExplanationEligibility.NO_BENEFIT;
        }
        if (!areAssetsSupported(input, cachedMediaChecker)) {
            return ExplanationEligibility.MEDIA_UNSUPPORTED;
        }
        if (!input.aiEnabled() || !input.mainConfigured()) {
            return ExplanationEligibility.PAUSED;
        }
        return ExplanationEligibility.CREATABLE;
    }

    public static boolean areAssetsSupported(Input input, CachedMediaChecker cachedMediaChecker) {
        for (Asset asset : input.assets()) {
            if (asset.category() == AssetCategory.UNSUPPORTED) {
                return false;
            }
            if (asset.category() == AssetCategory.IMAGE) {
                if (!input.visionConfigured()
                        && !cachedMediaChecker.hasCachedText(asset.assetId(), MediaKind.IMAGE_DESCRIPTION)) {
                    return false;
                }
            } else if (asset.category() == AssetCategory.AUDIO) {
                if (!input.sttConfigured()
                        && !cachedMediaChecker.hasCachedText(asset.assetId(), MediaKind.AUDIO_TRANSCRIPT)) {
                    return false;
                }
            }
        }
        return true;
    }

    public static boolean isConnectionConfigured(StoredAiConfig config, ConnectionRole role) {
        if (config == null || role == null) {
            return false;
        }
        StoredConnection connection = config.connection(role);
        if (connection == null || !connection.enabled()) {
            return false;
        }
        String model = connection.model();
        if (model == null || model.isBlank()) {
            return false;
        }
        StoredConnection source = connection.mode() == ConnectionMode.SHARED
                ? config.connection(ConnectionRole.MAIN)
                : connection;
        if (source == null
                || source.provider() == null
                || source.baseUrl() == null
                || source.baseUrl().isBlank()
                || !source.hasKey()) {
            return false;
        }
        return role != ConnectionRole.STT || source.provider() != ProviderKind.ANTHROPIC;
    }
}
