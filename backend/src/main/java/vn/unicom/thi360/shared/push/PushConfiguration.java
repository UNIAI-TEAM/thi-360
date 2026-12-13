package vn.unicom.thi360.shared.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(PushProperties.class)
public class PushConfiguration {

    private static final Logger log = LoggerFactory.getLogger(PushConfiguration.class);

    @Bean("pushHttpClient")
    HttpClient pushHttpClient(PushProperties properties) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(properties.connectTimeout())
                .build();
    }

    @Bean
    ApnsJwtSigner apnsJwtSigner(PushProperties properties, Clock clock) {
        return new ApnsJwtSigner(properties.apns(), clock);
    }

    @Bean
    FcmAccessTokenProvider fcmAccessTokenProvider(
            PushProperties properties,
            @Qualifier("pushHttpClient") HttpClient pushHttpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        return new FcmAccessTokenProvider(
                properties.fcm(), properties.requestTimeout(), pushHttpClient, objectMapper, clock);
    }

    @Bean
    ApnsPushChannel apnsPushChannel(
            PushProperties properties,
            ApnsJwtSigner apnsJwtSigner,
            @Qualifier("pushHttpClient") HttpClient pushHttpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        return new ApnsPushChannel(properties, apnsJwtSigner, pushHttpClient, objectMapper, clock);
    }

    @Bean
    FcmPushChannel fcmPushChannel(
            PushProperties properties,
            FcmAccessTokenProvider fcmAccessTokenProvider,
            @Qualifier("pushHttpClient") HttpClient pushHttpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        return new FcmPushChannel(properties, fcmAccessTokenProvider, pushHttpClient, objectMapper, clock);
    }

    @Bean
    SmartInitializingSingleton pushChannelsStartupReporter(
            ApnsJwtSigner apnsJwtSigner, FcmAccessTokenProvider fcmAccessTokenProvider) {
        return () -> {
            List<PushChannel.Platform> unconfigured = new ArrayList<>(2);
            if (!apnsJwtSigner.isConfigured()) {
                unconfigured.add(PushChannel.Platform.IOS);
            }
            if (!fcmAccessTokenProvider.isConfigured()) {
                unconfigured.add(PushChannel.Platform.ANDROID);
            }
            if (!unconfigured.isEmpty()) {
                log.warn(
                        "Push channels not configured at startup: {}; delivery for these channels is disabled",
                        unconfigured);
            }
        };
    }
}
