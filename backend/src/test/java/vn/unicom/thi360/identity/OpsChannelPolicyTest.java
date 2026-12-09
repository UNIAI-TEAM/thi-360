package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.shared.config.VerifiedIntakeChannel.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import vn.unicom.thi360.shared.config.OpsChannelPolicy;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;

class OpsChannelPolicyTest {
    private final ClassPathResource fixture = new ClassPathResource("ops-policy/fixture-publications.json");
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-03T08:00:00Z"), ZoneOffset.UTC);
    private final ObjectMapper json = new ObjectMapper();
    private final MockEnvironment env = new MockEnvironment();

    @Test
    void noProductionChannelOpensEvenWithTheFixtureVersionAndAllSwitchesOn() {
        var policy = new OpsChannelPolicy(env, clock, new ClassPathResource("shared/config/ops-publications.json"));
        for (var channel : VerifiedIntakeChannel.values()) {
            select(channel, "true", "fixture-1");
            assertThat(policy.permits(channel)).as(channel.name()).isFalse();
        }
    }

    @Test
    void bundledPublicationMatchesThePublishedPrivacyPolicyAndOpensFromItsEffectiveTime() throws IOException {
        var catalog = json.readTree(new ClassPathResource("shared/config/ops-publications.json").getInputStream());
        var vi = json.readTree(Files.readString(Path.of("..", "contracts", "mobile", "legal", "privacy.vi.json")));
        var en = json.readTree(Files.readString(Path.of("..", "contracts", "mobile", "legal", "privacy.en.json")));
        String version = "privacy-" + vi.path("version").asText();
        for (var channel : new VerifiedIntakeChannel[] {WEB, ANDROID, IOS}) {
            var receipt = catalog.path(channel.name());
            assertThat(receipt.path("version").asText()).as(channel.name()).isEqualTo(version);
            assertThat(receipt.path("viSha256").asText()).as(channel.name()).isEqualTo(vi.path("contentHash").asText());
            assertThat(receipt.path("enSha256").asText()).as(channel.name()).isEqualTo(en.path("contentHash").asText());
        }
        Instant effective = Instant.parse(catalog.path("WEB").path("effectiveAt").asText());
        var before = new OpsChannelPolicy(env, Clock.fixed(effective.minusSeconds(1), ZoneOffset.UTC),
                new ClassPathResource("shared/config/ops-publications.json"));
        var after = new OpsChannelPolicy(env, Clock.fixed(effective, ZoneOffset.UTC),
                new ClassPathResource("shared/config/ops-publications.json"));
        for (var channel : new VerifiedIntakeChannel[] {WEB, ANDROID, IOS}) {
            select(channel, "false", version);
            assertThat(after.permits(channel)).as("%s switched off", channel).isFalse();
            select(channel, "true", version);
            assertThat(before.permits(channel)).as("%s before effective time", channel).isFalse();
            assertThat(after.permits(channel)).as("%s published and switched on", channel).isTrue();
        }
    }

    @Test
    void eachChannelRequiresItsOwnSwitchAndCurrentPublishedVersion() {
        var policy = new OpsChannelPolicy(env, clock, fixture);
        select(WEB, "true", "fixture-1");
        assertThat(policy.permits(WEB)).isTrue();
        assertThat(policy.permits(ANDROID)).isFalse();
        assertThat(policy.permits(IOS)).isFalse();
        select(ANDROID, "true", "fixture-1");
        select(IOS, "true", "retired");
        assertThat(policy.permits(ANDROID)).isTrue();
        assertThat(policy.permits(IOS)).isFalse();
        select(ANDROID, "false", "fixture-1");
        select(IOS, "true", "fixture-1");
        assertThat(policy.permits(ANDROID)).isFalse();
        assertThat(policy.permits(IOS)).isTrue();
        select(ANDROID, "true", "fixture-1");
        assertThat(policy.permits(ANDROID)).isTrue();
        assertThat(policy.permits(IOS)).isTrue();
        select(UNKNOWN, "true", "fixture-1");
        assertThat(policy.permits(UNKNOWN)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"channel", "version", "effectiveAt", "viSha256", "enSha256", "operationsApproval",
            "privacyApproval", "publicationRef"})
    void missingPublicationOrApprovalClosesOnlyTheAffectedChannel(String field) throws IOException {
        ObjectNode root = catalog();
        ((ObjectNode) root.get("WEB")).remove(field);
        select(WEB, "true", "fixture-1");
        select(ANDROID, "true", "fixture-1");
        var policy = policy(root);
        assertThat(policy.permits(ANDROID)).isTrue();
        assertThat(policy.permits(WEB)).as("enabled WEB without %s", field).isFalse();
    }

    @Test
    void futurePublicationAndMalformedReceiptsAreClosed() throws IOException {
        ObjectNode root = catalog();
        ((ObjectNode) root.get("WEB")).put("effectiveAt", "2026-12-03T08:00:01Z");
        ((ObjectNode) root.get("ANDROID")).put("viSha256", "uploaded");
        ((ObjectNode) root.get("IOS")).put("privacyApproval", " ");
        var policy = policy(root);
        for (var channel : new VerifiedIntakeChannel[]{WEB, ANDROID, IOS}) {
            select(channel, "true", "fixture-1");
            assertThat(policy.permits(channel)).as(channel.name()).isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRUE", "1", "yes", "false", " true "})
    void anInvalidSwitchNeverOpensIntake(String value) {
        select(WEB, value, "fixture-1");
        assertThat(new OpsChannelPolicy(env, clock, fixture).permits(WEB)).isFalse();
    }

    @Test
    void anUnreadableManifestAndAMissingVersionStayClosed() {
        select(WEB, "true", "fixture-1");
        assertThat(new OpsChannelPolicy(env, clock, new ByteArrayResource(new byte[]{0})).permits(WEB)).isFalse();
        var noVersion = new MockEnvironment().withProperty("thi360.operations.intake.web.enabled", "true");
        assertThat(new OpsChannelPolicy(noVersion, clock, fixture).permits(WEB)).isFalse();
    }

    @Test
    void anotherChannelsPublicationCannotAuthorizeWeb() throws IOException {
        ObjectNode root = catalog();
        root.set("WEB", root.get("ANDROID"));
        select(WEB, "true", "fixture-1");
        assertThat(policy(root).permits(WEB)).isFalse();
    }

    private ObjectNode catalog() throws IOException {
        try (var stream = fixture.getInputStream()) {
            return (ObjectNode) json.readTree(stream);
        }
    }

    private OpsChannelPolicy policy(ObjectNode root) throws IOException {
        return new OpsChannelPolicy(env, clock, new ByteArrayResource(json.writeValueAsBytes(root)));
    }

    private void select(VerifiedIntakeChannel channel, String enabled, String version) {
        String prefix = "thi360.operations.intake." + channel.name().toLowerCase(Locale.ROOT);
        env.setProperty(prefix + ".enabled", enabled);
        env.setProperty(prefix + ".version", version);
    }
}
