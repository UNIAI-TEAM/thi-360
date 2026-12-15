package vn.unicom.thi360.shared.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.unicom.thi360.shared.push.PushTestFixtures.CapturedRequest;
import vn.unicom.thi360.shared.push.PushTestFixtures.EmbeddedH2cServer;
import vn.unicom.thi360.shared.push.PushTestFixtures.ScriptedResponse;
import vn.unicom.thi360.shared.push.PushTestFixtures.StepClock;

class ApnsPushChannelIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant START = Instant.parse("2026-12-13T10:00:00Z");
    private static final Duration HANG_REQUEST_TIMEOUT = Duration.ofMillis(1000);
    private static final long HANG_BODY_DELAY_MS = 4000L;
    private static final long HANG_MAX_ELAPSED_MS = 2800L;

    @Test
    void sendsOverHttp2WithWireHeadersValidEs256JwtUtf8PayloadAndRoutesByEnvironment(@TempDir Path tempDir)
            throws Exception {
        KeyPair keyPair = PushTestFixtures.generateEcP256KeyPair();
        Path p8 = PushTestFixtures.writeEcP256KeyFile(tempDir.resolve("apns-test.p8"), keyPair);
        StepClock clock = new StepClock(START);

        try (EmbeddedH2cServer sandbox = new EmbeddedH2cServer();
                EmbeddedH2cServer production = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {

            PushProperties properties = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(5),
                    new PushProperties.Apns(
                            "KEYID12345",
                            "TEAMID6789",
                            p8.toString(),
                            "vn.unicom.thi360",
                            sandbox.baseUrl(),
                            production.baseUrl()),
                    PushProperties.Fcm.empty());

            ApnsJwtSigner signer = new ApnsJwtSigner(properties.apns(), clock);
            ApnsPushChannel channel = new ApnsPushChannel(properties, signer, client, MAPPER, clock);

            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);

            UUID devNotifId = UUID.randomUUID();
            String devToken = PushTestFixtures.randomToken();
            PushOutcome devOutcome = channel.send(new PushMessage(
                            devToken,
                            "development",
                            devNotifId,
                            "ESSAY_GRADED",
                            "Đã có điểm bài tự luận 🎉",
                            "Đề thi thử ĐGNL — Toán & Ngữ văn 🏆"))
                    .join();
            assertThat(devOutcome).isEqualTo(new PushOutcome.Accepted());

            assertThat(sandbox.requests()).hasSize(1);
            assertThat(production.requests()).isEmpty();
            CapturedRequest devReq = sandbox.requests().getFirst();
            assertThat(devReq.protocol()).isEqualTo("HTTP/2.0");
            assertThat(devReq.method()).isEqualTo("POST");
            assertThat(devReq.path()).isEqualTo("/3/device/" + devToken);
            assertThat(devReq.header("apns-push-type")).isEqualTo("alert");
            assertThat(devReq.header("apns-topic")).isEqualTo("vn.unicom.thi360");
            assertThat(devReq.header("apns-priority")).isEqualTo("10");
            assertThat(devReq.header("apns-collapse-id")).isEqualTo(devNotifId.toString());
            assertThat(devReq.header("apns-expiration")).isNull();

            String authHeader = devReq.header("authorization");
            assertThat(authHeader).isNotNull().startsWithIgnoringCase("bearer ");
            String jwt1 = authHeader.substring("bearer ".length());
            SignedJWT parsed = SignedJWT.parse(jwt1);
            assertThat(parsed.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.ES256);
            assertThat(parsed.getHeader().getKeyID()).isEqualTo("KEYID12345");
            assertThat(parsed.getJWTClaimsSet().getIssuer()).isEqualTo("TEAMID6789");
            assertThat(parsed.getJWTClaimsSet().getIssueTime().toInstant()).isEqualTo(START);
            assertThat(parsed.verify(new ECDSAVerifier((ECPublicKey) keyPair.getPublic()))).isTrue();

            JsonNode body = MAPPER.readTree(devReq.body());
            assertThat(body.fieldNames()).toIterable().containsExactlyInAnyOrder("aps", "notificationId", "kind");
            assertThat(body.path("notificationId").asText()).isEqualTo(devNotifId.toString());
            assertThat(body.path("kind").asText()).isEqualTo("ESSAY_GRADED");
            assertThat(body.path("aps").path("sound").asText()).isEqualTo("default");
            assertThat(body.path("aps").path("alert").path("title").asText()).isEqualTo("Đã có điểm bài tự luận 🎉");
            assertThat(body.path("aps").path("alert").path("body").asText())
                    .isEqualTo("Đề thi thử ĐGNL — Toán & Ngữ văn 🏆");

            clock.advanceSeconds(49 * 60);
            UUID prodNotifId = UUID.randomUUID();
            String prodToken = PushTestFixtures.randomToken();
            PushOutcome prodOutcome = channel.send(new PushMessage(
                            prodToken, "production", prodNotifId, "ANNOUNCEMENT", "Thông báo", "Nội dung"))
                    .join();
            assertThat(prodOutcome).isEqualTo(new PushOutcome.Accepted());
            assertThat(sandbox.requests()).hasSize(1);
            assertThat(production.requests()).hasSize(1);
            CapturedRequest prodReq = production.requests().getFirst();
            assertThat(prodReq.protocol()).isEqualTo("HTTP/2.0");
            assertThat(prodReq.path()).isEqualTo("/3/device/" + prodToken);
            assertThat(prodReq.header("authorization")).isEqualTo(authHeader);

            clock.advanceSeconds(2 * 60);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            channel.send(new PushMessage(
                            prodToken, "production", UUID.randomUUID(), "ANNOUNCEMENT", "Tin mới", "Nội dung"))
                    .join();
            String jwt2 = production.requests().get(1).header("authorization").substring("bearer ".length());
            assertThat(jwt2).isNotEqualTo(jwt1);
            assertThat(SignedJWT.parse(jwt2).verify(new ECDSAVerifier((ECPublicKey) keyPair.getPublic()))).isTrue();
        }
    }

    @Test
    void sends4096CharTokenIntactOverHttp2(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = PushTestFixtures.generateEcP256KeyPair();
        Path p8 = PushTestFixtures.writeEcP256KeyFile(tempDir.resolve("apns-4096.p8"), keyPair);
        StepClock clock = new StepClock(START);
        String prefix = "test-token-";
        String longToken = prefix + "a".repeat(4096 - prefix.length());
        assertThat(longToken).hasSize(4096);

        try (EmbeddedH2cServer sandbox = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            PushProperties properties = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(5),
                    new PushProperties.Apns(
                            "KEYID12345",
                            "TEAMID6789",
                            p8.toString(),
                            "vn.unicom.thi360",
                            sandbox.baseUrl(),
                            sandbox.baseUrl()),
                    PushProperties.Fcm.empty());

            ApnsPushChannel channel =
                    new ApnsPushChannel(properties, new ApnsJwtSigner(properties.apns(), clock), client, MAPPER, clock);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);

            PushOutcome outcome = channel.send(new PushMessage(
                            longToken, "development", UUID.randomUUID(), "ANNOUNCEMENT", "Tiêu đề", "Nội dung"))
                    .join();
            assertThat(outcome).isEqualTo(new PushOutcome.Accepted());
            assertThat(sandbox.requests()).hasSize(1);
            assertThat(sandbox.requests().getFirst().path()).isEqualTo("/3/device/" + longToken);
        }
    }

    @Test
    void parsesRetryAfterSecondsHttpDateAndReturnsRetryOnIoTimeout(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = PushTestFixtures.generateEcP256KeyPair();
        Path p8 = PushTestFixtures.writeEcP256KeyFile(tempDir.resolve("apns-retry.p8"), keyPair);
        StepClock clock = new StepClock(START);

        try (EmbeddedH2cServer sandbox = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            PushProperties properties = new PushProperties(
                    Duration.ofSeconds(2),
                    HANG_REQUEST_TIMEOUT,
                    new PushProperties.Apns(
                            "KEYID12345",
                            "TEAMID6789",
                            p8.toString(),
                            "vn.unicom.thi360",
                            sandbox.baseUrl(),
                            sandbox.baseUrl()),
                    PushProperties.Fcm.empty());

            ApnsPushChannel channel =
                    new ApnsPushChannel(properties, new ApnsJwtSigner(properties.apns(), clock), client, MAPPER, clock);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);

            PushMessage msg = new PushMessage(
                    PushTestFixtures.randomToken(), "development", UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");

            sandbox.setHandler(req -> ScriptedResponse.statusJson(
                    503, Map.of("Retry-After", "120"), "{\"reason\":\"ServiceUnavailable\"}"));
            assertThat(channel.send(msg).join()).isEqualTo(PushOutcome.Retry.after(Duration.ofSeconds(120)));

            sandbox.setHandler(req -> ScriptedResponse.statusJson(
                    429, Map.of("Retry-After", "Sun, 13 Dec 2026 10:03:00 GMT"), "{\"reason\":\"TooManyRequests\"}"));
            assertThat(channel.send(msg).join()).isEqualTo(PushOutcome.Retry.after(Duration.ofMinutes(3)));

            sandbox.setHandler(req -> ScriptedResponse.delayed(200, "{}", HANG_BODY_DELAY_MS));
            assertThat(channel.send(msg).join()).isEqualTo(PushOutcome.Retry.withoutDelay());
        }
    }

    @Test
    void prepareReportsNotConfiguredAndConfigErrorWithoutCallingPushEndpoint(@TempDir Path tempDir) throws Exception {
        StepClock clock = new StepClock(START);
        try (EmbeddedH2cServer sandbox = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {

            PushProperties missing = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(2),
                    new PushProperties.Apns(
                            "KEYID12345",
                            "TEAMID6789",
                            tempDir.resolve("missing.p8").toString(),
                            "vn.unicom.thi360",
                            sandbox.baseUrl(),
                            sandbox.baseUrl()),
                    PushProperties.Fcm.empty());
            ApnsPushChannel missingChannel =
                    new ApnsPushChannel(missing, new ApnsJwtSigner(missing.apns(), clock), client, MAPPER, clock);
            assertThat(missingChannel.prepare()).isEqualTo(ChannelState.NOT_CONFIGURED);

            Path corruptKey = tempDir.resolve("corrupt.p8");
            Files.writeString(corruptKey, "not-a-valid-pem-key");
            PushProperties corrupt = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(2),
                    new PushProperties.Apns(
                            "KEYID12345",
                            "TEAMID6789",
                            corruptKey.toString(),
                            "vn.unicom.thi360",
                            sandbox.baseUrl(),
                            sandbox.baseUrl()),
                    PushProperties.Fcm.empty());
            ApnsPushChannel corruptChannel =
                    new ApnsPushChannel(corrupt, new ApnsJwtSigner(corrupt.apns(), clock), client, MAPPER, clock);
            assertThat(corruptChannel.prepare()).isEqualTo(ChannelState.CONFIG_ERROR);

            Path wrongAlg = tempDir.resolve("rsa-instead-of-ec.p8");
            Files.writeString(wrongAlg, PushTestFixtures.toPkcs8Pem(PushTestFixtures.generateRsaKeyPair().getPrivate()));
            PushProperties wrongProps = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(2),
                    new PushProperties.Apns(
                            "KEYID12345",
                            "TEAMID6789",
                            wrongAlg.toString(),
                            "vn.unicom.thi360",
                            sandbox.baseUrl(),
                            sandbox.baseUrl()),
                    PushProperties.Fcm.empty());
            ApnsPushChannel wrongChannel =
                    new ApnsPushChannel(wrongProps, new ApnsJwtSigner(wrongProps.apns(), clock), client, MAPPER, clock);
            assertThat(wrongChannel.prepare()).isEqualTo(ChannelState.CONFIG_ERROR);

            assertThat(sandbox.requests()).isEmpty();
        }
    }

    @Test
    void sendNeverSignsSynchronouslyAndLate403RefreshesOnlyMatchingGeneration(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = PushTestFixtures.generateEcP256KeyPair();
        Path p8 = PushTestFixtures.writeEcP256KeyFile(tempDir.resolve("apns-gen.p8"), keyPair);
        StepClock clock = new StepClock(START);
        CountDownLatch slowRequestArrived = new CountDownLatch(1);
        CountDownLatch releaseSlow403 = new CountDownLatch(1);
        AtomicInteger callSeq = new AtomicInteger();

        try (EmbeddedH2cServer sandbox = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            sandbox.setHandler(req -> {
                int n = callSeq.incrementAndGet();
                if (n == 1) {
                    slowRequestArrived.countDown();
                    try {
                        releaseSlow403.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    return ScriptedResponse.statusJson(403, "{\"reason\":\"ExpiredProviderToken\"}");
                }
                if (n == 2) {
                    return ScriptedResponse.statusJson(403, "{\"reason\":\"ExpiredProviderToken\"}");
                }
                if (n == 5) {
                    return ScriptedResponse.statusJson(403, "{\"reason\":\"ExpiredProviderToken\"}");
                }
                return ScriptedResponse.okJson("{}");
            });

            PushProperties properties = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(5),
                    new PushProperties.Apns(
                            "KEYID12345",
                            "TEAMID6789",
                            p8.toString(),
                            "vn.unicom.thi360",
                            sandbox.baseUrl(),
                            sandbox.baseUrl()),
                    PushProperties.Fcm.empty());

            ApnsJwtSigner signer = new ApnsJwtSigner(properties.apns(), clock);
            ApnsPushChannel channel = new ApnsPushChannel(properties, signer, client, MAPPER, clock);

            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            ApnsJwtSigner.TokenResult.Signed gen1 = (ApnsJwtSigner.TokenResult.Signed) signer.currentToken();
            assertThat(gen1.generation()).isEqualTo(1L);

            clock.advanceSeconds(51 * 60);

            PushMessage msg = new PushMessage(
                    PushTestFixtures.randomToken(), "development", UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");
            CompletableFuture<PushOutcome> late403Future = channel.send(msg);
            assertThat(slowRequestArrived.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(channel.send(msg).join())
                    .isEqualTo(new PushOutcome.Failed(PushOutcome.FailureReason.CHANNEL_CONFIG));
            assertThat(channel.send(msg).join()).isEqualTo(new PushOutcome.Accepted());
            assertThat(((ApnsJwtSigner.TokenResult.Signed) signer.currentToken()).generation()).isEqualTo(1L);

            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            ApnsJwtSigner.TokenResult.Signed gen2 = (ApnsJwtSigner.TokenResult.Signed) signer.currentToken();
            assertThat(gen2.generation()).isEqualTo(2L);
            assertThat(gen2.jwt()).isNotEqualTo(gen1.jwt());

            releaseSlow403.countDown();
            assertThat(late403Future.join())
                    .isEqualTo(new PushOutcome.Failed(PushOutcome.FailureReason.CHANNEL_CONFIG));

            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            assertThat(((ApnsJwtSigner.TokenResult.Signed) signer.currentToken()).generation()).isEqualTo(2L);
            assertThat(channel.send(msg).join()).isEqualTo(new PushOutcome.Accepted());

            assertThat(channel.send(msg).join())
                    .isEqualTo(new PushOutcome.Failed(PushOutcome.FailureReason.CHANNEL_CONFIG));
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);
            ApnsJwtSigner.TokenResult.Signed gen3 = (ApnsJwtSigner.TokenResult.Signed) signer.currentToken();
            assertThat(gen3.generation()).isEqualTo(3L);
            assertThat(gen3.jwt()).isNotEqualTo(gen2.jwt());

            var reqs = sandbox.requests();
            assertThat(reqs).hasSize(5);
            assertThat(reqs.get(0).header("authorization")).isEqualTo("bearer " + gen1.jwt());
            assertThat(reqs.get(1).header("authorization")).isEqualTo("bearer " + gen1.jwt());
            assertThat(reqs.get(2).header("authorization")).isEqualTo("bearer " + gen1.jwt());
            assertThat(reqs.get(3).header("authorization")).isEqualTo("bearer " + gen2.jwt());
            assertThat(reqs.get(4).header("authorization")).isEqualTo("bearer " + gen2.jwt());
        }
    }

    @Test
    void returnsRetryWithinTimeoutWhenResponseBodyHangsAfterHeaders(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = PushTestFixtures.generateEcP256KeyPair();
        Path p8 = PushTestFixtures.writeEcP256KeyFile(tempDir.resolve("apns-body-hang.p8"), keyPair);
        StepClock clock = new StepClock(START);

        try (EmbeddedH2cServer sandbox = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            sandbox.setHandler(req -> ScriptedResponse.delayedBody(200, "{\"ok\":true}", HANG_BODY_DELAY_MS));

            PushProperties properties = new PushProperties(
                    Duration.ofSeconds(2),
                    HANG_REQUEST_TIMEOUT,
                    new PushProperties.Apns(
                            "KEYID12345",
                            "TEAMID6789",
                            p8.toString(),
                            "vn.unicom.thi360",
                            sandbox.baseUrl(),
                            sandbox.baseUrl()),
                    PushProperties.Fcm.empty());

            ApnsPushChannel channel =
                    new ApnsPushChannel(properties, new ApnsJwtSigner(properties.apns(), clock), client, MAPPER, clock);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);

            PushMessage msg = new PushMessage(
                    PushTestFixtures.randomToken(), "development", UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");
            long startNanos = System.nanoTime();
            PushOutcome outcome = channel.send(msg).join();
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

            assertThat(outcome).isEqualTo(PushOutcome.Retry.withoutDelay());
            assertThat(elapsedMillis).isLessThan(HANG_MAX_ELAPSED_MS);
            assertThat(sandbox.requests()).hasSize(1);
        }
    }

    @Test
    void preservesRetryAfterWhenResponseBodyHangsAfterHeaders(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = PushTestFixtures.generateEcP256KeyPair();
        Path p8 = PushTestFixtures.writeEcP256KeyFile(tempDir.resolve("apns-retry-hang.p8"), keyPair);
        StepClock clock = new StepClock(START);

        try (EmbeddedH2cServer sandbox = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            PushProperties properties = new PushProperties(
                    Duration.ofSeconds(2),
                    HANG_REQUEST_TIMEOUT,
                    new PushProperties.Apns(
                            "KEYID12345",
                            "TEAMID6789",
                            p8.toString(),
                            "vn.unicom.thi360",
                            sandbox.baseUrl(),
                            sandbox.baseUrl()),
                    PushProperties.Fcm.empty());

            ApnsPushChannel channel =
                    new ApnsPushChannel(properties, new ApnsJwtSigner(properties.apns(), clock), client, MAPPER, clock);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);

            PushMessage msg = new PushMessage(
                    PushTestFixtures.randomToken(), "development", UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");

            sandbox.setHandler(
                    req -> ScriptedResponse.delayedBody(503, Map.of("Retry-After", "120"), "{}", HANG_BODY_DELAY_MS));
            long start503 = System.nanoTime();
            PushOutcome outcome503 = channel.send(msg).join();
            long elapsed503Ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start503);
            assertThat(outcome503).isEqualTo(PushOutcome.Retry.after(Duration.ofSeconds(120)));
            assertThat(elapsed503Ms).isLessThan(HANG_MAX_ELAPSED_MS);
            assertThat(sandbox.requests()).hasSize(1);

            sandbox.setHandler(req -> ScriptedResponse.delayedBody(
                    429, Map.of("Retry-After", "Sun, 13 Dec 2026 10:03:00 GMT"), "{}", HANG_BODY_DELAY_MS));
            long start429 = System.nanoTime();
            PushOutcome outcome429 = channel.send(msg).join();
            long elapsed429Ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start429);
            assertThat(outcome429).isEqualTo(PushOutcome.Retry.after(Duration.ofMinutes(3)));
            assertThat(elapsed429Ms).isLessThan(HANG_MAX_ELAPSED_MS);
            assertThat(sandbox.requests()).hasSize(2);

            sandbox.setHandler(req -> ScriptedResponse.delayedBody(503, "{}", HANG_BODY_DELAY_MS));
            long startNoHeader = System.nanoTime();
            PushOutcome outcomeNoHeader = channel.send(msg).join();
            long elapsedNoHeaderMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNoHeader);
            assertThat(outcomeNoHeader).isEqualTo(PushOutcome.Retry.withoutDelay());
            assertThat(elapsedNoHeaderMs).isLessThan(HANG_MAX_ELAPSED_MS);
            assertThat(sandbox.requests()).hasSize(3);
        }
    }

    @Test
    void preservesRetryAfterWhen200ResponseBodyHangsAfterHeaders(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = PushTestFixtures.generateEcP256KeyPair();
        Path p8 = PushTestFixtures.writeEcP256KeyFile(tempDir.resolve("apns-200-retry-hang.p8"), keyPair);
        StepClock clock = new StepClock(START);

        try (EmbeddedH2cServer sandbox = new EmbeddedH2cServer();
                HttpClient client = newHttpClient()) {
            PushProperties properties = new PushProperties(
                    Duration.ofSeconds(2),
                    HANG_REQUEST_TIMEOUT,
                    new PushProperties.Apns(
                            "KEYID12345",
                            "TEAMID6789",
                            p8.toString(),
                            "vn.unicom.thi360",
                            sandbox.baseUrl(),
                            sandbox.baseUrl()),
                    PushProperties.Fcm.empty());

            ApnsPushChannel channel =
                    new ApnsPushChannel(properties, new ApnsJwtSigner(properties.apns(), clock), client, MAPPER, clock);
            assertThat(channel.prepare()).isEqualTo(ChannelState.READY);

            PushMessage msg = new PushMessage(
                    PushTestFixtures.randomToken(), "development", UUID.randomUUID(), "ANNOUNCEMENT", "T", "B");

            sandbox.setHandler(req -> ScriptedResponse.delayedBody(
                    200, Map.of("Retry-After", "120"), "{\"ok\":true}", HANG_BODY_DELAY_MS));
            long startSeconds = System.nanoTime();
            PushOutcome outcomeSeconds = channel.send(msg).join();
            long elapsedSecondsMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startSeconds);
            assertThat(outcomeSeconds).isEqualTo(PushOutcome.Retry.after(Duration.ofSeconds(120)));
            assertThat(elapsedSecondsMs).isLessThan(HANG_MAX_ELAPSED_MS);
            assertThat(sandbox.requests()).hasSize(1);

            sandbox.setHandler(req -> ScriptedResponse.delayedBody(
                    200, Map.of("Retry-After", "Sun, 13 Dec 2026 10:03:00 GMT"), "{\"ok\":true}", HANG_BODY_DELAY_MS));
            long startDate = System.nanoTime();
            PushOutcome outcomeDate = channel.send(msg).join();
            long elapsedDateMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startDate);
            assertThat(outcomeDate).isEqualTo(PushOutcome.Retry.after(Duration.ofMinutes(3)));
            assertThat(elapsedDateMs).isLessThan(HANG_MAX_ELAPSED_MS);
            assertThat(sandbox.requests()).hasSize(2);

            sandbox.setHandler(req -> ScriptedResponse.delayedBody(200, "{\"ok\":true}", HANG_BODY_DELAY_MS));
            long startNoHeader = System.nanoTime();
            PushOutcome outcomeNoHeader = channel.send(msg).join();
            long elapsedNoHeaderMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNoHeader);
            assertThat(outcomeNoHeader).isEqualTo(PushOutcome.Retry.withoutDelay());
            assertThat(elapsedNoHeaderMs).isLessThan(HANG_MAX_ELAPSED_MS);
            assertThat(sandbox.requests()).hasSize(3);

            sandbox.setHandler(req -> ScriptedResponse.delayedBody(
                    200, Map.of("Retry-After", "not-a-date"), "{\"ok\":true}", HANG_BODY_DELAY_MS));
            long startInvalid = System.nanoTime();
            PushOutcome outcomeInvalid = channel.send(msg).join();
            long elapsedInvalidMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startInvalid);
            assertThat(outcomeInvalid).isEqualTo(PushOutcome.Retry.withoutDelay());
            assertThat(elapsedInvalidMs).isLessThan(HANG_MAX_ELAPSED_MS);
            assertThat(sandbox.requests()).hasSize(4);

            sandbox.setHandler(req -> ScriptedResponse.statusJson(200, Map.of("Retry-After", "120"), "{\"ok\":true}"));
            assertThat(channel.send(msg).join()).isEqualTo(new PushOutcome.Accepted());
            assertThat(sandbox.requests()).hasSize(5);
        }
    }

    private static HttpClient newHttpClient() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }
}
