package vn.unicom.thi360.ai.infrastructure;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AiRuntimeProperties {

    private final Duration callTimeout;
    private final Duration lease;
    private final Duration heartbeatInterval;

    public AiRuntimeProperties(
            @Value("${thi360.ai.call-timeout:60s}") Duration callTimeout,
            @Value("${thi360.ai.lease:30s}") Duration lease,
            @Value("${thi360.ai.heartbeat-interval:10s}") Duration heartbeatInterval) {
        this.callTimeout = positiveOrDefault(callTimeout, Duration.ofSeconds(60));
        this.lease = positiveOrDefault(lease, Duration.ofSeconds(30));
        this.heartbeatInterval = positiveOrDefault(heartbeatInterval, Duration.ofSeconds(10));
    }

    public Duration callTimeout() {
        return callTimeout;
    }

    public Duration lease() {
        return lease;
    }

    public Duration heartbeatInterval() {
        return heartbeatInterval;
    }

    private static Duration positiveOrDefault(Duration value, Duration fallback) {
        return value == null || value.isZero() || value.isNegative() ? fallback : value;
    }
}
