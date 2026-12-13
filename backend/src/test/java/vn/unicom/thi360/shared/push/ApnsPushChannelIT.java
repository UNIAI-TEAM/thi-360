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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.unicom.thi360.shared.push.PushTestFixtures.CapturedRequest;
import vn.unicom.thi360.shared.push.PushTestFixtures.EmbeddedH2cServer;
import vn.unicom.thi360.shared.push.PushTestFixtures.ScriptedResponse;
import vn.unicom.thi360.shared.push.PushTestFixtures.StepClock;

class ApnsPushChannelIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant START = Instant.parse("2026-12-13T10:00:00Z");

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

            // Production message routes strictly to production host, never sandbox; JWT cached within 50 min.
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

            // After 50 min, JWT rotates cleanly.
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
                    Duration.ofMillis(400),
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

            sandbox.setHandler(req -> ScriptedResponse.delayed(200, "{}", 1500));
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

            // RSA key instead of EC P-256 also yields CONFIG_ERROR.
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

    private static HttpClient newHttpClient() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }
}
