package vn.unicom.thi360.shared.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public final class PushResponseClassifier {

    public record ParsedError(String reason, List<String> badRequestFields) {
        public ParsedError {
            badRequestFields = badRequestFields == null ? List.of() : List.copyOf(badRequestFields);
        }

        public static ParsedError empty() {
            return new ParsedError(null, List.of());
        }
    }

    private PushResponseClassifier() {}

    public static PushOutcome classify(
            PushChannel.Platform platform,
            int httpStatus,
            String reason,
            List<String> badRequestFields,
            String retryAfterHeader,
            Instant now) {
        return PushOutcome.Retry.withoutDelay();
    }

    public static PushOutcome classifyTransportError(Throwable failure) {
        return PushOutcome.Retry.withoutDelay();
    }

    public static Optional<Duration> parseRetryAfter(String headerValue, Instant now) {
        return Optional.empty();
    }

    public static ParsedError parseApnsError(String responseBody, ObjectMapper objectMapper) {
        return ParsedError.empty();
    }

    public static ParsedError parseFcmError(String responseBody, ObjectMapper objectMapper) {
        return ParsedError.empty();
    }

    public static String sanitizeReasonForLog(String reason) {
        return "UNKNOWN";
    }
}
