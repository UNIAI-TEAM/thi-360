package vn.unicom.thi360.ai.provider;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "thi360.ai")
public record AiProviderProperties(Duration callTimeout) {

    public static final Duration DEFAULT_CALL_TIMEOUT = Duration.ofSeconds(60);

    public Duration effectiveCallTimeout() {
        if (callTimeout == null || callTimeout.isZero() || callTimeout.isNegative()) {
            return DEFAULT_CALL_TIMEOUT;
        }
        return callTimeout;
    }
}
