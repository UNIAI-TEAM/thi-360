package vn.unicom.thi360.shared.push;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.unicom.thi360.shared.push.PushOutcome.FailureReason;

public class ApnsPushChannel implements PushChannel {

    private static final Logger log = LoggerFactory.getLogger(ApnsPushChannel.class);
    private static final String ENV_DEVELOPMENT = "development";
    private static final String ENV_PRODUCTION = "production";

    private final PushProperties properties;
    private final ApnsJwtSigner jwtSigner;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ApnsPushChannel(
            PushProperties properties,
            ApnsJwtSigner jwtSigner,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        this.properties = properties;
        this.jwtSigner = jwtSigner;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public Platform platform() {
        return Platform.IOS;
    }

    @Override
    public ChannelState prepare() {
        return jwtSigner.prepare();
    }

    @Override
    public CompletableFuture<PushOutcome> send(PushMessage message) {
        String baseUrl = resolveBaseUrl(message.apnsEnvironment());
        if (baseUrl == null) {
            log.warn(
                    "Push delivery rejected: channel=IOS notificationId={} httpStatus=0 reason=INVALID_APNS_ENVIRONMENT",
                    message.notificationId());
            return CompletableFuture.completedFuture(new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED));
        }

        ApnsJwtSigner.TokenResult tokenResult = jwtSigner.currentToken();
        if (tokenResult instanceof ApnsJwtSigner.TokenResult.Unavailable unavailable) {
            return CompletableFuture.completedFuture(toOutcome(unavailable.state()));
        }
        ApnsJwtSigner.TokenResult.Signed signed = (ApnsJwtSigner.TokenResult.Signed) tokenResult;

        byte[] payload;
        try {
            payload = serializePayload(message);
        } catch (JsonProcessingException ex) {
            log.warn(
                    "Push delivery rejected: channel=IOS notificationId={} httpStatus=0 reason=PAYLOAD_SERIALIZE_ERROR",
                    message.notificationId());
            return CompletableFuture.completedFuture(new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED));
        }

        URI uri = URI.create(baseUrl + "/3/device/" + encodePathSegment(message.token()));
        HttpRequest request = HttpRequest.newBuilder(uri)
                .version(HttpClient.Version.HTTP_2)
                .timeout(properties.requestTimeout())
                .header("authorization", "bearer " + signed.jwt())
                .header("apns-push-type", "alert")
                .header("apns-topic", properties.apns().topic())
                .header("apns-priority", "10")
                .header("apns-collapse-id", message.notificationId().toString())
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build();

        AtomicReference<HttpResponse.ResponseInfo> responseInfoHolder = new AtomicReference<>();
        // HttpRequest.timeout only covers response headers on JDK 21; bound total header+body time explicitly
        // and capture ResponseInfo on header arrival so Retry-After survives a body read timeout.
        CompletableFuture<HttpResponse<String>> httpFuture = httpClient.sendAsync(request, responseInfo -> {
            responseInfoHolder.set(responseInfo);
            return HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
        });
        return httpFuture
                .copy()
                .orTimeout(Math.max(1L, properties.requestTimeout().toMillis()), TimeUnit.MILLISECONDS)
                .handle((response, error) -> {
                    if (error != null && !httpFuture.isDone()) {
                        httpFuture.cancel(true);
                    }
                    return handleResponse(message, signed.generation(), response, responseInfoHolder.get(), error);
                });
    }

    private PushOutcome handleResponse(
            PushMessage message,
            long credentialGeneration,
            HttpResponse<String> response,
            HttpResponse.ResponseInfo receivedInfo,
            Throwable error) {
        if (error != null) {
            if (receivedInfo != null) {
                int status = receivedInfo.statusCode();
                if (status == 403) {
                    jwtSigner.markRefreshNeeded(credentialGeneration);
                }
                String retryAfter = receivedInfo.headers().firstValue("retry-after").orElse(null);
                log.warn(
                        "Push delivery transport failure: channel=IOS notificationId={} httpStatus={} error={}",
                        message.notificationId(),
                        status,
                        transportCategory(error));
                return PushResponseClassifier.classifyIncompleteResponse(
                        Platform.IOS, status, retryAfter, clock.instant());
            }
            log.warn(
                    "Push delivery transport failure: channel=IOS notificationId={} error={}",
                    message.notificationId(),
                    transportCategory(error));
            return PushResponseClassifier.classifyTransportError(error);
        }
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            return new PushOutcome.Accepted();
        }
        if (status == 403) {
            jwtSigner.markRefreshNeeded(credentialGeneration);
        }
        PushResponseClassifier.ParsedError parsed =
                PushResponseClassifier.parseApnsError(response.body(), objectMapper);
        String retryAfter = response.headers().firstValue("retry-after").orElse(null);
        PushOutcome outcome = PushResponseClassifier.classify(
                Platform.IOS, status, parsed.reason(), parsed.badRequestFields(), retryAfter, clock.instant());
        log.warn(
                "Push delivery rejected: channel=IOS notificationId={} httpStatus={} reason={}",
                message.notificationId(),
                status,
                PushResponseClassifier.sanitizeReasonForLog(Platform.IOS, parsed.reason()));
        return outcome;
    }

    private String resolveBaseUrl(String apnsEnvironment) {
        if (ENV_DEVELOPMENT.equals(apnsEnvironment)) {
            return properties.apns().sandboxBaseUrl();
        }
        if (ENV_PRODUCTION.equals(apnsEnvironment)) {
            return properties.apns().productionBaseUrl();
        }
        return null;
    }

    private byte[] serializePayload(PushMessage message) throws JsonProcessingException {
        Map<String, Object> alert = new LinkedHashMap<>();
        alert.put("title", message.title());
        alert.put("body", message.body());

        Map<String, Object> aps = new LinkedHashMap<>();
        aps.put("alert", alert);
        aps.put("sound", "default");

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("aps", aps);
        root.put("notificationId", message.notificationId().toString());
        root.put("kind", message.kind());
        return objectMapper.writeValueAsBytes(root);
    }

    private static PushOutcome toOutcome(ChannelState state) {
        return switch (state) {
            case TEMPORARILY_UNAVAILABLE -> PushOutcome.Retry.withoutDelay();
            case NOT_CONFIGURED, CONFIG_ERROR, READY -> new PushOutcome.Failed(FailureReason.CHANNEL_CONFIG);
        };
    }

    private static String transportCategory(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return (cause instanceof HttpTimeoutException || cause instanceof TimeoutException)
                ? "TIMEOUT"
                : cause.getClass().getSimpleName();
    }

    // Encodes only characters outside RFC 3986 path-segment pchar so valid device tokens pass unchanged
    // while preventing URI.create exceptions that would embed raw token characters in their message.
    private static String encodePathSegment(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder out = new StringBuilder(bytes.length);
        for (byte b : bytes) {
            int ch = b & 0xFF;
            if (isUnreservedOrSubDelim(ch)) {
                out.append((char) ch);
            } else {
                out.append('%');
                out.append(Character.toUpperCase(Character.forDigit((ch >> 4) & 0xF, 16)));
                out.append(Character.toUpperCase(Character.forDigit(ch & 0xF, 16)));
            }
        }
        return out.toString();
    }

    private static boolean isUnreservedOrSubDelim(int ch) {
        return (ch >= 'a' && ch <= 'z')
                || (ch >= 'A' && ch <= 'Z')
                || (ch >= '0' && ch <= '9')
                || ch == '-'
                || ch == '.'
                || ch == '_'
                || ch == '~'
                || ch == ':'
                || ch == '@';
    }
}
