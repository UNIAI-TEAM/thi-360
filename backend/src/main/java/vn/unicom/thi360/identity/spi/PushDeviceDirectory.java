package vn.unicom.thi360.identity.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface PushDeviceDirectory {

    List<PushTarget> activeTargets(Collection<UUID> userIds);

    Map<RegistrationRef, Delivery> resolveForSend(Collection<RegistrationRef> refs);

    void invalidateRejectedToken(RegistrationRef ref);

    void invalidateIfSessionEnded(Collection<RegistrationRef> refs);
}
