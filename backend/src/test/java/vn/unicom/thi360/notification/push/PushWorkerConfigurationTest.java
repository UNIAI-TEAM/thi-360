package vn.unicom.thi360.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.Yaml;
import vn.unicom.thi360.notification.push.application.PushWorkerProperties;

class PushWorkerConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(PushWorkerProperties.class)
    static class WorkerPropertiesConfig {}

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(WorkerPropertiesConfig.class);

    @Test
    @SuppressWarnings("unchecked")
    void applicationYamlDoesNotIntroducePushWorkerEnvVarsAndKeepsSchedulingAndPollDelay() throws Exception {
        String raw = new ClassPathResource("application.yml").getContentAsString(StandardCharsets.UTF_8);
        assertThat(raw).doesNotContain("THI360_PUSH_WORKER_");

        Map<String, Object> root = null;
        for (Object doc : new Yaml().loadAll(raw)) {
            if (doc instanceof Map<?, ?> map && map.containsKey("thi360")) {
                root = (Map<String, Object>) map;
                break;
            }
        }
        assertThat(root).isNotNull();
        Map<String, Object> thi360 = (Map<String, Object>) root.get("thi360");
        Map<String, Object> push = (Map<String, Object>) thi360.get("push");
        Map<String, Object> worker = (Map<String, Object>) push.get("worker");

        assertThat(worker).containsOnlyKeys("scheduling-enabled", "poll-delay");
        assertThat(worker.get("scheduling-enabled")).isEqualTo(Boolean.TRUE);
        assertThat(worker.get("poll-delay")).isEqualTo("PT2S");
    }

    @Test
    void propertiesRecordExposesOnlySchedulingEnabledAndPollDelay() {
        assertThat(PushWorkerProperties.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactlyInAnyOrder("schedulingEnabled", "pollDelay");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "thi360.push.worker.lease-duration=PT10S",
                "thi360.push.worker.send-safety-margin=PT35S",
                "thi360.push.worker.job-ttl=PT2H",
                "thi360.push.worker.io-timeout=PT20S",
                "thi360.push.worker.record-retry-safety-margin=PT20S",
                "thi360.push.worker.max-in-flight=128"
            })
    void invariantBreakingOverridesFailStartup(String property) {
        runner.withPropertyValues(property).run(context -> assertThat(context).hasFailed());
    }

    @Test
    void defaultsAndValidOverridesBindAndNonPositivePollDelayFails() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            PushWorkerProperties props = context.getBean(PushWorkerProperties.class);
            assertThat(props.schedulingEnabled()).isTrue();
            assertThat(props.pollDelay()).isEqualTo(Duration.ofSeconds(2));
        });

        runner.withPropertyValues(
                        "thi360.push.worker.scheduling-enabled=false",
                        "thi360.push.worker.poll-delay=PT0.5S")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    PushWorkerProperties props = context.getBean(PushWorkerProperties.class);
                    assertThat(props.schedulingEnabled()).isFalse();
                    assertThat(props.pollDelay()).isEqualTo(Duration.ofMillis(500));
                });

        runner.withPropertyValues("thi360.push.worker.poll-delay=PT0S")
                .run(context -> assertThat(context).hasFailed());
    }
}
