package vn.unicom.thi360.shared.appversion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class AppVersionPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(AppVersionProperties.class)
    static class BindingConfig {}

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner().withUserConfiguration(BindingConfig.class);

    @Test
    void defaultsToEmptyPoliciesWhenUnconfigured() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            AppVersionProperties props = context.getBean(AppVersionProperties.class);
            assertThat(props.policyFor(AppPlatform.ANDROID)).isEqualTo(AppVersionPolicy.empty());
            assertThat(props.policyFor(AppPlatform.IOS)).isEqualTo(AppVersionPolicy.empty());
        });
    }

    @Test
    void acceptsValidPairsIncluding64BitAndEqualMinimumRecommended() {
        contextRunner
                .withPropertyValues(
                        "thi360.app-version.android.minimum-build=26121410",
                        "thi360.app-version.android.recommended-build=26121410",
                        "thi360.app-version.ios.minimum-build=202612141332",
                        "thi360.app-version.ios.recommended-build=9223372036854775807")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AppVersionProperties props = context.getBean(AppVersionProperties.class);
                    assertThat(props.policyFor(AppPlatform.ANDROID))
                            .isEqualTo(new AppVersionPolicy(26121410L, 26121410L));
                    assertThat(props.policyFor(AppPlatform.IOS))
                            .isEqualTo(new AppVersionPolicy(202612141332L, Long.MAX_VALUE));
                });
    }

    @Test
    void acceptsSinglePlatformConfiguredWhileOtherIsBlank() {
        contextRunner
                .withPropertyValues(
                        "thi360.app-version.android.minimum-build=100",
                        "thi360.app-version.android.recommended-build=200",
                        "thi360.app-version.ios.minimum-build=",
                        "thi360.app-version.ios.recommended-build=   ")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AppVersionProperties props = context.getBean(AppVersionProperties.class);
                    assertThat(props.policyFor(AppPlatform.ANDROID)).isEqualTo(new AppVersionPolicy(100L, 200L));
                    assertThat(props.policyFor(AppPlatform.IOS)).isEqualTo(AppVersionPolicy.empty());
                });
    }

    @ParameterizedTest
    @CsvSource({
        "android, 100, '', THI360_APP_ANDROID_RECOMMENDED_BUILD",
        "android, '', 200, THI360_APP_ANDROID_MINIMUM_BUILD",
        "ios, 202612141332, '', THI360_APP_IOS_RECOMMENDED_BUILD",
        "ios, '', 202612141332, THI360_APP_IOS_MINIMUM_BUILD"
    })
    void rejectsMissingHalfOfPairAndNamesEnvVar(
            String platform, String min, String rec, String expectedEnvVar) {
        contextRunner
                .withPropertyValues(
                        "thi360.app-version." + platform + ".minimum-build=" + min,
                        "thi360.app-version." + platform + ".recommended-build=" + rec)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootCauseMessage(context.getStartupFailure())).contains(expectedEnvVar);
                });
    }

    @ParameterizedTest
    @CsvSource({
        "android, 201, 200, THI360_APP_ANDROID_MINIMUM_BUILD, THI360_APP_ANDROID_RECOMMENDED_BUILD",
        "ios, 202612151501, 202612151500, THI360_APP_IOS_MINIMUM_BUILD, THI360_APP_IOS_RECOMMENDED_BUILD"
    })
    void rejectsMinimumGreaterThanRecommendedAndNamesEnvVars(
            String platform, String min, String rec, String minVar, String recVar) {
        contextRunner
                .withPropertyValues(
                        "thi360.app-version." + platform + ".minimum-build=" + min,
                        "thi360.app-version." + platform + ".recommended-build=" + rec)
                .run(context -> {
                    assertThat(context).hasFailed();
                    String msg = rootCauseMessage(context.getStartupFailure());
                    assertThat(msg).contains(minVar).contains(recVar);
                });
    }

    @ParameterizedTest
    @CsvSource({
        "android, minimum-build, 0, THI360_APP_ANDROID_MINIMUM_BUILD",
        "android, minimum-build, -5, THI360_APP_ANDROID_MINIMUM_BUILD",
        "android, minimum-build, abc, THI360_APP_ANDROID_MINIMUM_BUILD",
        "android, minimum-build, 1.5, THI360_APP_ANDROID_MINIMUM_BUILD",
        "android, minimum-build, 9223372036854775808, THI360_APP_ANDROID_MINIMUM_BUILD",
        "android, recommended-build, 0, THI360_APP_ANDROID_RECOMMENDED_BUILD",
        "android, recommended-build, -1, THI360_APP_ANDROID_RECOMMENDED_BUILD",
        "android, recommended-build, 12x, THI360_APP_ANDROID_RECOMMENDED_BUILD",
        "android, recommended-build, 99999999999999999999, THI360_APP_ANDROID_RECOMMENDED_BUILD",
        "ios, minimum-build, 0, THI360_APP_IOS_MINIMUM_BUILD",
        "ios, minimum-build, -10, THI360_APP_IOS_MINIMUM_BUILD",
        "ios, minimum-build, 1.0.2, THI360_APP_IOS_MINIMUM_BUILD",
        "ios, minimum-build, 9223372036854775808, THI360_APP_IOS_MINIMUM_BUILD",
        "ios, recommended-build, +100, THI360_APP_IOS_RECOMMENDED_BUILD",
        "ios, recommended-build, 9223372036854775808, THI360_APP_IOS_RECOMMENDED_BUILD"
    })
    void rejectsNonPositiveNonIntegerOrOverflow64BitAndNamesEnvVar(
            String platform, String field, String badValue, String expectedEnvVar) {
        String otherField = "minimum-build".equals(field) ? "recommended-build" : "minimum-build";
        contextRunner
                .withPropertyValues(
                        "thi360.app-version." + platform + "." + field + "=" + badValue,
                        "thi360.app-version." + platform + "." + otherField + "=100")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootCauseMessage(context.getStartupFailure())).contains(expectedEnvVar);
                });
    }

    @Test
    void directConstructorRejectsInvalidPair() {
        assertThatThrownBy(() -> new AppVersionProperties(
                        new AppVersionProperties.PlatformPolicyConfig("500", "400"), null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("THI360_APP_ANDROID_MINIMUM_BUILD")
                .hasMessageContaining("THI360_APP_ANDROID_RECOMMENDED_BUILD");
    }

    private static String rootCauseMessage(Throwable failure) {
        Throwable cur = failure;
        StringBuilder combined = new StringBuilder();
        while (cur != null) {
            if (cur.getMessage() != null) {
                combined.append(cur.getMessage()).append('\n');
            }
            cur = cur.getCause();
        }
        return combined.toString();
    }
}
