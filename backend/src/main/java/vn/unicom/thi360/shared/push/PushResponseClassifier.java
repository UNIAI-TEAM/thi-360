package vn.unicom.thi360.shared.push;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import vn.unicom.thi360.shared.push.PushChannel.Platform;
import vn.unicom.thi360.shared.push.PushOutcome.FailureReason;

public final class PushResponseClassifier {

    private static final Set<String> APNS_410_TOKEN_INVALID_REASONS = Set.of("Unregistered", "ExpiredToken");
    private static final Set<String> APNS_400_CONFIG_REASONS =
            Set.of("BadTopic", "DeviceTokenNotForTopic", "TopicDisallowed", "MissingTopic");
    private static final Set<String> APNS_KNOWN_REASONS = Set.of(
            "BadCollapseId",
            "BadDeviceToken",
            "BadExpirationDate",
            "BadMessageId",
            "BadPriority",
            "BadTopic",
            "DeviceTokenNotForTopic",
            "DuplicateHeaders",
            "IdleTimeout",
            "InvalidPushType",
            "MissingDeviceToken",
            "MissingTopic",
            "PayloadEmpty",
            "TopicDisallowed",
            "BadCertificate",
            "BadCertificateEnvironment",
            "ExpiredProviderToken",
            "Forbidden",
            "InvalidProviderToken",
            "MissingProviderToken",
            "Unregistered",
            "ExpiredToken",
            "BadPath",
            "MethodNotAllowed",
            "PayloadTooLarge",
            "TooManyProviderTokenUpdates",
            "TooManyRequests",
            "InternalServerError",
            "ServiceUnavailable",
            "Shutdown");
    private static final Set<String> FCM_KNOWN_REASONS = Set.of(
            "UNSPECIFIED_ERROR",
            "INVALID_ARGUMENT",
            "UNREGISTERED",
            "SENDER_ID_MISMATCH",
            "QUOTA_EXCEEDED",
            "UNAVAILABLE",
            "INTERNAL",
            "THIRD_PARTY_AUTH_ERROR",
            "PERMISSION_DENIED",
            "UNAUTHENTICATED",
            "NOT_FOUND",
            "RESOURCE_EXHAUSTED",
            "DEADLINE_EXCEEDED",
            "FAILED_PRECONDITION",
            "ABORTED",
            "OUT_OF_RANGE",
            "UNIMPLEMENTED",
            "DATA_LOSS");

    public record ParsedError(String reason, List<String> badRequestFields) {
        public ParsedError {
            badRequestFields = badRequestFields == null ? List.of() : List.copyOf(badRequestFields);
        }

        public static ParsedError empty() {
            return new ParsedError(null, List.of());
        }

        @Override
        public String toString() {
            return "ParsedError[hasReason=" + (reason != null)
                    + ", badRequestFieldCount=" + badRequestFields.size() + "]";
        }
    }

    private PushResponseClassifier() {}

    public static PushOutcome classify(
            Platform platform,
            int httpStatus,
            String reason,
            List<String> badRequestFields,
            String retryAfterHeader,
            Instant now) {
        Objects.requireNonNull(platform, "platform");
        if (httpStatus >= 200 && httpStatus < 300) {
            return new PushOutcome.Accepted();
        }
        if (httpStatus == 429 || (httpStatus >= 500 && httpStatus < 600)) {
            return new PushOutcome.Retry(parseRetryAfter(retryAfterHeader, now));
        }
        if (httpStatus < 400 || httpStatus >= 600) {
            return new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG);
        }
        return switch (platform) {
            case IOS -> classifyApnsClientError(httpStatus, reason);
            case ANDROID -> classifyFcmClientError(httpStatus, reason, badRequestFields);
        };
    }

    private static PushOutcome classifyApnsClientError(int httpStatus, String reason) {
        if (httpStatus == 410) {
            if (reason != null && APNS_410_TOKEN_INVALID_REASONS.contains(reason)) {
                return new PushOutcome.TokenInvalid();
            }
            return new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED);
        }
        if (httpStatus == 403) {
            return new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG);
        }
        if (httpStatus == 400) {
            if ("BadDeviceToken".equals(reason)) {
                return new PushOutcome.TokenInvalid();
            }
            if (reason != null
                    && (APNS_400_CONFIG_REASONS.contains(reason) || reason.startsWith("BadCertificate"))) {
                return new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG);
            }
            return new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED);
        }
        return new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED);
    }

    private static PushOutcome classifyFcmClientError(
            int httpStatus, String reason, List<String> badRequestFields) {
        if (httpStatus == 401 || httpStatus == 403 || "SENDER_ID_MISMATCH".equals(reason)) {
            return new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG);
        }
        if (httpStatus == 404 && "UNREGISTERED".equals(reason)) {
            return new PushOutcome.TokenInvalid();
        }
        if (httpStatus == 400 && "INVALID_ARGUMENT".equals(reason)) {
            if (isOnlyMessageTokenViolation(badRequestFields)) {
                return new PushOutcome.TokenInvalid();
            }
            return new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED);
        }
        return new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED);
    }

    private static boolean isOnlyMessageTokenViolation(List<String> badRequestFields) {
        return badRequestFields != null
                && !badRequestFields.isEmpty()
                && badRequestFields.stream().allMatch("message.token"::equals);
    }

    public static PushOutcome classifyIncompleteResponse(
            Platform platform, int httpStatus, String retryAfterHeader, Instant now) {
        Objects.requireNonNull(platform, "platform");
        if (httpStatus >= 200 && httpStatus < 300) {
            return new PushOutcome.Retry(parseRetryAfter(retryAfterHeader, now));
        }
        return classify(platform, httpStatus, null, List.of(), retryAfterHeader, now);
    }

    public static PushOutcome classifyTransportError(Throwable failure) {
        return PushOutcome.Retry.withoutDelay();
    }

    public static Optional<Duration> parseRetryAfter(String headerValue, Instant now) {
        if (headerValue == null) {
            return Optional.empty();
        }
        String trimmed = headerValue.strip();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        try {
            long seconds = Long.parseLong(trimmed);
            return seconds >= 0 ? Optional.of(Duration.ofSeconds(seconds)) : Optional.empty();
        } catch (NumberFormatException ignored) {
        }
        if (now == null) {
            return Optional.empty();
        }
        try {
            Instant target = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration delay = Duration.between(now, target);
            return delay.isNegative() ? Optional.empty() : Optional.of(delay);
        } catch (DateTimeParseException ignored) {
            return Optional.empty();
        }
    }

    public static ParsedError parseApnsError(String responseBody, ObjectMapper objectMapper) {
        if (responseBody == null || responseBody.isBlank()) {
            return ParsedError.empty();
        }
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            String reason = textOrNull(root.get("reason"));
            return new ParsedError(reason, List.of());
        } catch (Exception ignored) {
            return ParsedError.empty();
        }
    }

    public static ParsedError parseFcmError(String responseBody, ObjectMapper objectMapper) {
        if (responseBody == null || responseBody.isBlank()) {
            return ParsedError.empty();
        }
        try {
            JsonNode error = objectMapper.readTree(responseBody).path("error");
            if (!error.isObject()) {
                return ParsedError.empty();
            }
            String status = textOrNull(error.get("status"));
            String fcmErrorCode = null;
            List<String> fields = new ArrayList<>();

            JsonNode details = error.path("details");
            if (details.isArray()) {
                for (JsonNode detail : details) {
                    String code = textOrNull(detail.get("errorCode"));
                    if (code != null) {
                        fcmErrorCode = code;
                    }
                    JsonNode violations = detail.path("fieldViolations");
                    if (violations.isArray()) {
                        for (JsonNode violation : violations) {
                            String field = textOrNull(violation.get("field"));
                            fields.add(field == null ? "" : field);
                        }
                    }
                }
            }
            return new ParsedError(fcmErrorCode != null ? fcmErrorCode : status, fields);
        } catch (Exception ignored) {
            return ParsedError.empty();
        }
    }

    public static String sanitizeReasonForLog(Platform platform, String reason) {
        Objects.requireNonNull(platform, "platform");
        if (reason == null) {
            return "UNKNOWN";
        }
        Set<String> allowed = switch (platform) {
            case IOS -> APNS_KNOWN_REASONS;
            case ANDROID -> FCM_KNOWN_REASONS;
        };
        return allowed.contains(reason) ? reason : "UNKNOWN";
    }

    private static String textOrNull(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }
}
