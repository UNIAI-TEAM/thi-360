package vn.unicom.thi360.shared.push;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import vn.unicom.thi360.shared.push.PushTestFixtures.EmbeddedH2cServer;
import vn.unicom.thi360.shared.push.PushTestFixtures.ScriptedResponse;
import vn.unicom.thi360.shared.push.PushTestFixtures.StepClock;

class PushLogRedactionIT {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant START = Instant.parse("2026-12-13T10:00:00Z");

    @Test
    void logsNeverContainTokensJwtKeyMaterialKeyPathsOrMessageContent(@TempDir Path tempDir) throws Exception {
        KeyPair ec = PushTestFixtures.generateEcP256KeyPair();
        KeyPair rsa = PushTestFixtures.generateRsaKeyPair();
        String ecPem = PushTestFixtures.toPkcs8Pem(ec.getPrivate());
        String rsaPem = PushTestFixtures.toPkcs8Pem(rsa.getPrivate());

        Path apnsKeyPath = tempDir.resolve("secret-apns-private-key-991.p8");
        Files.writeString(apnsKeyPath, ecPem);
        Path corruptApnsPath = tempDir.resolve("corrupt-apns-key-992.p8");
        Files.writeString(corruptApnsPath, "BROKEN-SECRET-APNS-CONTENT-992");

        String apnsToken = PushTestFixtures.randomToken();
        String fcmToken = PushTestFixtures.randomToken();
        String oauthAccessToken = "secret-oauth-access-token-" + UUID.randomUUID();
        String sensitiveTitle = "Tiêu đề bí mật " + UUID.randomUUID();
        String sensitiveBody = "Nội dung bí mật " + UUID.randomUUID();
        StepClock clock = new StepClock(START);

        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger pushLogger = ctx.getLogger("vn.unicom.thi360.shared.push");
        Level previousLevel = pushLogger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.setContext(ctx);
        appender.start();
        pushLogger.setLevel(Level.TRACE);
        pushLogger.addAppender(appender);

        try (EmbeddedH2cServer server = new EmbeddedH2cServer();
                HttpClient client = HttpClient.newBuilder()
                        .version(HttpClient.Version.HTTP_2)
                        .connectTimeout(Duration.ofSeconds(2))
                        .build()) {

            Path fcmSaPath = PushTestFixtures.writeServiceAccountFile(
                    tempDir.resolve("secret-fcm-sa-993.json"),
                    "thi360-redact-proj",
                    "redact@thi360-redact-proj.iam.gserviceaccount.com",
                    server.baseUrl() + "/oauth/token",
                    rsa);
            Path badFcmSaPath = tempDir.resolve("corrupt-fcm-sa-994.json");
            Files.writeString(badFcmSaPath, "{corrupt-fcm-secret-994");

            server.setHandler(req -> {
                if ("/oauth/token".equals(req.path())) {
                    return ScriptedResponse.okJson(
                            "{\"access_token\":\"" + oauthAccessToken + "\",\"expires_in\":3600}");
                }
                if ("/oauth/401".equals(req.path())) {
                    return ScriptedResponse.statusJson(
                            401, "{\"error\":\"invalid_client\",\"detail\":\"" + oauthAccessToken + "\"}");
                }
                if (req.path().startsWith("/3/device/")) {
                    return ScriptedResponse.statusJson(
                            400, "{\"reason\":\"BadDeviceToken\",\"detail\":\"" + apnsToken + "\"}");
                }
                return ScriptedResponse.statusJson(
                        400,
                        "{\"error\":{\"code\":400,\"message\":\"Bad token " + fcmToken
                                + "\",\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.BadRequest\",\"fieldViolations\":[{\"field\":\"message.token\"}]}]}}");
            });

            PushProperties properties = new PushProperties(
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(3),
                    new PushProperties.Apns(
                            "KEYID99999",
                            "TEAMID8888",
                            apnsKeyPath.toString(),
                            "vn.unicom.thi360",
                            server.baseUrl(),
                            server.baseUrl()),
                    new PushProperties.Fcm(fcmSaPath.toString(), server.baseUrl(), null));

            ApnsPushChannel apns = new ApnsPushChannel(
                    properties, new ApnsJwtSigner(properties.apns(), clock), client, MAPPER, clock);
            FcmPushChannel fcm = new FcmPushChannel(
                    properties,
                    new FcmAccessTokenProvider(properties.fcm(), properties.requestTimeout(), client, MAPPER, clock),
                    client,
                    MAPPER,
                    clock);

            UUID apnsNotifId = UUID.randomUUID();
            UUID fcmNotifId = UUID.randomUUID();
            assertThat(apns.prepare()).isEqualTo(ChannelState.READY);
            assertThat(apns.send(new PushMessage(
                            apnsToken, "development", apnsNotifId, "ANNOUNCEMENT", sensitiveTitle, sensitiveBody))
                    .join())
                    .isEqualTo(new PushOutcome.TokenInvalid());

            assertThat(fcm.prepare()).isEqualTo(ChannelState.READY);
            assertThat(fcm.send(new PushMessage(
                            fcmToken, null, fcmNotifId, "ANNOUNCEMENT", sensitiveTitle, sensitiveBody))
                    .join())
                    .isEqualTo(new PushOutcome.TokenInvalid());

            ApnsJwtSigner badApns = new ApnsJwtSigner(
                    new PushProperties.Apns(
                            "KEYID99999",
                            "TEAMID8888",
                            corruptApnsPath.toString(),
                            "vn.unicom.thi360",
                            server.baseUrl(),
                            server.baseUrl()),
                    clock);
            assertThat(badApns.prepare()).isEqualTo(ChannelState.CONFIG_ERROR);

            FcmAccessTokenProvider badFcm = new FcmAccessTokenProvider(
                    new PushProperties.Fcm(badFcmSaPath.toString(), server.baseUrl(), null),
                    Duration.ofSeconds(2),
                    client,
                    MAPPER,
                    clock);
            assertThat(badFcm.prepare()).isEqualTo(ChannelState.CONFIG_ERROR);

            FcmAccessTokenProvider rejectedOAuth = new FcmAccessTokenProvider(
                    new PushProperties.Fcm(fcmSaPath.toString(), server.baseUrl(), server.baseUrl() + "/oauth/401"),
                    Duration.ofSeconds(2),
                    client,
                    MAPPER,
                    clock);
            assertThat(rejectedOAuth.prepare()).isEqualTo(ChannelState.CONFIG_ERROR);

            String allLogs = collectLogs(appender);
            assertThat(allLogs).contains(apnsNotifId.toString()).contains("BadDeviceToken");
            assertThat(allLogs).contains(fcmNotifId.toString()).contains("INVALID_ARGUMENT");

            String ecKeyBodyLine = ecPem.lines().skip(1).findFirst().orElseThrow();
            String rsaKeyBodyLine = rsaPem.lines().skip(1).findFirst().orElseThrow();
            List<String> forbidden = List.of(
                    apnsToken,
                    fcmToken,
                    oauthAccessToken,
                    sensitiveTitle,
                    sensitiveBody,
                    ecKeyBodyLine,
                    rsaKeyBodyLine,
                    apnsKeyPath.toString(),
                    "secret-apns-private-key-991.p8",
                    corruptApnsPath.toString(),
                    "corrupt-apns-key-992.p8",
                    "BROKEN-SECRET-APNS-CONTENT-992",
                    fcmSaPath.toString(),
                    "secret-fcm-sa-993.json",
                    badFcmSaPath.toString(),
                    "corrupt-fcm-sa-994.json",
                    "corrupt-fcm-secret-994",
                    "eyJhbGci");
            for (String secret : forbidden) {
                assertThat(allLogs)
                        .as("push logs must never leak %s", secret.length() > 20 ? secret.substring(0, 20) + "..." : secret)
                        .doesNotContain(secret);
            }
        } finally {
            pushLogger.detachAppender(appender);
            pushLogger.setLevel(previousLevel);
            appender.stop();
        }
    }

    private static String collectLogs(ListAppender<ILoggingEvent> appender) {
        StringBuilder sb = new StringBuilder();
        for (ILoggingEvent event : List.copyOf(appender.list)) {
            sb.append(event.getFormattedMessage()).append('\n');
            if (event.getThrowableProxy() != null) {
                sb.append(event.getThrowableProxy().getMessage()).append('\n');
            }
        }
        return sb.toString();
    }
}
