package vn.unicom.thi360;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** Reads {@code spring.flyway.schemas} from {@code application.yml} so standalone Flyway ITs stay in sync. */
public final class ApplicationFlyway {

    private static final String[] SCHEMAS = loadSchemas();

    private ApplicationFlyway() {}

    public static String[] schemas() {
        return SCHEMAS.clone();
    }

    private static String[] loadSchemas() {
        try {
            List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                    .load("application", new ClassPathResource("application.yml"));
            if (sources.isEmpty()) {
                throw new IllegalStateException("application.yml produced no property sources");
            }
            String[] schemas = new Binder(ConfigurationPropertySources.from(sources.getFirst()))
                    .bind("spring.flyway.schemas", String[].class)
                    .orElseThrow(() -> new IllegalStateException("spring.flyway.schemas missing from application.yml"));
            if (schemas.length == 0) {
                throw new IllegalStateException("spring.flyway.schemas is empty in application.yml");
            }
            return schemas;
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to read spring.flyway.schemas from application.yml", ex);
        }
    }
}
