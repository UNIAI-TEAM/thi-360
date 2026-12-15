package vn.unicom.thi360.notification.push;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import vn.unicom.thi360.notification.push.application.PushChannelRegistry;
import vn.unicom.thi360.shared.push.PushChannel;
import vn.unicom.thi360.shared.testapi.MutableClock;

@TestConfiguration(proxyBeanMethods = false)
public class PushTestConfig {

    public static final Instant DEFAULT_START = Instant.parse("2026-12-14T10:00:00Z");

    @Bean
    @Primary
    public MutableClock pushTestMutableClock() {
        return new MutableClock(Clock.fixed(DEFAULT_START, ZoneOffset.UTC));
    }

    @Bean
    public FakePushChannel fakeIosPushChannel() {
        return new FakePushChannel(PushChannel.Platform.IOS);
    }

    @Bean
    public FakePushChannel fakeAndroidPushChannel() {
        return new FakePushChannel(PushChannel.Platform.ANDROID);
    }

    @Bean
    @Primary
    public PushChannelRegistry testPushChannelRegistry(
            FakePushChannel fakeIosPushChannel, FakePushChannel fakeAndroidPushChannel) {
        return PushChannelRegistry.of(Map.of(
                PushChannel.Platform.IOS, fakeIosPushChannel,
                PushChannel.Platform.ANDROID, fakeAndroidPushChannel));
    }
}
