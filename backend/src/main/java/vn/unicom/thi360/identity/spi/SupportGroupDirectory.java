package vn.unicom.thi360.identity.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface SupportGroupDirectory {

    UUID intakeGroupId();

    UUID lockIntakeGroupForWrite();

    Optional<SupportGroupRef> find(UUID id);

    Optional<SupportGroupRef> findForShare(UUID id);

    Map<UUID, SupportGroupRef> byIds(Collection<UUID> ids);

    List<SupportGroupRef> listActive();

    void requireActiveForNewWork(UUID groupId);
}
