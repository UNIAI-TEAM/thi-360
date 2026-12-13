package vn.unicom.thi360.shared.push;

import java.util.concurrent.CompletableFuture;

public interface PushChannel {

    enum Platform {
        IOS,
        ANDROID
    }

    Platform platform();

    ChannelState prepare();

    CompletableFuture<PushOutcome> send(PushMessage message);
}
