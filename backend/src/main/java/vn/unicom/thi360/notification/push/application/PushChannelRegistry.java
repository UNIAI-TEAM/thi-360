package vn.unicom.thi360.notification.push.application;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.shared.push.PushChannel;

@Component
public class PushChannelRegistry {

    private final Map<PushChannel.Platform, PushChannel> channels;

    public PushChannelRegistry(List<PushChannel> channelList) {
        EnumMap<PushChannel.Platform, PushChannel> map = new EnumMap<>(PushChannel.Platform.class);
        if (channelList != null) {
            for (PushChannel channel : channelList) {
                if (channel != null) {
                    map.put(channel.platform(), channel);
                }
            }
        }
        this.channels = Map.copyOf(map);
    }

    public static PushChannelRegistry of(Map<PushChannel.Platform, PushChannel> channels) {
        return new PushChannelRegistry(List.copyOf(Objects.requireNonNull(channels).values()));
    }

    public PushChannel forPlatform(PushChannel.Platform platform) {
        return channels.get(platform);
    }

    public Map<PushChannel.Platform, PushChannel> all() {
        return channels;
    }
}
