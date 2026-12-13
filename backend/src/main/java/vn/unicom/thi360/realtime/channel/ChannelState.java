package vn.unicom.thi360.realtime.channel;

import java.util.Objects;

public sealed interface ChannelState
        permits ChannelState.Opening, ChannelState.Ready, ChannelState.Closed {

    record Opening() implements ChannelState {}

    record Ready() implements ChannelState {}

    record Closed(CloseReason reason) implements ChannelState {
        public Closed {
            Objects.requireNonNull(reason, "reason must not be null");
        }
    }
}
