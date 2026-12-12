package vn.unicom.thi360.ai.application.essay;

import java.util.Objects;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.explanation.ExplanationEligibilityEvaluator;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.infrastructure.AiConfigRepository;
import vn.unicom.thi360.attempt.spi.AiAvailabilityPort;

@Component
public class AiAvailabilityAdapter implements AiAvailabilityPort {

    private final AiConfigRepository configRepository;

    public AiAvailabilityAdapter(AiConfigRepository configRepository) {
        this.configRepository = Objects.requireNonNull(configRepository);
    }

    @Override
    public boolean isGlobalAiReady() {
        return isMainReady(configRepository.load());
    }

    public static boolean isMainReady(StoredAiConfig config) {
        return config != null
                && config.enabled()
                && ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.MAIN);
    }
}
