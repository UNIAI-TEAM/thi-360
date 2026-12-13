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

public class FcmPushChannel implements PushChannel {

    private static final Logger log = LoggerFactory.getLogger(FcmPushChannel.class);
    public static final String ANDROID_NOTIFICATION_CHANNEL_ID = "thi360_notifications";

    private final PushProperties properties;
    private final FcmAccessTokenProvider tokenProvider;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public FcmPushChannel(
            PushProperties properties,
            FcmAccessTokenProvider tokenProvider,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        this.properties = properties;
        this.tokenProvider = tokenProvider;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public Platform platform() {
        return Platform.ANDROID;
    }

    @Override
    public ChannelState prepare() {
        return tokenProvider.prepare();
    }

    @Override
    public CompletableFuture<PushOutcome> send(PushMessage message) {
        FcmAccessTokenProvider.AccessTokenResult tokenResult = tokenProvider.currentToken();
        if (tokenResult instanceof FcmAccessTokenProvider.AccessTokenResult.Unavailable unavailable) {
            return CompletableFuture.completedFuture(toOutcome(unavailable.state()));
        }
        FcmAccessTokenProvider.AccessTokenResult.Ready ready =
                (FcmAccessTokenProvider.AccessTokenResult.Ready) tokenResult;

        byte[] payload;
        try {
            payload = serializePayload(message);
        } catch (JsonProcessingException ex) {
            log.warn(
                    "Push delivery rejected: channel=ANDROID notificationId={} httpStatus=0 reason=PAYLOAD_SERIALIZE_ERROR",
                    message.notificationId());
            return CompletableFuture.completedFuture(new PushOutcome.Failed(FailureReason.PAYLOAD_REJECTED));
        }

        URI uri = URI.create(properties.fcm().baseUrl() + "/v1/projects/" + ready.projectId() + "/messages:send");
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(properties.requestTimeout())
                .header("Authorization", "Bearer " + ready.accessToken())
                .header("Content-Type", "application/json; charset=utf-8")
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
                    return handleResponse(message, ready.generation(), response, responseInfoHolder.get(), error);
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
                if (status == 401) {
                    tokenProvider.markRefreshNeeded(credentialGeneration);
                }
                String retryAfter = receivedInfo.headers().firstValue("retry-after").orElse(null);
                log.warn(
                        "Push delivery transport failure: channel=ANDROID notificationId={} httpStatus={} error={}",
                        message.notificationId(),
                        status,
                        transportCategory(error));
                return PushResponseClassifier.classifyIncompleteResponse(
                        Platform.ANDROID, status, retryAfter, clock.instant());
            }
            log.warn(
                    "Push delivery transport failure: channel=ANDROID notificationId={} error={}",
                    message.notificationId(),
                    transportCategory(error));
            return PushResponseClassifier.classifyTransportError(error);
        }
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            return new PushOutcome.Accepted();
        }
        if (status == 401) {
            tokenProvider.markRefreshNeeded(credentialGeneration);
        }
        PushResponseClassifier.ParsedError parsed =
                PushResponseClassifier.parseFcmError(response.body(), objectMapper);
        String retryAfter = response.headers().firstValue("retry-after").orElse(null);
        PushOutcome outcome = PushResponseClassifier.classify(
                Platform.ANDROID, status, parsed.reason(), parsed.badRequestFields(), retryAfter, clock.instant());
        log.warn(
                "Push delivery rejected: channel=ANDROID notificationId={} httpStatus={} reason={}",
                message.notificationId(),
                status,
                PushResponseClassifier.sanitizeReasonForLog(Platform.ANDROID, parsed.reason()));
        return outcome;
    }

    private byte[] serializePayload(PushMessage message) throws JsonProcessingException {
        Map<String, Object> notification = new LinkedHashMap<>();
        notification.put("title", message.title());
        notification.put("body", message.body());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("notificationId", message.notificationId().toString());
        data.put("kind", message.kind());

        Map<String, Object> androidNotification = new LinkedHashMap<>();
        androidNotification.put("tag", message.notificationId().toString());
        androidNotification.put("channel_id", ANDROID_NOTIFICATION_CHANNEL_ID);

        Map<String, Object> android = new LinkedHashMap<>();
        android.put("priority", "HIGH");
        android.put("notification", androidNotification);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", message.token());
        body.put("notification", notification);
        body.put("data", data);
        body.put("android", android);

        return objectMapper.writeValueAsBytes(Map.of("message", body));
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
}
