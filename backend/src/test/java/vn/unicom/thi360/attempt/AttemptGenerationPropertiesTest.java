package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import vn.unicom.thi360.attempt.application.AttemptGenerationProperties;

/**
 * R-2 AC-11, R-3 AC-22: mặc định sinh đề mới; số luồng ≤ 0 hoặc hàng chờ < 0 vẫn được thay bằng mặc định, không dừng
 * khởi động; hàng chờ 0 giữ nguyên nghĩa "không xếp hàng".
 */
class AttemptGenerationPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(GenerationPropertiesConfig.class);

    @Test
    void applicationYmlDefaults() {
        runner.run(context -> {
            AttemptGenerationProperties properties = context.getBean(AttemptGenerationProperties.class);
            assertThat(properties.threads()).isEqualTo(8);
            assertThat(properties.queueCapacity()).isEqualTo(256);
            assertThat(properties.maxQueueWait()).isEqualTo(Duration.ofSeconds(60));
            assertThat(properties.staleStartingAfter()).isEqualTo(Duration.ofMinutes(2));
        });
    }

    @Test
    void variablesOverrideTheDefaults() {
        runner.withPropertyValues("THI360_ATTEMPT_GEN_THREADS=3", "THI360_ATTEMPT_GEN_QUEUE_CAPACITY=10")
                .run(context -> {
                    AttemptGenerationProperties properties = context.getBean(AttemptGenerationProperties.class);
                    assertThat(properties.threads()).isEqualTo(3);
                    assertThat(properties.queueCapacity()).isEqualTo(10);
                });
    }

    @Test
    void invalidVariablesFallBackToTheDefaults_andZeroQueueMeansNoQueue() {
        runner.withPropertyValues("THI360_ATTEMPT_GEN_THREADS=0", "THI360_ATTEMPT_GEN_QUEUE_CAPACITY=-1")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AttemptGenerationProperties properties = context.getBean(AttemptGenerationProperties.class);
                    assertThat(properties.threads()).isEqualTo(8);
                    assertThat(properties.queueCapacity()).isEqualTo(256);
                });
        runner.withPropertyValues("THI360_ATTEMPT_GEN_THREADS=-4", "THI360_ATTEMPT_GEN_QUEUE_CAPACITY=0")
                .run(context -> {
                    AttemptGenerationProperties properties = context.getBean(AttemptGenerationProperties.class);
                    assertThat(properties.threads()).isEqualTo(8);
                    assertThat(properties.queueCapacity()).isZero();
                });
    }

    @EnableConfigurationProperties(AttemptGenerationProperties.class)
    static class GenerationPropertiesConfig {
    }
}
