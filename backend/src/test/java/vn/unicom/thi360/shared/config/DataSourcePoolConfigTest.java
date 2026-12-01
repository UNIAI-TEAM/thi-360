package vn.unicom.thi360.shared.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.NestedExceptionUtils;

/** R-2 AC-11: biến pool sai thì ngữ cảnh không khởi động và lỗi nêu tên biến. Đọc {@code application.yml} thật. */
class DataSourcePoolConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(DataSourcePoolConfig.class);

    @Test
    void validVariablesAndDefaultsStart() {
        runner.run(context -> assertThat(context).hasNotFailed());
        runner.withPropertyValues("THI360_DB_POOL_MAX=7", "THI360_DB_POOL_TIMEOUT=250")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-3", "abc", "", "2.5", "2147483648"})
    void invalidPoolMaxStopsStartupNamingTheVariable(String value) {
        runner.withPropertyValues("THI360_DB_POOL_MAX=" + value)
                .run(context -> assertStartupFailedNaming(context.getStartupFailure(), "THI360_DB_POOL_MAX"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc", "", "30s", "249"})
    void invalidPoolTimeoutStopsStartupNamingTheVariable(String value) {
        runner.withPropertyValues("THI360_DB_POOL_TIMEOUT=" + value)
                .run(context -> assertStartupFailedNaming(context.getStartupFailure(), "THI360_DB_POOL_TIMEOUT"));
    }

    private static void assertStartupFailedNaming(Throwable failure, String variable) {
        assertThat(failure).isNotNull();
        assertThat(NestedExceptionUtils.getMostSpecificCause(failure))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(variable + " ");
    }
}
