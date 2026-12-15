package vn.unicom.thi360.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;

@ExtendWith(OutputCaptureExtension.class)
class PrincipalKeyConfigTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(PrincipalKeyProperties.class)
    static class TestConfig {}

    private ApplicationContextRunner runnerForProfiles(String... profiles) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ConfigurationPropertiesAutoConfiguration.class,
                        ValidationAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withInitializer(ctx -> {
                    ctx.getEnvironment().setActiveProfiles(profiles);
                    ConfigDataEnvironmentPostProcessor.applyTo(ctx.getEnvironment());
                });
    }

    @Test
    void failsStartupOnApiAndWorkerProfilesWhenKeyMissingBlankOrShortWithoutLeakingValue(CapturedOutput output) {
        String shortProbe = "probe-short-principal-key-31b!!";
        assertThat(shortProbe.length()).isEqualTo(31);

        for (String profile : new String[] {"api", "worker"}) {
            runnerForProfiles(profile)
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(stackTraceOf(context.getStartupFailure()))
                                .contains("thi360.security")
                                .containsIgnoringCase("principal");
                    });

            runnerForProfiles(profile)
                    .withPropertyValues("THI360_PRINCIPAL_KEY=")
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(stackTraceOf(context.getStartupFailure()))
                                .contains("thi360.security")
                                .containsIgnoringCase("principal");
                    });

            runnerForProfiles(profile)
                    .withPropertyValues("THI360_PRINCIPAL_KEY=" + " ".repeat(32))
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(stackTraceOf(context.getStartupFailure()))
                                .contains("thi360.security")
                                .containsIgnoringCase("principal");
                    });

            runnerForProfiles(profile)
                    .withPropertyValues("THI360_PRINCIPAL_KEY=" + shortProbe)
                    .run(context -> {
                        assertThat(context).hasFailed();
                        String trace = stackTraceOf(context.getStartupFailure());
                        assertThat(trace)
                                .contains("thi360.security")
                                .containsIgnoringCase("principal")
                                .doesNotContain(shortProbe);
                    });
        }

        assertThat(output.getAll()).doesNotContain(shortProbe);
    }

    @Test
    void succeedsOnDevAndTestProfilesWithoutEnvVar(CapturedOutput output) {
        for (String profile : new String[] {"dev", "test"}) {
            runnerForProfiles(profile)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        PrincipalKeyProperties props = context.getBean(PrincipalKeyProperties.class);
                        assertThat(props.principalKey())
                                .isEqualTo("principal-dev-only-change-me-32b!!");
                        assertThat(props.keyBytes().length)
                                .isGreaterThanOrEqualTo(PrincipalKeyProperties.MIN_KEY_BYTES);
                        assertThat(props.toString()).doesNotContain(props.principalKey());
                    });
        }
        assertThat(output.getAll()).doesNotContain("principal-dev-only-change-me-32b!!");
    }

    @Test
    void succeedsOnApiAndWorkerProfilesWhenKeyAtLeast32Utf8Bytes(CapturedOutput output) {
        String validProbe = "probe-valid-principal-key-at-least-32b!";
        for (String profile : new String[] {"api", "worker"}) {
            runnerForProfiles(profile)
                    .withPropertyValues("THI360_PRINCIPAL_KEY=" + validProbe)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        PrincipalKeyProperties props = context.getBean(PrincipalKeyProperties.class);
                        assertThat(props.principalKey()).isEqualTo(validProbe);
                        assertThat(props.toString()).doesNotContain(validProbe);
                    });
        }
        assertThat(output.getAll()).doesNotContain(validProbe);
    }

    private static String stackTraceOf(Throwable throwable) {
        StringWriter sw = new StringWriter();
        throwable.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }
}
