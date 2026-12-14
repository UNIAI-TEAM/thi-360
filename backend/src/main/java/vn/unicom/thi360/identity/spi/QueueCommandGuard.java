package vn.unicom.thi360.identity.spi;

import java.util.UUID;
import vn.unicom.thi360.shared.security.Realm;

/** Call after locking the work item, before writing it, in the same PostgreSQL transaction. */
public interface QueueCommandGuard {
    sealed interface Destination permits SourceOnly, Assigned, Unassigned, NewIncident {}
    record SourceOnly() implements Destination {}
    record Assigned(UUID queueId, Realm recipientRealm, UUID recipientId) implements Destination {}
    record Unassigned(UUID queueId) implements Destination {}
    record NewIncident(UUID queueId) implements Destination {}

    void requireModify(UUID actorQueueId, Destination destination);
}
