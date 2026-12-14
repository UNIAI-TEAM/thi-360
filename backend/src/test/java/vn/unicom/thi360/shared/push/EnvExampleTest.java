package vn.unicom.thi360.shared.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EnvExampleTest {

    private static final List<String> REQUIRED_PUSH_VARS = List.of(
            "THI360_PUSH_APNS_KEY_ID",
            "THI360_PUSH_APNS_TEAM_ID",
            "THI360_PUSH_APNS_KEY_PATH",
            "THI360_PUSH_APNS_TOPIC",
            "THI360_PUSH_FCM_SERVICE_ACCOUNT_PATH");

    @Test
    void containsAllFivePushVariableNamesWithEmptyValues() throws IOException {
        Path envExample = resolveEnvExample();
        List<String> lines = Files.readAllLines(envExample, StandardCharsets.UTF_8);

        Map<String, String> entries = new LinkedHashMap<>();
        for (String line : lines) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int eq = trimmed.indexOf('=');
            if (eq > 0) {
                entries.put(trimmed.substring(0, eq), trimmed.substring(eq + 1));
            }
        }

        for (String name : REQUIRED_PUSH_VARS) {
            assertThat(entries)
                    .as(".env.example must declare %s", name)
                    .containsKey(name);
            assertThat(entries.get(name))
                    .as(".env.example must leave %s empty (name only, no value)", name)
                    .isEmpty();
        }
    }

    private static Path resolveEnvExample() {
        Path fromBackend = Path.of("..", ".env.example").normalize();
        if (Files.exists(fromBackend)) {
            return fromBackend;
        }
        Path fromRoot = Path.of(".env.example").normalize();
        if (Files.exists(fromRoot)) {
            return fromRoot;
        }
        throw new IllegalStateException("Cannot locate .env.example");
    }
}
