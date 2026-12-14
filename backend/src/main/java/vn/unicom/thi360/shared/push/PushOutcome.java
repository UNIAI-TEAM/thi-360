package vn.unicom.thi360.shared.push;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

public sealed interface PushOutcome
        permits PushOutcome.Accepted, PushOutcome.Retry, PushOutcome.TokenInvalid, PushOutcome.Failed {

    enum FailureReason {
        CHANNEL_CONFIG,
        PAYLOAD_REJECTED
    }

    record Accepted() implements PushOutcome {}

    record Retry(Optional<Duration> retryAfter) implements PushOutcome {
        public Retry {
            retryAfter = retryAfter == null ? Optional.empty() : retryAfter;
        }

        public static Retry withoutDelay() {
            return new Retry(Optional.empty());
        }

        public static Retry after(Duration delay) {
            return new Retry(Optional.ofNullable(delay));
        }
    }

    record TokenInvalid() implements PushOutcome {}

    record Failed(FailureReason reason) implements PushOutcome {
        public Failed {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
