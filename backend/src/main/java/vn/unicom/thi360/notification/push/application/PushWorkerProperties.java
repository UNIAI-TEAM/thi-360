package vn.unicom.thi360.notification.push.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "thi360.push.worker", ignoreUnknownFields = false)
public record PushWorkerProperties(
        @DefaultValue("true") boolean schedulingEnabled,
        @DefaultValue("PT2S") Duration pollDelay) {

    public static final String DEFAULT_POLL_DELAY = "PT2S";

    public PushWorkerProperties {
        pollDelay = requirePositive(
                "thi360.push.worker.poll-delay",
                pollDelay == null ? Duration.ofSeconds(2) : pollDelay);
    }

    private static Duration requirePositive(String name, Duration value) {
        if (value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
