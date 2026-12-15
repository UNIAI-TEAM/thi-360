package vn.unicom.thi360.notification.announcement.dispatch;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "thi360.announcement", ignoreUnknownFields = false)
public record AnnouncementWorkerProperties(
        @DefaultValue("true") boolean schedulingEnabled,
        @DefaultValue("PT5S") Duration pollDelay) {

    public static final String DEFAULT_POLL_DELAY = "PT5S";

    public AnnouncementWorkerProperties {
        pollDelay = requirePositive(
                "thi360.announcement.poll-delay",
                pollDelay == null ? Duration.ofSeconds(5) : pollDelay);
    }

    private static Duration requirePositive(String name, Duration value) {
        if (value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
