package vn.unicom.thi360.shared.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import vn.unicom.thi360.shared.push.PushChannel.Platform;
import vn.unicom.thi360.shared.push.PushOutcome.FailureReason;

class PushResponseClassifierTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void apns410UnregisteredIsTokenInvalid() {
        PushOutcome outcome =
                PushResponseClassifier.classify(Platform.IOS, 410, "Unregistered", List.of(), null, NOW);
        assertThat(outcome).isEqualTo(new PushOutcome.TokenInvalid());
    }

    @ParameterizedTest(name = "APNs {0} reason={1} -> {2}")
    @MethodSource("apnsCases")
    void classifiesApnsResponses(int status, String reason, String retryAfter, PushOutcome expected) {
        PushOutcome actual =
                PushResponseClassifier.classify(Platform.IOS, status, reason, List.of(), retryAfter, NOW);
        assertThat(actual).isEqualTo(expected);
    }

    private static Stream<Arguments> apnsCases() {
        return Stream.of(
                Arguments.of(200, null, null, new PushOutcome.Accepted()),
                Arguments.of(200, null, "120", new PushOutcome.Accepted()),
                Arguments.of(204, null, null, new PushOutcome.Accepted()),
                Arguments.of(301, null, null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(301, null, "60", new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(307, null, null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(307, null, "120", new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(307, "Unregistered", "30", new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(410, "Unregistered", null, new PushOutcome.TokenInvalid()),
                Arguments.of(410, "ExpiredToken", null, new PushOutcome.TokenInvalid()),
                Arguments.of(410, "OtherReason", null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(410, null, null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(400, "BadDeviceToken", null, new PushOutcome.TokenInvalid()),
                Arguments.of(400, "BadTopic", null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(400, "DeviceTokenNotForTopic", null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(400, "TopicDisallowed", null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(400, "MissingTopic", null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(400, "BadCertificate", null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(
                        400, "BadCertificateEnvironment", null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(403, "InvalidProviderToken", null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(403, "ExpiredProviderToken", null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(403, "MissingProviderToken", null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(403, "UnknownReason", null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(403, null, null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(400, "PayloadEmpty", null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(400, "BadCollapseId", null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(400, "UnknownReason", null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(400, null, null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(404, "BadPath", null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(405, "MethodNotAllowed", null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(413, "PayloadTooLarge", null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(429, "TooManyRequests", null, PushOutcome.Retry.withoutDelay()),
                Arguments.of(429, "TooManyRequests", "120", PushOutcome.Retry.after(Duration.ofSeconds(120))),
                Arguments.of(
                        429,
                        "TooManyRequests",
                        "Sun, 13 Dec 2026 10:02:30 GMT",
                        PushOutcome.Retry.after(Duration.ofSeconds(150))),
                Arguments.of(500, "InternalServerError", null, PushOutcome.Retry.withoutDelay()),
                Arguments.of(503, "ServiceUnavailable", "60", PushOutcome.Retry.after(Duration.ofSeconds(60))),
                Arguments.of(503, "Shutdown", "-10", PushOutcome.Retry.withoutDelay()),
                Arguments.of(503, "Shutdown", "not-a-date", PushOutcome.Retry.withoutDelay()));
    }

    @ParameterizedTest(name = "FCM {0} reason={1} fields={2} -> {4}")
    @MethodSource("fcmCases")
    void classifiesFcmResponses(
            int status, String reason, List<String> fields, String retryAfter, PushOutcome expected) {
        PushOutcome actual =
                PushResponseClassifier.classify(Platform.ANDROID, status, reason, fields, retryAfter, NOW);
        assertThat(actual).isEqualTo(expected);
    }

    private static Stream<Arguments> fcmCases() {
        return Stream.of(
                Arguments.of(200, null, List.of(), null, new PushOutcome.Accepted()),
                Arguments.of(200, null, List.of(), "120", new PushOutcome.Accepted()),
                Arguments.of(301, null, List.of(), null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(301, null, List.of(), "60", new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(307, null, List.of(), null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(307, null, List.of(), "120", new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(
                        307,
                        "UNREGISTERED",
                        List.of(),
                        "30",
                        new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(404, "UNREGISTERED", List.of(), null, new PushOutcome.TokenInvalid()),
                Arguments.of(
                        400, "UNREGISTERED", List.of(), null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(
                        401, "UNREGISTERED", List.of(), null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(
                        403, "UNREGISTERED", List.of(), null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(
                        401,
                        "INVALID_ARGUMENT",
                        List.of("message.token"),
                        null,
                        new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(
                        403,
                        "INVALID_ARGUMENT",
                        List.of("message.token"),
                        null,
                        new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(
                        400, "INVALID_ARGUMENT", List.of("message.token"), null, new PushOutcome.TokenInvalid()),
                Arguments.of(
                        400,
                        "INVALID_ARGUMENT",
                        List.of("message.token", "message.token"),
                        null,
                        new PushOutcome.TokenInvalid()),
                Arguments.of(
                        400,
                        "INVALID_ARGUMENT",
                        List.of("message.android.notification.title"),
                        null,
                        new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(
                        400,
                        "INVALID_ARGUMENT",
                        List.of(),
                        null,
                        new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(
                        400,
                        "INVALID_ARGUMENT",
                        List.of("message.token", "message.notification.title"),
                        null,
                        new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(
                        403,
                        "SENDER_ID_MISMATCH",
                        List.of(),
                        null,
                        new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(
                        401,
                        "THIRD_PARTY_AUTH_ERROR",
                        List.of(),
                        null,
                        new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(401, null, List.of(), null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(
                        403,
                        "PERMISSION_DENIED",
                        List.of(),
                        null,
                        new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(403, null, List.of(), null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(404, "NOT_FOUND", List.of(), null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(413, null, List.of(), null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(429, "QUOTA_EXCEEDED", List.of(), "90", PushOutcome.Retry.after(Duration.ofSeconds(90))),
                Arguments.of(
                        429,
                        "QUOTA_EXCEEDED",
                        List.of(),
                        "Sun, 13 Dec 2026 10:05:00 GMT",
                        PushOutcome.Retry.after(Duration.ofMinutes(5))),
                Arguments.of(500, "INTERNAL", List.of(), null, PushOutcome.Retry.withoutDelay()),
                Arguments.of(503, "UNAVAILABLE", List.of(), "120", PushOutcome.Retry.after(Duration.ofSeconds(120))));
    }

    @ParameterizedTest
    @MethodSource("incompleteResponseCases")
    void classifiesIncompleteResponsesUsingReceivedStatusAndRetryAfter(
            Platform platform, int status, String retryAfter, PushOutcome expected) {
        assertThat(PushResponseClassifier.classifyIncompleteResponse(platform, status, retryAfter, NOW))
                .isEqualTo(expected);
    }

    private static Stream<Arguments> incompleteResponseCases() {
        return Stream.of(
                Arguments.of(Platform.IOS, 200, null, PushOutcome.Retry.withoutDelay()),
                Arguments.of(Platform.IOS, 200, "120", PushOutcome.Retry.after(Duration.ofSeconds(120))),
                Arguments.of(
                        Platform.IOS,
                        200,
                        "Sun, 13 Dec 2026 10:02:30 GMT",
                        PushOutcome.Retry.after(Duration.ofSeconds(150))),
                Arguments.of(Platform.IOS, 200, "not-a-date", PushOutcome.Retry.withoutDelay()),
                Arguments.of(Platform.IOS, 204, "120", PushOutcome.Retry.after(Duration.ofSeconds(120))),
                Arguments.of(Platform.ANDROID, 200, null, PushOutcome.Retry.withoutDelay()),
                Arguments.of(Platform.ANDROID, 200, "120", PushOutcome.Retry.after(Duration.ofSeconds(120))),
                Arguments.of(
                        Platform.ANDROID,
                        200,
                        "Sun, 13 Dec 2026 10:02:30 GMT",
                        PushOutcome.Retry.after(Duration.ofSeconds(150))),
                Arguments.of(Platform.ANDROID, 200, "-10", PushOutcome.Retry.withoutDelay()),
                Arguments.of(Platform.IOS, 503, "120", PushOutcome.Retry.after(Duration.ofSeconds(120))),
                Arguments.of(Platform.ANDROID, 503, "120", PushOutcome.Retry.after(Duration.ofSeconds(120))),
                Arguments.of(
                        Platform.IOS,
                        429,
                        "Sun, 13 Dec 2026 10:02:30 GMT",
                        PushOutcome.Retry.after(Duration.ofSeconds(150))),
                Arguments.of(
                        Platform.ANDROID,
                        429,
                        "Sun, 13 Dec 2026 10:02:30 GMT",
                        PushOutcome.Retry.after(Duration.ofSeconds(150))),
                Arguments.of(Platform.IOS, 503, null, PushOutcome.Retry.withoutDelay()),
                Arguments.of(Platform.ANDROID, 503, "-5", PushOutcome.Retry.withoutDelay()),
                Arguments.of(Platform.IOS, 307, "60", new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(Platform.ANDROID, 301, "60", new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(Platform.IOS, 403, null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(Platform.ANDROID, 401, null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(Platform.ANDROID, 403, null, new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG)),
                Arguments.of(Platform.IOS, 410, null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(Platform.ANDROID, 404, null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(Platform.IOS, 400, null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)),
                Arguments.of(Platform.ANDROID, 400, null, new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED)));
    }

    @ParameterizedTest
    @MethodSource("transportErrors")
    void classifiesTransportFailuresAsRetry(Throwable error) {
        assertThat(PushResponseClassifier.classifyTransportError(error))
                .isEqualTo(PushOutcome.Retry.withoutDelay());
    }

    private static Stream<Arguments> transportErrors() {
        return Stream.of(
                Arguments.of(new HttpTimeoutException("timed out")),
                Arguments.of(new SocketTimeoutException("read timed out")),
                Arguments.of(new ConnectException("connection refused")),
                Arguments.of(new IOException("broken pipe")),
                Arguments.of(new CompletionException(new HttpTimeoutException("wrapped timeout"))));
    }

    @ParameterizedTest
    @CsvSource({
        "120,120",
        "0,0",
        "' 45 ',45",
        "'Sun, 13 Dec 2026 10:01:30 GMT',90"
    })
    void parsesValidRetryAfterValues(String header, long expectedSeconds) {
        assertThat(PushResponseClassifier.parseRetryAfter(header, NOW))
                .contains(Duration.ofSeconds(expectedSeconds));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "-1", "-120", "abc", "Sun, 13 Dec 2026 09:59:59 GMT"})
    void discardsNegativePastOrInvalidRetryAfter(String header) {
        assertThat(PushResponseClassifier.parseRetryAfter(header, NOW)).isEmpty();
    }

    @Test
    void discardsNullRetryAfter() {
        assertThat(PushResponseClassifier.parseRetryAfter(null, NOW)).isEmpty();
    }

    @Test
    void extractsApnsAndFcmErrorDetailsFromJsonBodies() {
        var apns = PushResponseClassifier.parseApnsError(
                "{\"reason\":\"BadDeviceToken\",\"timestamp\":1700000000}", MAPPER);
        assertThat(apns.reason()).isEqualTo("BadDeviceToken");
        assertThat(apns.badRequestFields()).isEmpty();

        String fcmTokenInvalidBody = """
                {
                  "error": {
                    "code": 400,
                    "message": "Invalid token test-token-secret",
                    "status": "INVALID_ARGUMENT",
                    "details": [
                      {
                        "@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError",
                        "errorCode": "INVALID_ARGUMENT"
                      },
                      {
                        "@type": "type.googleapis.com/google.rpc.BadRequest",
                        "fieldViolations": [
                          {"field": "message.token", "description": "Invalid registration token"}
                        ]
                      }
                    ]
                  }
                }
                """;
        var fcm = PushResponseClassifier.parseFcmError(fcmTokenInvalidBody, MAPPER);
        assertThat(fcm.reason()).isEqualTo("INVALID_ARGUMENT");
        assertThat(fcm.badRequestFields()).containsExactly("message.token");

        String fcmUnregisteredBody = """
                {
                  "error": {
                    "code": 404,
                    "message": "Requested entity was not found.",
                    "status": "NOT_FOUND",
                    "details": [
                      {
                        "@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError",
                        "errorCode": "UNREGISTERED"
                      }
                    ]
                  }
                }
                """;
        var unregistered = PushResponseClassifier.parseFcmError(fcmUnregisteredBody, MAPPER);
        assertThat(unregistered.reason()).isEqualTo("UNREGISTERED");
        assertThat(PushResponseClassifier.classify(
                        Platform.ANDROID, 404, unregistered.reason(), unregistered.badRequestFields(), null, NOW))
                .isEqualTo(new PushOutcome.TokenInvalid());
        assertThat(PushResponseClassifier.classify(
                        Platform.ANDROID, 401, unregistered.reason(), unregistered.badRequestFields(), null, NOW))
                .isEqualTo(new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG));
        assertThat(PushResponseClassifier.classify(
                        Platform.ANDROID, 403, unregistered.reason(), unregistered.badRequestFields(), null, NOW))
                .isEqualTo(new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG));
        assertThat(PushResponseClassifier.classify(
                        Platform.ANDROID, 401, fcm.reason(), fcm.badRequestFields(), null, NOW))
                .isEqualTo(new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG));
        assertThat(PushResponseClassifier.classify(
                        Platform.ANDROID, 403, fcm.reason(), fcm.badRequestFields(), null, NOW))
                .isEqualTo(new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG));
    }

    @Test
    void sanitizesReasonsUsingPerPlatformAllowlistOnly() {
        String hex64Token = "0123456789abcdef".repeat(4);
        String underscoreToken = "test_token_1234567890abcdef";

        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.IOS, "BadDeviceToken"))
                .isEqualTo("BadDeviceToken");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.IOS, "Unregistered"))
                .isEqualTo("Unregistered");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.IOS, "SENDER_ID_MISMATCH"))
                .isEqualTo("UNKNOWN");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.IOS, hex64Token)).isEqualTo("UNKNOWN");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.IOS, underscoreToken)).isEqualTo("UNKNOWN");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.IOS, "test-token-12345678"))
                .isEqualTo("UNKNOWN");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.IOS, null)).isEqualTo("UNKNOWN");

        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.ANDROID, "SENDER_ID_MISMATCH"))
                .isEqualTo("SENDER_ID_MISMATCH");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.ANDROID, "INVALID_ARGUMENT"))
                .isEqualTo("INVALID_ARGUMENT");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.ANDROID, "UNREGISTERED"))
                .isEqualTo("UNREGISTERED");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.ANDROID, "BadDeviceToken"))
                .isEqualTo("UNKNOWN");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.ANDROID, hex64Token)).isEqualTo("UNKNOWN");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.ANDROID, underscoreToken)).isEqualTo("UNKNOWN");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.ANDROID, "Invalid token secret"))
                .isEqualTo("UNKNOWN");
        assertThat(PushResponseClassifier.sanitizeReasonForLog(Platform.ANDROID, null)).isEqualTo("UNKNOWN");

        var parsedWithTokenReason = new PushResponseClassifier.ParsedError(hex64Token, List.of("message.token"));
        assertThat(parsedWithTokenReason.toString()).doesNotContain(hex64Token);
    }
}
