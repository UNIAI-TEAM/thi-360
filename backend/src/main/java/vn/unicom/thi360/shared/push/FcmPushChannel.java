package vn.unicom.thi360.shared.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.time.Clock;
import java.util.concurrent.CompletableFuture;

public class FcmPushChannel implements PushChannel {

    public FcmPushChannel(
            PushProperties properties,
            FcmAccessTokenProvider tokenProvider,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock) {}

    @Override
    public Platform platform() {
        return Platform.ANDROID;
    }

    @Override
    public ChannelState prepare() {
        return ChannelState.NOT_CONFIGURED;
    }

    @Override
    public CompletableFuture<PushOutcome> send(PushMessage message) {
        return CompletableFuture.completedFuture(PushOutcome.Retry.withoutDelay());
    }
}
