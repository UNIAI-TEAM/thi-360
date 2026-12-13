package vn.unicom.thi360.shared.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(PushProperties.class)
public class PushConfiguration {

    @Bean
    HttpClient pushHttpClient(PushProperties properties) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(properties.connectTimeout())
                .build();
    }

    @Bean
    ApnsJwtSigner apnsJwtSigner(PushProperties properties, Clock clock) {
        return new ApnsJwtSigner(properties.apns(), clock);
    }

    @Bean
    FcmAccessTokenProvider fcmAccessTokenProvider(
            PushProperties properties, HttpClient pushHttpClient, ObjectMapper objectMapper, Clock clock) {
        return new FcmAccessTokenProvider(
                properties.fcm(), properties.requestTimeout(), pushHttpClient, objectMapper, clock);
    }

    @Bean
    ApnsPushChannel apnsPushChannel(
            PushProperties properties,
            ApnsJwtSigner apnsJwtSigner,
            HttpClient pushHttpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        return new ApnsPushChannel(properties, apnsJwtSigner, pushHttpClient, objectMapper, clock);
    }

    @Bean
    FcmPushChannel fcmPushChannel(
            PushProperties properties,
            FcmAccessTokenProvider fcmAccessTokenProvider,
            HttpClient pushHttpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        return new FcmPushChannel(properties, fcmAccessTokenProvider, pushHttpClient, objectMapper, clock);
    }
}
