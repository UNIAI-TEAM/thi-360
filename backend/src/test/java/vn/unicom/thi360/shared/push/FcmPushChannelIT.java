package vn.unicom.thi360.shared.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.unicom.thi360.shared.push.PushTestFixtures.CapturedRequest;
import vn.unicom.thi360.shared.push.PushTestFixtures.EmbeddedH2cServer;
import vn.unicom.thi360.shared.push.PushTestFixtures.ScriptedResponse;
import vn.unicom.thi360.shared.push.PushTestFixtures.StepClock;

class FcmPushChannelIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant START = Instant.parse("2026-12-13T10:00:00Z");

    @Test
    void sendsFcmV1PayloadWithUtf8EmojiCachesOAuthTokenAndPreserves4096CharToken(@TempDir Path tempDir)
            throws Exception {
        KeyPair rsa = PushTestFixtures.generateRsaKeyPair();
        StepClock clock = new StepClock(START);
        AtomicInteger oauthCalls = new AtomicInteger();
        AtomicInteger pushCalls = new AtomicInteger();

        try (EmbeddedH2cServer server = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            server.setHandler(req -> {
                if ("/oauth/token".equals(req.path())) {
                    oauthCalls.incrementAndGet();
                    return ScriptedResponse.okJson(
                            "{\"access_token\":\"fake-oauth-access-token\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
                }
                if ("/v1/projects/thi360-test-proj/messages:send".equals(req.path())) {
                    pushCalls.incrementAndGet();
                    return ScriptedResponse.okJson("{\"name\":\"projects/thi360-test-proj/messages/1\"}");
                }
                return ScriptedResponse.statusJson(404, "{}");
            });

            Path sa = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa.json"),
                    "thi360-test-proj",
                    "firebase-test@thi360-test-proj.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/token",
                    rsa);

            PushProperties properties = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(5),
                    PushProperties.Apns.empty(),
                    new PushProperties.Fcm(sa.toString(), server.baseUrl(), null));

            FcmAccessTokenProvider provider = new FcmAccessTokenProvider(
                    properties.fcm(), properties.requestTimeout(), client, MAPPER, clock);
            FcmPushChannel channel = new FcmPushChannel(properties, provider, client, MAPPER, clock);

            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);

            UUID notifId = UUID.randomUUID();
            String token = PushTestFixtures.randomToken();
            PushOutcome first = channel.send(new PushMessage(
                            token,
                            null,
                            notifId,
                            "APPEAL_APPROVED",
                            "Phúc khảo đã có kết quả ✨",
                            "Đề thi V-ACT đợt 1 — Tiếng Việt & Toán 🚀"))
                    .join();
            assertThat(first).isEqualTo(new PushOutcome.Accepted());

            clock.advanceSeconds(54 * 60);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            String prefix = "test-token-";
            String longToken = prefix + "z".repeat(4096 - prefix.length());
            PushOutcome second = channel.send(new PushMessage(
                            longToken, null, UUID.randomUUID(), "ANNOUNCEMENT", "Tiêu đề", "Nội dung"))
                    .join();
            assertThat(second).isEqualTo(new PushOutcome.Accepted());

            assertThat(oauthCalls.get()).isEqualTo(1);
            assertThat(pushCalls.get()).isEqualTo(2);

            CapturedRequest firstPush = server.requests().stream()
                    .filter(r -> r.path().endsWith("/messages:send"))
                    .findFirst()
                    .orElseThrow();
            assertThat(firstPush.header("authorization")).isEqualTo("Bearer fake-oauth-access-token");

            JsonNode root = MAPPER.readTree(firstPush.body());
            JsonNode msg = root.path("message");
            assertThat(msg.path("token").asText()).isEqualTo(token);
            assertThat(msg.path("notification").path("title").asText()).isEqualTo("Phúc khảo đã có kết quả ✨");
            assertThat(msg.path("notification").path("body").asText())
                    .isEqualTo("Đề thi V-ACT đợt 1 — Tiếng Việt & Toán 🚀");
            assertThat(msg.path("data").fieldNames())
                    .toIterable()
                    .containsExactlyInAnyOrder("notificationId", "kind");
            assertThat(msg.path("data").path("notificationId").asText()).isEqualTo(notifId.toString());
            assertThat(msg.path("data").path("kind").asText()).isEqualTo("APPEAL_APPROVED");
            assertThat(msg.path("android").path("priority").asText()).isEqualTo("HIGH");
            assertThat(msg.path("android").path("notification").path("tag").asText()).isEqualTo(notifId.toString());
            assertThat(msg.path("android").path("notification").path("channel_id").asText())
                    .isEqualTo("thi360_notifications");
            assertThat(msg.has("webpush")).isFalse();
            assertThat(msg.has("apns")).isFalse();
            assertThat(msg.path("android").has("collapse_key")).isFalse();
            assertThat(msg.path("android").has("ttl")).isFalse();

            CapturedRequest secondPush = server.requests().stream()
                    .filter(r -> r.path().endsWith("/messages:send"))
                    .skip(1)
                    .findFirst()
                    .orElseThrow();
            assertThat(MAPPER.readTree(secondPush.body()).path("message").path("token").asText())
                    .isEqualTo(longToken);

            clock.advanceSeconds(2 * 60);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            assertThat(oauthCalls.get()).isEqualTo(2);
        }
    }

    @Test
    void parsesRetryAfterSecondsHttpDateAndReturnsRetryOnIoTimeout(@TempDir Path tempDir) throws Exception {
        KeyPair rsa = PushTestFixtures.generateRsaKeyPair();
        StepClock clock = new StepClock(START);

        try (EmbeddedH2cServer server = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            server.setHandler(req -> {
                if ("/oauth/token".equals(req.path())) {
                    return ScriptedResponse.okJson(
                            "{\"access_token\":\"fake-oauth-token\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
                }
                return ScriptedResponse.statusJson(
                        503,
                        Map.of("Retry-After", "120"),
                        "{\"error\":{\"code\":503,\"status\":\"UNAVAILABLE\"}}");
            });

            Path sa = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-retry.json"),
                    "thi360-test-proj",
                    "firebase-test@thi360-test-proj.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/token",
                    rsa);

            PushProperties properties = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofMillis(400),
                    PushProperties.Apns.empty(),
                    new PushProperties.Fcm(sa.toString(), server.baseUrl(), null));
            FcmPushChannel channel = new FcmPushChannel(
                    properties,
                    new FcmAccessTokenProvider(properties.fcm(), properties.requestTimeout(), client, MAPPER, clock),
                    client,
                    MAPPER,
                    clock);

            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            PushMessage msg =
                    new PushMessage(PushTestFixtures.randomToken(), null, UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");

            assertThat(channel.send(msg).join()).isEqualTo(PushOutcome.Retry.after(Duration.ofSeconds(120)));

            server.setHandler(req -> ScriptedResponse.statusJson(
                    429,
                    Map.of("Retry-After", "Sun, 13 Dec 2026 10:04:00 GMT"),
                    "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\"}}"));
            assertThat(channel.send(msg).join()).isEqualTo(PushOutcome.Retry.after(Duration.ofMinutes(4)));

            server.setHandler(req -> ScriptedResponse.delayed(200, "{}", 1500));
            assertThat(channel.send(msg).join()).isEqualTo(PushOutcome.Retry.withoutDelay());
        }
    }

    @Test
    void prepareClassifiesMissingCorruptOAuth400Or401AndUnreachableWithoutCallingPushEndpoint(@TempDir Path tempDir)
            throws Exception {
        KeyPair rsa = PushTestFixtures.generateRsaKeyPair();
        StepClock clock = new StepClock(START);
        AtomicInteger pushCalls = new AtomicInteger();

        try (EmbeddedH2cServer server = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            server.setHandler(req -> {
                if (req.path().endsWith("/messages:send")) {
                    pushCalls.incrementAndGet();
                    return ScriptedResponse.okJson("{}");
                }
                if ("/oauth/400".equals(req.path())) {
                    return ScriptedResponse.statusJson(400, "{\"error\":\"invalid_grant\"}");
                }
                if ("/oauth/401".equals(req.path())) {
                    return ScriptedResponse.statusJson(401, "{\"error\":\"unauthorized\"}");
                }
                if ("/oauth/503".equals(req.path())) {
                    return ScriptedResponse.statusJson(503, "{\"error\":\"temporarily_unavailable\"}");
                }
                if ("/oauth/slow".equals(req.path())) {
                    return ScriptedResponse.delayed(200, "{}", 1500);
                }
                return ScriptedResponse.statusJson(404, "{}");
            });

            FcmPushChannel missing = channelFor(
                    tempDir.resolve("does-not-exist.json"), server.baseUrl(), null, client, clock);
            assertThat(missing.prepare()).isEqualTo(ChannelState.NOT_CONFIGURED);

            Path corrupt = tempDir.resolve("corrupt.json");
            Files.writeString(corrupt, "{not json");
            assertThat(channelFor(corrupt, server.baseUrl(), null, client, clock).prepare())
                    .isEqualTo(ChannelState.CONFIG_ERROR);

            Path sa400 = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-400.json"),
                    "proj",
                    "sa@proj.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/400",
                    rsa);
            assertThat(channelFor(sa400, server.baseUrl(), null, client, clock).prepare())
                    .isEqualTo(ChannelState.CONFIG_ERROR);

            Path sa401 = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-401.json"),
                    "proj",
                    "sa@proj.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/401",
                    rsa);
            assertThat(channelFor(sa401, server.baseUrl(), null, client, clock).prepare())
                    .isEqualTo(ChannelState.CONFIG_ERROR);

            Path sa503 = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-503.json"),
                    "proj",
                    "sa@proj.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/503",
                    rsa);
            assertThat(channelFor(sa503, server.baseUrl(), null, client, clock).prepare())
                    .isEqualTo(ChannelState.TEMPORARILY_UNAVAILABLE);

            Path saTimeout = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-timeout.json"),
                    "proj",
                    "sa@proj.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/slow",
                    rsa);
            PushProperties fastTimeout = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofMillis(300),
                    PushProperties.Apns.empty(),
                    new PushProperties.Fcm(saTimeout.toString(), server.baseUrl(), null));
            FcmPushChannel timeoutChannel = new FcmPushChannel(
                    fastTimeout,
                    new FcmAccessTokenProvider(fastTimeout.fcm(), fastTimeout.requestTimeout(), client, MAPPER, clock),
                    client,
                    MAPPER,
                    clock);
            assertThat(timeoutChannel.prepare()).isEqualTo(ChannelState.TEMPORARILY_UNAVAILABLE);

            int closedPort;
            try (var socket = new java.net.ServerSocket(0)) {
                closedPort = socket.getLocalPort();
            }
            Path saUnreachable = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-down.json"),
                    "proj",
                    "sa@proj.iam.gserviceaccount.com",
                    "http://127.0.0.1:" + closedPort + "/oauth/token",
                    rsa);
            assertThat(channelFor(saUnreachable, server.baseUrl(), null, client, clock).prepare())
                    .isEqualTo(ChannelState.TEMPORARILY_UNAVAILABLE);

            assertThat(pushCalls.get()).isZero();
        }
    }

    private static FcmPushChannel channelFor(
            Path saPath, String baseUrl, String tokenUriOverride, HttpClient client, StepClock clock) {
        PushProperties properties = new PushProperties(
                Duration.ofSeconds(2),
                Duration.ofSeconds(2),
                PushProperties.Apns.empty(),
                new PushProperties.Fcm(saPath.toString(), baseUrl, tokenUriOverride));
        return new FcmPushChannel(
                properties,
                new FcmAccessTokenProvider(properties.fcm(), properties.requestTimeout(), client, MAPPER, clock),
                client,
                MAPPER,
                clock);
    }

    private static HttpClient newHttpClient() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }
}
