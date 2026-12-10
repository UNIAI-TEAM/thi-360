package vn.unicom.thi360.identity.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.unicom.thi360.shared.config.VerifiedIntakeChannel.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vn.unicom.thi360.shared.config.OpsChannelPolicy;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;

class VerifiedChannelProviderTest {
    private final MockEnvironment env = new MockEnvironment();
    private final OpsChannelPolicy policy = new OpsChannelPolicy(
            env,
            Clock.fixed(Instant.parse("2026-12-03T08:00:00Z"), ZoneOffset.UTC),
            new ClassPathResource("ops-policy/fixture-publications.json"));
    private final VerifiedChannelProvider provider = new VerifiedChannelProvider(policy);

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void webSessionAlwaysResolvesToWebAndIgnoresPlatformHeader() {
        var req = bind(LoginChannel.WEB);
        assertThat(provider.currentChannel()).isEqualTo(WEB);

        req.addHeader(VerifiedChannelProvider.PLATFORM_HEADER, "IOS");
        assertThat(provider.currentChannel()).isEqualTo(WEB);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ANDROID", "android", "Android", " android "})
    void mobileSessionResolvesAndroidHeaderCaseInsensitively(String value) {
        var req = bind(LoginChannel.MOBILE);
        req.addHeader(VerifiedChannelProvider.PLATFORM_HEADER, value);
        assertThat(provider.currentChannel()).isEqualTo(ANDROID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"IOS", "ios", "iOs", " ios "})
    void mobileSessionResolvesIosHeaderCaseInsensitively(String value) {
        var req = bind(LoginChannel.MOBILE);
        req.addHeader(VerifiedChannelProvider.PLATFORM_HEADER, value);
        assertThat(provider.currentChannel()).isEqualTo(IOS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "WEB", "web", "DESKTOP", "ANDROID,IOS"})
    void mobileSessionRejectsInvalidOrWebPlatformHeaders(String value) {
        var req = bind(LoginChannel.MOBILE);
        req.addHeader(VerifiedChannelProvider.PLATFORM_HEADER, value);
        assertThat(provider.currentChannel()).isEqualTo(UNKNOWN);
    }

    @Test
    void mobileSessionWithoutHeaderOrWithDuplicateHeadersResolvesToUnknown() {
        var req = bind(LoginChannel.MOBILE);
        assertThat(provider.currentChannel()).isEqualTo(UNKNOWN);

        req.addHeader(VerifiedChannelProvider.PLATFORM_HEADER, "ANDROID");
        req.addHeader(VerifiedChannelProvider.PLATFORM_HEADER, "IOS");
        assertThat(provider.currentChannel()).isEqualTo(UNKNOWN);
    }

    @Test
    void unauthenticatedOrRequestWithoutSessionAttributeResolvesToUnknown() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        assertThat(provider.currentChannel()).isEqualTo(UNKNOWN);

        var user = new CurrentUser(UUID.randomUUID(), "learner", Realm.APP, Access.EXAM, PermissionSet.empty());
        SecurityContextHolder.getContext()
                .setAuthentication(new CurrentUserAuthenticationToken(user, "sid-1", LoginChannel.WEB));
        assertThat(provider.currentChannel()).isEqualTo(UNKNOWN);
    }

    @Test
    void permitsIntakeCombinesResolvedChannelWithOpsChannelPolicy() {
        env.setProperty("thi360.operations.intake.web.enabled", "true");
        env.setProperty("thi360.operations.intake.web.version", "fixture-1");
        env.setProperty("thi360.operations.intake.android.enabled", "false");
        env.setProperty("thi360.operations.intake.android.version", "fixture-1");

        bind(LoginChannel.WEB);
        assertThat(provider.permitsIntake()).isTrue();

        var mobile = bind(LoginChannel.MOBILE);
        mobile.addHeader(VerifiedChannelProvider.PLATFORM_HEADER, "ANDROID");
        assertThat(provider.permitsIntake()).isFalse();

        env.setProperty("thi360.operations.intake.android.enabled", "true");
        assertThat(provider.permitsIntake()).isTrue();
    }

    private MockHttpServletRequest bind(LoginChannel channel) {
        var request = new MockHttpServletRequest();
        var user = new CurrentUser(UUID.randomUUID(), "learner", Realm.APP, Access.EXAM, PermissionSet.empty());
        var token = new CurrentUserAuthenticationToken(user, "sid-" + channel, channel);
        request.setAttribute(CurrentUserAuthenticationToken.class.getName(), token);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        SecurityContextHolder.getContext().setAuthentication(token);
        return request;
    }
}
