package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import vn.unicom.thi360.shared.config.OpsChannelPolicy;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;

class OpsPolicyContractTest {
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Session(String id, VerifiedIntakeChannel verifiedIntakeChannel) {}
    private record Switches(String id, Set<VerifiedIntakeChannel> approved) {}
    private record Expectation(String policy, Set<String> acceptText, Set<String> acceptBytes) {}
    private record Matrix(int version, List<Session> sessions, List<Switches> policies, List<Expectation> expected) {}

    @TestFactory
    Stream<DynamicTest> publishedContractMatchesTheServerGate() throws IOException {
        Path fixtures = Path.of(System.getProperty("thi360.test.operationsFixtures", "../contracts/operations/v1"));
        var matrix = new ObjectMapper().readValue(fixtures.resolve("verified-channel.json").toFile(), Matrix.class);
        assertThat(matrix.version()).isEqualTo(1);
        assertThat(matrix.sessions()).isNotEmpty();
        assertThat(matrix.expected()).extracting(Expectation::policy)
                .containsExactlyInAnyOrderElementsOf(matrix.policies().stream().map(Switches::id).toList());
        assertThat(matrix.expected()).isNotEmpty();
        return matrix.expected().stream().map(expected -> dynamicTest(expected.policy(), () -> {
            var switches = matrix.policies().stream().filter(row -> row.id().equals(expected.policy()))
                    .findFirst().orElseThrow();
            var env = new MockEnvironment();
            for (var channel : switches.approved()) {
                var prefix = "thi360.operations.intake." + channel.name().toLowerCase(Locale.ROOT);
                env.setProperty(prefix + ".enabled", "true");
                env.setProperty(prefix + ".version", "fixture-1");
            }
            var policy = new OpsChannelPolicy(env, Clock.fixed(Instant.parse("2026-12-03T08:00:00Z"), ZoneOffset.UTC),
                    new ClassPathResource("ops-policy/fixture-publications.json"));
            var permitted = matrix.sessions().stream().filter(session -> policy.permits(session.verifiedIntakeChannel()))
                    .map(Session::id).toList();
            assertThat(permitted).containsExactlyInAnyOrderElementsOf(expected.acceptText());
            assertThat(permitted).containsExactlyInAnyOrderElementsOf(expected.acceptBytes());
        }));
    }
}
