package vn.unicom.thi360.notification.push.domain;

import java.time.Duration;
import java.util.Optional;

public final class PushRetrySchedule {

    public static final int MAX_ATTEMPTS = 5;
    public static final Duration DEFAULT_JOB_TTL = Duration.ofHours(1);

    private PushRetrySchedule() {}

    public static Duration delayAfter(int completedAttempts) {
        return Duration.ZERO;
    }

    public static Duration delayAfter(int completedAttempts, Optional<Duration> retryAfter) {
        return Duration.ZERO;
    }
}
