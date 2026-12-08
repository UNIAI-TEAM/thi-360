package vn.unicom.thi360.identity.spi;

import java.util.Set;
import java.util.UUID;

/** Internal aggregate filters; queue membership here does not authorize access to source records. */
public interface SupportReportScope {
    Set<UUID> currentAggregateQueueIds();

    /** Recheck exactly the session and queue retained by the server when the report was selected. */
    void requireAggregateQueue(OperationsAccess.Session owner, UUID selectedQueueId);
}
