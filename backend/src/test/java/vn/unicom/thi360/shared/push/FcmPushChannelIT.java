package vn.unicom.thi360.shared.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
        RSAPublicKey rsaPublicKey = (RSAPublicKey) rsa.getPublic();
        StepClock clock = new StepClock(START);
        AtomicInteger oauthCalls = new AtomicInteger();
        AtomicInteger pushCalls = new AtomicInteger();
        List<String> oauthVerificationErrors = new CopyOnWriteArrayList<>();
        String clientEmail = "firebase-test@thi360-test-proj.iam.gserviceaccount.com";

        try (EmbeddedH2cServer server = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            String tokenUri = server.baseUrl() + "/oauth/token";
            server.setHandler(req -> {
                if ("/oauth/token".equals(req.path())) {
                    int callNum = oauthCalls.incrementAndGet();
                    String error = verifyOAuthRequest(req, rsaPublicKey, clientEmail, tokenUri);
                    if (error != null) {
                        oauthVerificationErrors.add(error);
                        return ScriptedResponse.statusJson(400, "{\"error\":\"invalid_grant\"}");
                    }
                    return ScriptedResponse.okJson(
                            "{\"access_token\":\"fake-oauth-access-token-" + callNum
                                    + "\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
                }
                if ("/v1/projects/thi360-test-proj/messages:send".equals(req.path())) {
                    pushCalls.incrementAndGet();
                    return ScriptedResponse.okJson("{\"name\":\"projects/thi360-test-proj/messages/1\"}");
                }
                return ScriptedResponse.statusJson(404, "{}");
            });

            Path sa = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa.json"), "thi360-test-proj", clientEmail, tokenUri, rsa);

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

            clock.advanceSeconds(2 * 60);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            assertThat(oauthCalls.get()).isEqualTo(2);
            PushOutcome third = channel.send(new PushMessage(
                            token, null, UUID.randomUUID(), "ANNOUNCEMENT", "Sau làm mới", "Nội dung mới"))
                    .join();
            assertThat(third).isEqualTo(new PushOutcome.Accepted());
            assertThat(pushCalls.get()).isEqualTo(3);
            assertThat(oauthVerificationErrors).isEmpty();

            List<CapturedRequest> pushRequests = server.requests().stream()
                    .filter(r -> r.path().endsWith("/messages:send"))
                    .toList();
            assertThat(pushRequests).hasSize(3);

            CapturedRequest firstPush = pushRequests.get(0);
            assertThat(firstPush.header("authorization")).isEqualTo("Bearer fake-oauth-access-token-1");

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

            CapturedRequest secondPush = pushRequests.get(1);
            assertThat(secondPush.header("authorization")).isEqualTo("Bearer fake-oauth-access-token-1");
            assertThat(MAPPER.readTree(secondPush.body()).path("message").path("token").asText())
                    .isEqualTo(longToken);

            CapturedRequest thirdPush = pushRequests.get(2);
            assertThat(thirdPush.header("authorization")).isEqualTo("Bearer fake-oauth-access-token-2");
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

    @Test
    void sendNeverCallsOAuthSynchronouslyAndLate401RefreshesOnlyMatchingGeneration(@TempDir Path tempDir)
            throws Exception {
        KeyPair rsa = PushTestFixtures.generateRsaKeyPair();
        StepClock clock = new StepClock(START);
        AtomicInteger oauthCalls = new AtomicInteger();
        AtomicInteger pushSeq = new AtomicInteger();
        CountDownLatch slowPushArrived = new CountDownLatch(1);
        CountDownLatch releaseSlow401 = new CountDownLatch(1);

        try (EmbeddedH2cServer server = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            server.setHandler(req -> {
                if ("/oauth/token".equals(req.path())) {
                    int n = oauthCalls.incrementAndGet();
                    return ScriptedResponse.okJson(
                            "{\"access_token\":\"fake-oauth-gen-" + n + "\",\"expires_in\":3600}");
                }
                int n = pushSeq.incrementAndGet();
                if (n == 1) {
                    slowPushArrived.countDown();
                    try {
                        releaseSlow401.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    return ScriptedResponse.statusJson(401, "{\"error\":{\"code\":401,\"status\":\"UNAUTHENTICATED\"}}");
                }
                if (n == 2 || n == 5) {
                    return ScriptedResponse.statusJson(401, "{\"error\":{\"code\":401,\"status\":\"UNAUTHENTICATED\"}}");
                }
                return ScriptedResponse.okJson("{\"name\":\"projects/thi360-gen/messages/" + n + "\"}");
            });

            Path sa = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-gen.json"),
                    "thi360-gen",
                    "gen@thi360-gen.iam.gserviceaccount.com",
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
            assertThat(oauthCalls.get()).isEqualTo(1);

            clock.advanceSeconds(56 * 60);

            PushMessage msg =
                    new PushMessage(PushTestFixtures.randomToken(), null, UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");
            CompletableFuture<PushOutcome> late401Future = channel.send(msg);
            assertThat(slowPushArrived.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(channel.send(msg).join())
                    .isEqualTo(new PushOutcome.Failed(PushOutcome.FailureReason.CHANNEL_CONFIG));
            assertThat(channel.send(msg).join()).isEqualTo(new PushOutcome.Accepted());
            assertThat(oauthCalls.get()).isEqualTo(1);

            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            assertThat(oauthCalls.get()).isEqualTo(2);

            releaseSlow401.countDown();
            assertThat(late401Future.join())
                    .isEqualTo(new PushOutcome.Failed(PushOutcome.FailureReason.CHANNEL_CONFIG));

            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            assertThat(oauthCalls.get()).isEqualTo(2);
            assertThat(channel.send(msg).join()).isEqualTo(new PushOutcome.Accepted());

            assertThat(channel.send(msg).join())
                    .isEqualTo(new PushOutcome.Failed(PushOutcome.FailureReason.CHANNEL_CONFIG));
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            assertThat(oauthCalls.get()).isEqualTo(3);

            List<CapturedRequest> pushReqs = server.requests().stream()
                    .filter(r -> r.path().endsWith("/messages:send"))
                    .toList();
            assertThat(pushReqs).hasSize(5);
            assertThat(pushReqs.get(0).header("authorization")).isEqualTo("Bearer fake-oauth-gen-1");
            assertThat(pushReqs.get(1).header("authorization")).isEqualTo("Bearer fake-oauth-gen-1");
            assertThat(pushReqs.get(2).header("authorization")).isEqualTo("Bearer fake-oauth-gen-1");
            assertThat(pushReqs.get(3).header("authorization")).isEqualTo("Bearer fake-oauth-gen-2");
            assertThat(pushReqs.get(4).header("authorization")).isEqualTo("Bearer fake-oauth-gen-2");
        }
    }

    @Test
    void returnsRetryAndTemporarilyUnavailableWithinTimeoutWhenBodyHangsAfterHeaders(@TempDir Path tempDir)
            throws Exception {
        KeyPair rsa = PushTestFixtures.generateRsaKeyPair();
        StepClock clock = new StepClock(START);
        AtomicInteger pushCalls = new AtomicInteger();
        AtomicInteger hangingOAuthCalls = new AtomicInteger();

        try (EmbeddedH2cServer server = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            server.setHandler(req -> {
                if ("/oauth/token".equals(req.path())) {
                    return ScriptedResponse.okJson(
                            "{\"access_token\":\"fake-oauth-ok\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
                }
                if ("/oauth/hang-body".equals(req.path())) {
                    hangingOAuthCalls.incrementAndGet();
                    return ScriptedResponse.delayedBody(
                            200, "{\"access_token\":\"late\",\"expires_in\":3600}", 2500);
                }
                if (req.path().endsWith("/messages:send")) {
                    pushCalls.incrementAndGet();
                    return ScriptedResponse.delayedBody(200, "{\"name\":\"projects/p/messages/1\"}", 2500);
                }
                return ScriptedResponse.statusJson(404, "{}");
            });

            Path sa = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-hang-push.json"),
                    "thi360-hang",
                    "hang@thi360-hang.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/token",
                    rsa);
            PushProperties pushProps = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofMillis(350),
                    PushProperties.Apns.empty(),
                    new PushProperties.Fcm(sa.toString(), server.baseUrl(), null));
            FcmPushChannel pushChannel = new FcmPushChannel(
                    pushProps,
                    new FcmAccessTokenProvider(pushProps.fcm(), pushProps.requestTimeout(), client, MAPPER, clock),
                    client,
                    MAPPER,
                    clock);
            assertThat(pushChannel.prepare()).isEqualTo(ChannelState.READY);

            PushMessage msg =
                    new PushMessage(PushTestFixtures.randomToken(), null, UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");
            long pushStart = System.nanoTime();
            PushOutcome pushOutcome = pushChannel.send(msg).join();
            long pushElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - pushStart);
            assertThat(pushOutcome).isEqualTo(PushOutcome.Retry.withoutDelay());
            assertThat(pushElapsedMs).isLessThan(1500L);
            assertThat(pushCalls.get()).isEqualTo(1);

            PushProperties oauthProps = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofMillis(350),
                    PushProperties.Apns.empty(),
                    new PushProperties.Fcm(sa.toString(), server.baseUrl(), server.baseUrl() + "/oauth/hang-body"));
            FcmPushChannel oauthChannel = new FcmPushChannel(
                    oauthProps,
                    new FcmAccessTokenProvider(oauthProps.fcm(), oauthProps.requestTimeout(), client, MAPPER, clock),
                    client,
                    MAPPER,
                    clock);
            long oauthStart = System.nanoTime();
            ChannelState state = oauthChannel.prepare();
            long oauthElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - oauthStart);
            assertThat(state).isEqualTo(ChannelState.TEMPORARILY_UNAVAILABLE);
            assertThat(oauthElapsedMs).isLessThan(1500L);
            assertThat(hangingOAuthCalls.get()).isEqualTo(1);
            assertThat(pushCalls.get()).isEqualTo(1);
        }
    }

    @Test
    void preservesRetryAfterWhenResponseBodyHangsAfterHeaders(@TempDir Path tempDir) throws Exception {
        KeyPair rsa = PushTestFixtures.generateRsaKeyPair();
        StepClock clock = new StepClock(START);
        AtomicInteger pushCalls = new AtomicInteger();

        try (EmbeddedH2cServer server = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            server.setHandler(req -> {
                if ("/oauth/token".equals(req.path())) {
                    return ScriptedResponse.okJson(
                            "{\"access_token\":\"fake-oauth-retry-hang\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
                }
                int seq = pushCalls.incrementAndGet();
                if (seq == 1) {
                    return ScriptedResponse.delayedBody(503, Map.of("Retry-After", "120"), "{}", 2500);
                }
                if (seq == 2) {
                    return ScriptedResponse.delayedBody(
                            429, Map.of("Retry-After", "Sun, 13 Dec 2026 10:04:00 GMT"), "{}", 2500);
                }
                return ScriptedResponse.delayedBody(503, "{}", 2500);
            });

            Path sa = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-retry-hang.json"),
                    "thi360-retry-hang",
                    "retry-hang@thi360-retry-hang.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/token",
                    rsa);
            PushProperties props = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofMillis(350),
                    PushProperties.Apns.empty(),
                    new PushProperties.Fcm(sa.toString(), server.baseUrl(), null));
            FcmPushChannel channel = new FcmPushChannel(
                    props,
                    new FcmAccessTokenProvider(props.fcm(), props.requestTimeout(), client, MAPPER, clock),
                    client,
                    MAPPER,
                    clock);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);

            PushMessage msg =
                    new PushMessage(PushTestFixtures.randomToken(), null, UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");

            long start503 = System.nanoTime();
            PushOutcome outcome503 = channel.send(msg).join();
            long elapsed503Ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start503);
            assertThat(outcome503).isEqualTo(PushOutcome.Retry.after(Duration.ofSeconds(120)));
            assertThat(elapsed503Ms).isLessThan(1500L);
            assertThat(pushCalls.get()).isEqualTo(1);

            long start429 = System.nanoTime();
            PushOutcome outcome429 = channel.send(msg).join();
            long elapsed429Ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start429);
            assertThat(outcome429).isEqualTo(PushOutcome.Retry.after(Duration.ofMinutes(4)));
            assertThat(elapsed429Ms).isLessThan(1500L);
            assertThat(pushCalls.get()).isEqualTo(2);

            long startNoHeader = System.nanoTime();
            PushOutcome outcomeNoHeader = channel.send(msg).join();
            long elapsedNoHeaderMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNoHeader);
            assertThat(outcomeNoHeader).isEqualTo(PushOutcome.Retry.withoutDelay());
            assertThat(elapsedNoHeaderMs).isLessThan(1500L);
            assertThat(pushCalls.get()).isEqualTo(3);
        }
    }

    @Test
    void preservesRetryAfterWhen200ResponseBodyHangsAfterHeaders(@TempDir Path tempDir) throws Exception {
        KeyPair rsa = PushTestFixtures.generateRsaKeyPair();
        StepClock clock = new StepClock(START);
        AtomicInteger pushCalls = new AtomicInteger();

        try (EmbeddedH2cServer server = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            server.setHandler(req -> {
                if ("/oauth/token".equals(req.path())) {
                    return ScriptedResponse.okJson(
                            "{\"access_token\":\"fake-oauth-200-retry-hang\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
                }
                int seq = pushCalls.incrementAndGet();
                if (seq == 1) {
                    return ScriptedResponse.delayedBody(
                            200, Map.of("Retry-After", "120"), "{\"name\":\"projects/p/messages/1\"}", 2500);
                }
                if (seq == 2) {
                    return ScriptedResponse.delayedBody(
                            200,
                            Map.of("Retry-After", "Sun, 13 Dec 2026 10:04:00 GMT"),
                            "{\"name\":\"projects/p/messages/2\"}",
                            2500);
                }
                if (seq == 3) {
                    return ScriptedResponse.delayedBody(200, "{\"name\":\"projects/p/messages/3\"}", 2500);
                }
                if (seq == 4) {
                    return ScriptedResponse.delayedBody(
                            200, Map.of("Retry-After", "not-a-date"), "{\"name\":\"projects/p/messages/4\"}", 2500);
                }
                return ScriptedResponse.statusJson(
                        200, Map.of("Retry-After", "120"), "{\"name\":\"projects/p/messages/5\"}");
            });

            Path sa = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-200-retry-hang.json"),
                    "thi360-200-retry-hang",
                    "retry200@thi360-200-retry-hang.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/token",
                    rsa);
            PushProperties props = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofMillis(350),
                    PushProperties.Apns.empty(),
                    new PushProperties.Fcm(sa.toString(), server.baseUrl(), null));
            FcmPushChannel channel = new FcmPushChannel(
                    props,
                    new FcmAccessTokenProvider(props.fcm(), props.requestTimeout(), client, MAPPER, clock),
                    client,
                    MAPPER,
                    clock);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);

            PushMessage msg =
                    new PushMessage(PushTestFixtures.randomToken(), null, UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");

            long startSeconds = System.nanoTime();
            PushOutcome outcomeSeconds = channel.send(msg).join();
            long elapsedSecondsMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startSeconds);
            assertThat(outcomeSeconds).isEqualTo(PushOutcome.Retry.after(Duration.ofSeconds(120)));
            assertThat(elapsedSecondsMs).isLessThan(1500L);
            assertThat(pushCalls.get()).isEqualTo(1);

            long startDate = System.nanoTime();
            PushOutcome outcomeDate = channel.send(msg).join();
            long elapsedDateMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startDate);
            assertThat(outcomeDate).isEqualTo(PushOutcome.Retry.after(Duration.ofMinutes(4)));
            assertThat(elapsedDateMs).isLessThan(1500L);
            assertThat(pushCalls.get()).isEqualTo(2);

            long startNoHeader = System.nanoTime();
            PushOutcome outcomeNoHeader = channel.send(msg).join();
            long elapsedNoHeaderMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNoHeader);
            assertThat(outcomeNoHeader).isEqualTo(PushOutcome.Retry.withoutDelay());
            assertThat(elapsedNoHeaderMs).isLessThan(1500L);
            assertThat(pushCalls.get()).isEqualTo(3);

            long startInvalid = System.nanoTime();
            PushOutcome outcomeInvalid = channel.send(msg).join();
            long elapsedInvalidMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startInvalid);
            assertThat(outcomeInvalid).isEqualTo(PushOutcome.Retry.withoutDelay());
            assertThat(elapsedInvalidMs).isLessThan(1500L);
            assertThat(pushCalls.get()).isEqualTo(4);

            assertThat(channel.send(msg).join()).isEqualTo(new PushOutcome.Accepted());
            assertThat(pushCalls.get()).isEqualTo(5);
        }
    }

    @Test
    void keepsUnexpiredTokenWhenOAuthRefreshFailsTemporarilyUntilRealExpiry(@TempDir Path tempDir) throws Exception {
        KeyPair rsa = PushTestFixtures.generateRsaKeyPair();
        StepClock clock = new StepClock(START);
        AtomicInteger oauthCalls = new AtomicInteger();
        AtomicInteger pushCalls = new AtomicInteger();

        try (EmbeddedH2cServer server = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            server.setHandler(req -> {
                if ("/oauth/token".equals(req.path())) {
                    int n = oauthCalls.incrementAndGet();
                    if (n == 1) {
                        return ScriptedResponse.okJson(
                                "{\"access_token\":\"fake-oauth-keep-1\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
                    }
                    if (n == 2 || n == 4 || n == 6) {
                        return ScriptedResponse.statusJson(503, "{\"error\":\"temporarily_unavailable\"}");
                    }
                    if (n == 3) {
                        return ScriptedResponse.delayedBody(
                                200, "{\"access_token\":\"late\",\"expires_in\":3600}", 2500);
                    }
                    return ScriptedResponse.okJson(
                            "{\"access_token\":\"fake-oauth-keep-2\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
                }
                int seq = pushCalls.incrementAndGet();
                if (seq == 4) {
                    return ScriptedResponse.statusJson(401, "{\"error\":{\"code\":401,\"status\":\"UNAUTHENTICATED\"}}");
                }
                return ScriptedResponse.okJson("{\"name\":\"projects/thi360-keep/messages/" + seq + "\"}");
            });

            Path sa = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("sa-keep.json"),
                    "thi360-keep",
                    "keep@thi360-keep.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/token",
                    rsa);
            PushProperties props = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofMillis(350),
                    PushProperties.Apns.empty(),
                    new PushProperties.Fcm(sa.toString(), server.baseUrl(), null));
            FcmAccessTokenProvider provider = new FcmAccessTokenProvider(
                    props.fcm(), props.requestTimeout(), client, MAPPER, clock);
            FcmPushChannel channel = new FcmPushChannel(props, provider, client, MAPPER, clock);

            PushMessage msg =
                    new PushMessage(PushTestFixtures.randomToken(), null, UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");

            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            assertThat(oauthCalls.get()).isEqualTo(1);

            clock.advanceSeconds(56 * 60);
            assertThat(channel.prepare()).isEqualTo(ChannelState.TEMPORARILY_UNAVAILABLE);
            assertThat(oauthCalls.get()).isEqualTo(2);
            assertThat(channel.send(msg).join()).isEqualTo(new PushOutcome.Accepted());

            clock.advanceSeconds(60);
            long timeoutStart = System.nanoTime();
            assertThat(channel.prepare()).isEqualTo(ChannelState.TEMPORARILY_UNAVAILABLE);
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - timeoutStart)).isLessThan(1500L);
            assertThat(oauthCalls.get()).isEqualTo(3);
            assertThat(channel.send(msg).join()).isEqualTo(new PushOutcome.Accepted());

            clock.advanceSeconds(4 * 60);
            assertThat(channel.prepare()).isEqualTo(ChannelState.TEMPORARILY_UNAVAILABLE);
            assertThat(oauthCalls.get()).isEqualTo(4);
            assertThat(channel.send(msg).join()).isEqualTo(PushOutcome.Retry.withoutDelay());
            assertThat(pushCalls.get()).isEqualTo(2);

            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            assertThat(oauthCalls.get()).isEqualTo(5);
            assertThat(channel.send(msg).join()).isEqualTo(new PushOutcome.Accepted());

            assertThat(channel.send(msg).join())
                    .isEqualTo(new PushOutcome.Failed(PushOutcome.FailureReason.CHANNEL_CONFIG));
            assertThat(channel.prepare()).isEqualTo(ChannelState.TEMPORARILY_UNAVAILABLE);
            assertThat(oauthCalls.get()).isEqualTo(6);
            assertThat(channel.send(msg).join()).isEqualTo(PushOutcome.Retry.withoutDelay());
            assertThat(pushCalls.get()).isEqualTo(4);

            List<CapturedRequest> pushReqs = server.requests().stream()
                    .filter(r -> r.path().endsWith("/messages:send"))
                    .toList();
            assertThat(pushReqs).hasSize(4);
            assertThat(pushReqs.get(0).header("authorization")).isEqualTo("Bearer fake-oauth-keep-1");
            assertThat(pushReqs.get(1).header("authorization")).isEqualTo("Bearer fake-oauth-keep-1");
            assertThat(pushReqs.get(2).header("authorization")).isEqualTo("Bearer fake-oauth-keep-2");
            assertThat(pushReqs.get(3).header("authorization")).isEqualTo("Bearer fake-oauth-keep-2");
        }
    }

    private static String verifyOAuthRequest(
            CapturedRequest req, RSAPublicKey publicKey, String expectedIssuer, String expectedAudience) {
        try {
            if (!"POST".equals(req.method())) {
                return "expected POST but got " + req.method();
            }
            String contentType = req.header("content-type");
            if (contentType == null || !contentType.startsWith("application/x-www-form-urlencoded")) {
                return "unexpected content-type: " + contentType;
            }
            Map<String, String> form = parseForm(req.body());
            if (!"urn:ietf:params:oauth:grant-type:jwt-bearer".equals(form.get("grant_type"))) {
                return "unexpected grant_type: " + form.get("grant_type");
            }
            String assertion = form.get("assertion");
            if (assertion == null || assertion.isBlank()) {
                return "missing assertion";
            }
            SignedJWT jwt = SignedJWT.parse(assertion);
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm())) {
                return "unexpected alg: " + jwt.getHeader().getAlgorithm();
            }
            if (!JOSEObjectType.JWT.equals(jwt.getHeader().getType())) {
                return "unexpected typ: " + jwt.getHeader().getType();
            }
            if (!"test-key-id-01".equals(jwt.getHeader().getKeyID())) {
                return "unexpected kid: " + jwt.getHeader().getKeyID();
            }
            if (!jwt.verify(new RSASSAVerifier(publicKey))) {
                return "RS256 signature verification failed";
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            if (!expectedIssuer.equals(claims.getIssuer()) || !expectedIssuer.equals(claims.getSubject())) {
                return "unexpected iss/sub";
            }
            if (!List.of(expectedAudience).equals(claims.getAudience())) {
                return "unexpected audience: " + claims.getAudience();
            }
            if (!"https://www.googleapis.com/auth/firebase.messaging".equals(claims.getStringClaim("scope"))) {
                return "unexpected scope: " + claims.getStringClaim("scope");
            }
            if (claims.getIssueTime() == null || claims.getExpirationTime() == null) {
                return "missing iat/exp";
            }
            long lifetimeSeconds = Duration.between(
                            claims.getIssueTime().toInstant(), claims.getExpirationTime().toInstant())
                    .toSeconds();
            if (lifetimeSeconds != 3600L) {
                return "unexpected lifetime: " + lifetimeSeconds;
            }
            return null;
        } catch (Exception ex) {
            return ex.getClass().getSimpleName() + ": " + ex.getMessage();
        }
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> map = new LinkedHashMap<>();
        if (body == null || body.isEmpty()) {
            return map;
        }
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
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
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }
}
