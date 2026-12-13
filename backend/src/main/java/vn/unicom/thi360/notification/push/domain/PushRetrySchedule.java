package vn.unicom.thi360.notification.push.domain;

import java.time.Duration;
import java.util.Optional;

public final class PushRetrySchedule {

    public static final int MAX_ATTEMPTS = 5;
    public static final Duration DEFAULT_JOB_TTL = Duration.ofHours(1);
    private static final long BASE_DELAY_SECONDS = 15L;

    private PushRetrySchedule() {}

    public static Duration delayAfter(int completedAttempts) {
        if (completedAttempts < 1 || completedAttempts >= MAX_ATTEMPTS) {
            throw new IllegalArgumentException(
                    "completedAttempts must be between 1 and " + (MAX_ATTEMPTS - 1) + " (was " + completedAttempts + ")");
        }
        long factor = 1L << (2 * (completedAttempts - 1));
        return Duration.ofSeconds(BASE_DELAY_SECONDS * factor);
    }

    public static Duration delayAfter(int completedAttempts, Optional<Duration> retryAfter) {
        Duration base = delayAfter(completedAttempts);
        if (retryAfter != null && retryAfter.isPresent()) {
            Duration hint = retryAfter.get();
            if (!hint.isNegative() && hint.compareTo(base) > 0) {
                return hint;
            }
        }
        return base;
    }
}
