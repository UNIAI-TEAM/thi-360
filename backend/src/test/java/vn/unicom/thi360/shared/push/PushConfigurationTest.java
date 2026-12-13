package vn.unicom.thi360.shared.push;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class PushConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PushConfiguration.class)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void missingVariablesStartsCleanlyWithSingleStartupWarningAndNotConfiguredChannels() {
        ListAppender<ILoggingEvent> appender = attachAppender();
        try {
            runner.run(context -> {
                assertThat(context).hasNotFailed();
                PushProperties props = context.getBean(PushProperties.class);
                assertThat(props.apns().topic()).isEqualTo("vn.unicom.thi360");
                assertThat(props.apns().sandboxBaseUrl()).isEqualTo("https://api.sandbox.push.apple.com");
                assertThat(props.apns().productionBaseUrl()).isEqualTo("https://api.push.apple.com");
                assertThat(props.fcm().baseUrl()).isEqualTo("https://fcm.googleapis.com");
                assertThat(props.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
                assertThat(props.requestTimeout()).isEqualTo(Duration.ofSeconds(10));
                assertThat(context.getBean("pushHttpClient", HttpClient.class).followRedirects())
                        .isEqualTo(HttpClient.Redirect.NEVER);

                ApnsPushChannel apns = context.getBean(ApnsPushChannel.class);
                FcmPushChannel fcm = context.getBean(FcmPushChannel.class);
                assertThat(apns.platform()).isEqualTo(PushChannel.Platform.IOS);
                assertThat(fcm.platform()).isEqualTo(PushChannel.Platform.ANDROID);
                assertThat(apns.prepare()).isEqualTo(ChannelState.NOT_CONFIGURED);
                assertThat(fcm.prepare()).isEqualTo(ChannelState.NOT_CONFIGURED);
            });

            List<ILoggingEvent> warnings = appender.list.stream()
                    .filter(event -> event.getLevel() == Level.WARN)
                    .toList();
            assertThat(warnings).hasSize(1);
            assertThat(warnings.getFirst().getFormattedMessage()).contains("IOS").contains("ANDROID");
        } finally {
            detachAppender(appender);
        }
    }

    @Test
    void missingFilesLogSingleWarningWithoutLeakingFilePaths(@TempDir Path tempDir) {
        Path missingApns = tempDir.resolve("secret-apns-key.p8");
        Path missingFcm = tempDir.resolve("secret-fcm-sa.json");
        ListAppender<ILoggingEvent> appender = attachAppender();
        try {
            runner.withPropertyValues(
                            "thi360.push.apns.key-id=KEY1234567",
                            "thi360.push.apns.team-id=TEAM123456",
                            "thi360.push.apns.key-path=" + missingApns,
                            "thi360.push.fcm.service-account-path=" + missingFcm)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        assertThat(context.getBean(ApnsPushChannel.class).prepare())
                                .isEqualTo(ChannelState.NOT_CONFIGURED);
                        assertThat(context.getBean(FcmPushChannel.class).prepare())
                                .isEqualTo(ChannelState.NOT_CONFIGURED);
                    });

            List<ILoggingEvent> warnings = appender.list.stream()
                    .filter(event -> event.getLevel() == Level.WARN)
                    .toList();
            assertThat(warnings).hasSize(1);
            String joined = warnings.getFirst().getFormattedMessage();
            assertThat(joined)
                    .doesNotContain(missingApns.toString())
                    .doesNotContain("secret-apns-key.p8")
                    .doesNotContain(missingFcm.toString())
                    .doesNotContain("secret-fcm-sa.json")
                    .doesNotContain("KEY1234567")
                    .doesNotContain("TEAM123456");
        } finally {
            detachAppender(appender);
        }
    }

    @Test
    void configuredChannelsEmitNoStartupWarning(@TempDir Path tempDir) throws Exception {
        Path p8 = PushTestFixtures.writeEcP256KeyFile(tempDir.resolve("apns.p8"), PushTestFixtures.generateEcP256KeyPair());
        Path sa = PushTestFixtures.writeServiceAccountFile(
                tempDir.resolve("fcm.json"),
                "thi360-test-project",
                "fcm-test@thi360-test-project.iam.gserviceaccount.com",
                "http://127.0.0.1:1/token",
                PushTestFixtures.generateRsaKeyPair());

        ListAppender<ILoggingEvent> appender = attachAppender();
        try {
            runner.withPropertyValues(
                            "thi360.push.apns.key-id=KEY1234567",
                            "thi360.push.apns.team-id=TEAM123456",
                            "thi360.push.apns.key-path=" + p8,
                            "thi360.push.fcm.service-account-path=" + sa)
                    .run(context -> assertThat(context).hasNotFailed());

            List<ILoggingEvent> warnings = appender.list.stream()
                    .filter(event -> event.getLevel() == Level.WARN)
                    .toList();
            assertThat(warnings).isEmpty();
        } finally {
            detachAppender(appender);
        }
    }

    @Test
    void blankTopicFallsBackToDefaultAndBaseUrlsCanBeOverridden() {
        runner.withPropertyValues(
                        "thi360.push.apns.topic=   ",
                        "thi360.push.apns.sandbox-base-url=http://127.0.0.1:18081/",
                        "thi360.push.apns.production-base-url=http://127.0.0.1:18082/",
                        "thi360.push.fcm.base-url=http://127.0.0.1:18083/",
                        "thi360.push.request-timeout=PT2S")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    PushProperties props = context.getBean(PushProperties.class);
                    assertThat(props.apns().topic()).isEqualTo("vn.unicom.thi360");
                    assertThat(props.apns().sandboxBaseUrl()).isEqualTo("http://127.0.0.1:18081");
                    assertThat(props.apns().productionBaseUrl()).isEqualTo("http://127.0.0.1:18082");
                    assertThat(props.fcm().baseUrl()).isEqualTo("http://127.0.0.1:18083");
                    assertThat(props.requestTimeout()).isEqualTo(Duration.ofSeconds(2));
                });
    }

    @Test
    void nonPositiveTimeoutFailsStartup() {
        runner.withPropertyValues("thi360.push.request-timeout=PT0S")
                .run(context -> assertThat(context).hasFailed());
    }

    private static ListAppender<ILoggingEvent> attachAppender() {
        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger logger = ctx.getLogger("vn.unicom.thi360.shared.push");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.setContext(ctx);
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private static void detachAppender(ListAppender<ILoggingEvent> appender) {
        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        ctx.getLogger("vn.unicom.thi360.shared.push").detachAppender(appender);
        appender.stop();
    }
}
