package vn.unicom.thi360.realtime.channel;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RecipientAccess;
import vn.unicom.thi360.realtime.spi.ResourceAccess;
import vn.unicom.thi360.realtime.spi.ResourceRef;

@Component
public class RecipientPolicy {

    private final RecipientAccess recipientAccess;
    private final Map<String, ResourceAccess> resourceAccessByKind;

    public RecipientPolicy(RecipientAccess recipientAccess, List<ResourceAccess> resourceAccesses) {
        this.recipientAccess = Objects.requireNonNull(recipientAccess, "recipientAccess must not be null");
        Map<String, ResourceAccess> map = new LinkedHashMap<>();
        if (resourceAccesses != null) {
            for (ResourceAccess adapter : resourceAccesses) {
                if (adapter != null && adapter.kind() != null && !adapter.kind().isBlank()) {
                    String kind = adapter.kind().trim();
                    if (map.put(kind, adapter) != null) {
                        throw new IllegalStateException("Duplicate ResourceAccess for kind: " + kind);
                    }
                }
            }
        }
        this.resourceAccessByKind = Map.copyOf(map);
    }

    public boolean allows(Channel channel, Audience audience) {
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(audience, "audience must not be null");
        return switch (audience) {
            case Audience.Owner owner -> allowsOwner(channel, owner);
            case Audience.Staff staff -> allowsStaff(channel, staff);
        };
    }

    public boolean canReceiveAny(Channel channel, Collection<Audience> audiences) {
        if (audiences == null || audiences.isEmpty()) {
            return false;
        }
        for (Audience audience : audiences) {
            if (allows(channel, audience)) {
                return true;
            }
        }
        return false;
    }

    private boolean allowsOwner(Channel channel, Audience.Owner owner) {
        if (channel.kind() != ChannelKind.LEARNER) {
            return false;
        }
        if (!channel.accountId().equals(owner.accountId()) || channel.realm() != owner.realm()) {
            return false;
        }
        if (!recipientAccess.learnerActive(channel.accountId(), channel.sid())) {
            return false;
        }
        return checkResource(channel, owner.resource());
    }

    private boolean allowsStaff(Channel channel, Audience.Staff staff) {
        if (channel.kind() != ChannelKind.STAFF) {
            return false;
        }
        boolean granted = false;
        for (String code : staff.anyOfPermissionCodes()) {
            if (recipientAccess.staffHas(channel.accountId(), channel.sid(), code)) {
                granted = true;
                break;
            }
        }
        if (!granted) {
            return false;
        }
        return checkResource(channel, staff.resource());
    }

    private boolean checkResource(Channel channel, ResourceRef resource) {
        if (resource == null) {
            return true;
        }
        ResourceAccess adapter = resourceAccessByKind.get(resource.kind());
        if (adapter == null) {
            return false;
        }
        return adapter.canRead(channel.accountId(), channel.realm(), channel.sid(), resource.id());
    }
}
