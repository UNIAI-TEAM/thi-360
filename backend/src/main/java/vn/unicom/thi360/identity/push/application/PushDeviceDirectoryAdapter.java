package vn.unicom.thi360.identity.push.application;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.identity.spi.Delivery;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.identity.spi.PushTarget;
import vn.unicom.thi360.identity.spi.RegistrationRef;

@Service
public class PushDeviceDirectoryAdapter implements PushDeviceDirectory {

    @Override
    public List<PushTarget> activeTargets(Collection<UUID> userIds) {
        return List.of();
    }

    @Override
    public Map<RegistrationRef, Delivery> resolveForSend(Collection<RegistrationRef> refs) {
        return Map.of();
    }

    @Override
    public void invalidateRejectedToken(RegistrationRef ref) {}

    @Override
    public void invalidateIfSessionEnded(Collection<RegistrationRef> refs) {}
}
