package vn.unicom.thi360.identity.spi;

import java.util.UUID;
import vn.unicom.thi360.shared.security.Realm;

public interface QueueRecipientEligibility {
    /** Checks the named recipient's current modify scope; callers authorize the acting operator separately. */
    boolean isEligible(UUID destinationQueueId, Realm recipientRealm, UUID recipientId);
}
