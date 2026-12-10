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
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vn.unicom.thi360.identity.spi.VerifiedChannelProvider;
import vn.unicom.thi360.shared.config.OpsChannelPolicy;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;

class OpsPolicyContractTest {
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Session(String id, LoginChannel loginChannel, String declaredPlatform,
            VerifiedIntakeChannel verifiedIntakeChannel) {}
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
            var provider = new VerifiedChannelProvider(policy);
            var permitted = matrix.sessions().stream().filter(session -> {
                var resolved = resolveChannel(provider, session);
                assertThat(resolved).as(session.id()).isEqualTo(session.verifiedIntakeChannel());
                return policy.permits(resolved);
            }).map(Session::id).toList();
            assertThat(permitted).containsExactlyInAnyOrderElementsOf(expected.acceptText());
            assertThat(permitted).containsExactlyInAnyOrderElementsOf(expected.acceptBytes());
        }));
    }

    private static VerifiedIntakeChannel resolveChannel(VerifiedChannelProvider provider, Session session) {
        try {
            var request = new MockHttpServletRequest();
            if (session.declaredPlatform() != null) {
                request.addHeader(VerifiedChannelProvider.PLATFORM_HEADER, session.declaredPlatform());
            }
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
            if (session.loginChannel() != null) {
                var user = new CurrentUser(UUID.randomUUID(), "contract", Realm.APP, Access.EXAM, PermissionSet.empty());
                var token = new CurrentUserAuthenticationToken(user, "sid-" + session.id(), session.loginChannel());
                request.setAttribute(CurrentUserAuthenticationToken.class.getName(), token);
                SecurityContextHolder.getContext().setAuthentication(token);
            } else {
                SecurityContextHolder.clearContext();
            }
            return provider.currentChannel();
        } finally {
            SecurityContextHolder.clearContext();
            RequestContextHolder.resetRequestAttributes();
        }
    }
}
