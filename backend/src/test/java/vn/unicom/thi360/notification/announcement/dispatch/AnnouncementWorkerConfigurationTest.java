package vn.unicom.thi360.notification.announcement.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.yaml.snakeyaml.Yaml;
import vn.unicom.thi360.notification.announcement.domain.Announcement;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.notification.announcement.domain.Audience;
import vn.unicom.thi360.notification.announcement.domain.Timing;

class AnnouncementWorkerConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AnnouncementWorkerProperties.class)
    static class WorkerPropertiesConfig {}

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(WorkerPropertiesConfig.class);

    @Test
    @SuppressWarnings("unchecked")
    void applicationYamlAndTestYamlConfigureAnnouncementWorkerWithoutNewEnvVars() throws Exception {
        String raw = new ClassPathResource("application.yml").getContentAsString(StandardCharsets.UTF_8);
        assertThat(raw).doesNotContain("THI360_ANNOUNCEMENT_");

        Map<String, Object> root = null;
        for (Object doc : new Yaml().loadAll(raw)) {
            if (doc instanceof Map<?, ?> map && map.containsKey("thi360")) {
                root = (Map<String, Object>) map;
                break;
            }
        }
        assertThat(root).isNotNull();
        Map<String, Object> thi360 = (Map<String, Object>) root.get("thi360");
        Map<String, Object> announcement = (Map<String, Object>) thi360.get("announcement");

        assertThat(announcement).containsOnlyKeys("scheduling-enabled", "poll-delay");
        assertThat(announcement.get("scheduling-enabled")).isEqualTo(Boolean.TRUE);
        assertThat(announcement.get("poll-delay")).isEqualTo("PT5S");

        String testRaw = new ClassPathResource("application-test.yml").getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> testRoot = new Yaml().load(testRaw);
        Map<String, Object> testThi360 = (Map<String, Object>) testRoot.get("thi360");
        Map<String, Object> testAnnouncement = (Map<String, Object>) testThi360.get("announcement");
        assertThat(testAnnouncement).containsEntry("scheduling-enabled", Boolean.FALSE);
    }

    @Test
    void propertiesRecordExposesOnlySchedulingEnabledAndPollDelayAndRejectsInvalidValues() {
        assertThat(AnnouncementWorkerProperties.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactlyInAnyOrder("schedulingEnabled", "pollDelay");

        runner.run(context -> {
            assertThat(context).hasNotFailed();
            AnnouncementWorkerProperties props = context.getBean(AnnouncementWorkerProperties.class);
            assertThat(props.schedulingEnabled()).isTrue();
            assertThat(props.pollDelay()).isEqualTo(Duration.ofSeconds(5));
        });

        runner.withPropertyValues(
                        "thi360.announcement.scheduling-enabled=false",
                        "thi360.announcement.poll-delay=PT1S")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AnnouncementWorkerProperties props = context.getBean(AnnouncementWorkerProperties.class);
                    assertThat(props.schedulingEnabled()).isFalse();
                    assertThat(props.pollDelay()).isEqualTo(Duration.ofSeconds(1));
                });

        runner.withPropertyValues("thi360.announcement.poll-delay=PT0S")
                .run(context -> assertThat(context).hasFailed());

        runner.withPropertyValues("thi360.announcement.unknown-key=123")
                .run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"40001", "40P01", "55P03", "57014", "08000", "08006", "08P01"})
    void classifiesTransientSqlStatesAsTransient(String sqlState) {
        RuntimeException wrapped = new RuntimeException("db", new SQLException("transient", sqlState));
        DispatchFailureClassifier.FailureAnalysis analysis = DispatchFailureClassifier.analyze("DELIVER", wrapped);

        assertThat(analysis.transientFailure()).isTrue();
        assertThat(analysis.failureCode()).isEqualTo("DELIVER_SQL_" + sqlState.toUpperCase());
    }

    @ParameterizedTest
    @ValueSource(strings = {"23514", "23505", "22P02", "42P01"})
    void classifiesNonTransientSqlStatesAsPermanent(String sqlState) {
        DataIntegrityViolationException wrapped =
                new DataIntegrityViolationException("constraint", new SQLException("check", sqlState));
        DispatchFailureClassifier.FailureAnalysis analysis = DispatchFailureClassifier.analyze("DELIVER", wrapped);

        assertThat(analysis.transientFailure()).isFalse();
        assertThat(analysis.failureCode()).isEqualTo("DELIVER_SQL_" + sqlState.toUpperCase());
    }

    @Test
    void classifiesSpringTransientWithoutSqlStateAsTransientAndGenericRuntimeAsPermanent() {
        var springTransient = DispatchFailureClassifier.analyze(
                "START", new PessimisticLockingFailureException("lock busy"));
        assertThat(springTransient.transientFailure()).isTrue();

        var genericPermanent = DispatchFailureClassifier.analyze("START", new IllegalStateException("bug"));
        assertThat(genericPermanent.transientFailure()).isFalse();
        assertThat(genericPermanent.failureCode()).isEqualTo("START_FAILED");
    }

    @Test
    void announcementDomainTransitionsEnforceStateMachine() {
        Instant now = Instant.parse("2026-12-14T08:00:00Z");
        Announcement a1 = newAnnouncement(now);
        a1.markSending(5, now.plusSeconds(1));
        assertThat(a1.getStatus()).isEqualTo(AnnouncementStatus.SENDING);
        assertThat(a1.getVersion()).isEqualTo(1);
        assertThat(a1.getRecipientCount()).isEqualTo(5);
        assertThat(a1.getStartedAt()).isEqualTo(now.plusSeconds(1));

        a1.recordBatchDelivered();
        assertThat(a1.getVersion()).isEqualTo(2);
        assertThat(a1.getStatus()).isEqualTo(AnnouncementStatus.SENDING);

        a1.markSent(now.plusSeconds(5));
        assertThat(a1.getStatus()).isEqualTo(AnnouncementStatus.SENT);
        assertThat(a1.getVersion()).isEqualTo(3);
        assertThat(a1.getFinishedAt()).isEqualTo(now.plusSeconds(5));

        assertThatThrownBy(() -> a1.markFailed("ERR", now.plusSeconds(6)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> a1.markSending(1, now.plusSeconds(6)))
                .isInstanceOf(IllegalStateException.class);

        Announcement empty = newAnnouncement(now);
        empty.markSentEmpty(now.plusSeconds(2));
        assertThat(empty.getStatus()).isEqualTo(AnnouncementStatus.SENT);
        assertThat(empty.getVersion()).isEqualTo(1);
        assertThat(empty.getRecipientCount()).isZero();
        assertThat(empty.getStartedAt()).isEqualTo(now.plusSeconds(2));
        assertThat(empty.getFinishedAt()).isEqualTo(now.plusSeconds(2));

        Announcement failed = newAnnouncement(now);
        failed.markFailed("START_SQL_23514", now.plusSeconds(3));
        assertThat(failed.getStatus()).isEqualTo(AnnouncementStatus.FAILED);
        assertThat(failed.getVersion()).isEqualTo(1);
        assertThat(failed.getFailureCode()).isEqualTo("START_SQL_23514");
        assertThat(failed.getStartedAt()).isNull();
        assertThat(failed.getFinishedAt()).isEqualTo(now.plusSeconds(3));
    }

    private static Announcement newAnnouncement(Instant now) {
        return new Announcement(
                UUID.randomUUID(),
                "Title",
                "Body",
                null,
                new Audience.AllStudents(),
                new Timing.Now(),
                now,
                5,
                "key-" + UUID.randomUUID(),
                UUID.randomUUID());
    }
}
