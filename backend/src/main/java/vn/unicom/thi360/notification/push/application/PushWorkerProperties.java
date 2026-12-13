package vn.unicom.thi360.notification.push.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import vn.unicom.thi360.notification.push.domain.PushRetrySchedule;

@ConfigurationProperties("thi360.push.worker")
public record PushWorkerProperties(
        @DefaultValue("true") boolean schedulingEnabled,
        @DefaultValue("PT2S") Duration pollDelay,
        @DefaultValue("64") int maxInFlight,
        @DefaultValue("PT30S") Duration leaseDuration,
        @DefaultValue("PT15S") Duration sendSafetyMargin,
        @DefaultValue("PT5S") Duration recordRetrySafetyMargin,
        @DefaultValue("PT10S") Duration ioTimeout,
        @DefaultValue("PT1H") Duration jobTtl) {

    public static final String DEFAULT_POLL_DELAY = "PT2S";

    public PushWorkerProperties {
        pollDelay = requirePositive("thi360.push.worker.poll-delay", pollDelay == null ? Duration.ofSeconds(2) : pollDelay);
        if (maxInFlight < 1) {
            throw new IllegalArgumentException("thi360.push.worker.max-in-flight must be >= 1");
        }
        leaseDuration = requirePositive(
                "thi360.push.worker.lease-duration", leaseDuration == null ? Duration.ofSeconds(30) : leaseDuration);
        sendSafetyMargin = requirePositive(
                "thi360.push.worker.send-safety-margin",
                sendSafetyMargin == null ? Duration.ofSeconds(15) : sendSafetyMargin);
        recordRetrySafetyMargin = requirePositive(
                "thi360.push.worker.record-retry-safety-margin",
                recordRetrySafetyMargin == null ? Duration.ofSeconds(5) : recordRetrySafetyMargin);
        ioTimeout = requirePositive(
                "thi360.push.worker.io-timeout", ioTimeout == null ? Duration.ofSeconds(10) : ioTimeout);
        jobTtl = requirePositive(
                "thi360.push.worker.job-ttl", jobTtl == null ? PushRetrySchedule.DEFAULT_JOB_TTL : jobTtl);
    }

    private static Duration requirePositive(String name, Duration value) {
        if (value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
