package vn.unicom.thi360.shared.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Dừng khởi động khi {@code THI360_DB_POOL_MAX} hoặc {@code THI360_DB_POOL_TIMEOUT} sai (R-2, AC-11). Hikari không
 * tự báo lỗi: cỡ pool dưới 1 bị thay bằng 10, thời gian chờ dưới 250 ms bị thay bằng 30 giây, còn chữ thì làm lỗi
 * bind không nêu tên biến. Là {@link BeanFactoryPostProcessor} để kiểm trước khi DataSource và Flyway được tạo.
 */
@Component
public class DataSourcePoolConfig implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String MAX_KEY = "spring.datasource.hikari.maximum-pool-size";
    static final String TIMEOUT_KEY = "spring.datasource.hikari.connection-timeout";
    static final long MIN_TIMEOUT_MILLIS = 250;

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        require("THI360_DB_POOL_MAX", MAX_KEY, 1, Integer.MAX_VALUE, "a positive integer");
        require("THI360_DB_POOL_TIMEOUT", TIMEOUT_KEY, MIN_TIMEOUT_MILLIS, Long.MAX_VALUE,
                "a whole number of milliseconds >= " + MIN_TIMEOUT_MILLIS);
    }

    private void require(String variable, String key, long min, long max, String expected) {
        String raw = environment.getProperty(key);
        if (raw == null) {
            return;
        }
        Long value = parse(raw);
        if (value == null || value < min || value > max) {
            throw new IllegalStateException(
                    variable + " (" + key + ") must be " + expected + ", got '" + raw + "'");
        }
    }

    private static Long parse(String raw) {
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
