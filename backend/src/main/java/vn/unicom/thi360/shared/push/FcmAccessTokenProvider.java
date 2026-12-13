package vn.unicom.thi360.shared.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;

public class FcmAccessTokenProvider {

    sealed interface AccessTokenResult permits AccessTokenResult.Ready, AccessTokenResult.Unavailable {
        record Ready(String projectId, String accessToken) implements AccessTokenResult {}

        record Unavailable(ChannelState state) implements AccessTokenResult {}
    }

    public FcmAccessTokenProvider(
            PushProperties.Fcm config,
            Duration requestTimeout,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock) {}

    public boolean isConfigured() {
        return false;
    }

    public ChannelState prepare() {
        return ChannelState.NOT_CONFIGURED;
    }

    AccessTokenResult getAccessToken() {
        return new AccessTokenResult.Unavailable(ChannelState.NOT_CONFIGURED);
    }

    void invalidateCachedToken() {}
}
