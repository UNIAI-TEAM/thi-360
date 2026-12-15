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
import java.security.interfaces.RSAPrivateKey;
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
        String apnsHex64TokenInReason = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
        String fcmTokenInReason = "fake_secret_token_9988776655443322";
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
                if (req.path().startsWith("/3/device/" + apnsHex64TokenInReason)) {
                    return ScriptedResponse.statusJson(400, "{\"reason\":\"" + apnsHex64TokenInReason + "\"}");
                }
                if (req.path().startsWith("/3/device/")) {
                    return ScriptedResponse.statusJson(
                            400, "{\"reason\":\"BadDeviceToken\",\"detail\":\"" + apnsToken + "\"}");
                }
                if (req.body().contains(fcmTokenInReason)) {
                    return ScriptedResponse.statusJson(
                            400,
                            "{\"error\":{\"code\":400,\"message\":\"Rejected\",\"status\":\"" + fcmTokenInReason
                                    + "\",\"details\":[{\"@type\":\"type.googleapis.com/google.firebase.fcm.v1.FcmError\",\"errorCode\":\""
                                    + fcmTokenInReason + "\"}]}}");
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

            ApnsJwtSigner apnsSigner = new ApnsJwtSigner(properties.apns(), clock);
            FcmAccessTokenProvider fcmProvider = new FcmAccessTokenProvider(
                    properties.fcm(), properties.requestTimeout(), client, MAPPER, clock);
            ApnsPushChannel apns = new ApnsPushChannel(properties, apnsSigner, client, MAPPER, clock);
            FcmPushChannel fcm = new FcmPushChannel(properties, fcmProvider, client, MAPPER, clock);

            UUID apnsNotifId = UUID.randomUUID();
            UUID apnsUnknownReasonNotifId = UUID.randomUUID();
            UUID fcmNotifId = UUID.randomUUID();
            UUID fcmUnknownReasonNotifId = UUID.randomUUID();

            PushMessage apnsMessage = new PushMessage(
                    apnsToken, "development", apnsNotifId, "ANNOUNCEMENT", sensitiveTitle, sensitiveBody);
            assertThat(apns.prepare()).isEqualTo(ChannelState.READY);
            assertThat(apns.send(apnsMessage).join()).isEqualTo(new PushOutcome.TokenInvalid());
            assertThat(apns.send(new PushMessage(
                            apnsHex64TokenInReason,
                            "development",
                            apnsUnknownReasonNotifId,
                            "ANNOUNCEMENT",
                            sensitiveTitle,
                            sensitiveBody))
                    .join())
                    .isEqualTo(new PushOutcome.Failed(PushOutcome.FailureReason.PAYLOAD_REJECTED));

            assertThat(fcm.prepare()).isEqualTo(ChannelState.READY);
            assertThat(fcm.send(new PushMessage(
                            fcmToken, null, fcmNotifId, "ANNOUNCEMENT", sensitiveTitle, sensitiveBody))
                    .join())
                    .isEqualTo(new PushOutcome.TokenInvalid());
            assertThat(fcm.send(new PushMessage(
                            fcmTokenInReason, null, fcmUnknownReasonNotifId, "ANNOUNCEMENT", sensitiveTitle, sensitiveBody))
                    .join())
                    .isEqualTo(new PushOutcome.Failed(PushOutcome.FailureReason.PAYLOAD_REJECTED));

            ApnsJwtSigner.TokenResult.Signed signed = (ApnsJwtSigner.TokenResult.Signed) apnsSigner.currentToken();
            assertThat(signed.toString()).doesNotContain(signed.jwt()).doesNotContain("eyJhbGci");

            FcmAccessTokenProvider.AccessTokenResult.Ready ready =
                    (FcmAccessTokenProvider.AccessTokenResult.Ready) fcmProvider.currentToken();
            assertThat(ready.toString()).doesNotContain(oauthAccessToken).doesNotContain("thi360-redact-proj");

            FcmAccessTokenProvider.ServiceAccount serviceAccount = new FcmAccessTokenProvider.ServiceAccount(
                    "thi360-redact-proj",
                    "redact@thi360-redact-proj.iam.gserviceaccount.com",
                    "test-key-id-01",
                    (RSAPrivateKey) rsa.getPrivate(),
                    server.baseUrl() + "/oauth/token");
            assertThat(serviceAccount.toString())
                    .doesNotContain("thi360-redact-proj")
                    .doesNotContain("redact@thi360-redact-proj.iam.gserviceaccount.com")
                    .doesNotContain("test-key-id-01")
                    .doesNotContain(((RSAPrivateKey) rsa.getPrivate()).getModulus().toString(16))
                    .doesNotContain(((RSAPrivateKey) rsa.getPrivate()).getPrivateExponent().toString(16));

            assertThat(apnsMessage.toString())
                    .doesNotContain(apnsToken)
                    .doesNotContain(sensitiveTitle)
                    .doesNotContain(sensitiveBody);
            assertThat(properties.apns().toString())
                    .doesNotContain("KEYID99999")
                    .doesNotContain("TEAMID8888")
                    .doesNotContain(apnsKeyPath.toString());
            assertThat(properties.fcm().toString()).doesNotContain(fcmSaPath.toString());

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
            assertThat(allLogs)
                    .contains("notificationId=" + apnsNotifId + " httpStatus=400 reason=BadDeviceToken")
                    .contains("notificationId=" + apnsUnknownReasonNotifId + " httpStatus=400 reason=UNKNOWN")
                    .contains("notificationId=" + fcmNotifId + " httpStatus=400 reason=INVALID_ARGUMENT")
                    .contains("notificationId=" + fcmUnknownReasonNotifId + " httpStatus=400 reason=UNKNOWN");

            String ecKeyBodyLine = ecPem.lines().skip(1).findFirst().orElseThrow();
            String rsaKeyBodyLine = rsaPem.lines().skip(1).findFirst().orElseThrow();
            List<String> forbidden = List.of(
                    apnsToken,
                    fcmToken,
                    apnsHex64TokenInReason,
                    fcmTokenInReason,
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
