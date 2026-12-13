package vn.unicom.thi360.shared.push;

import java.time.Clock;

public class ApnsJwtSigner {

    sealed interface TokenResult permits TokenResult.Signed, TokenResult.Unavailable {
        record Signed(String jwt) implements TokenResult {}

        record Unavailable(ChannelState state) implements TokenResult {}
    }

    public ApnsJwtSigner(PushProperties.Apns config, Clock clock) {}

    public boolean isConfigured() {
        return false;
    }

    public ChannelState prepare() {
        return ChannelState.NOT_CONFIGURED;
    }

    TokenResult getToken() {
        return new TokenResult.Unavailable(ChannelState.NOT_CONFIGURED);
    }
}
