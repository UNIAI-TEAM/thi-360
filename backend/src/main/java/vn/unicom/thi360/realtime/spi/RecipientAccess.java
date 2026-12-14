package vn.unicom.thi360.realtime.spi;

import java.util.UUID;

public interface RecipientAccess {

    boolean learnerActive(UUID accountId, String sessionId);

    boolean staffHas(UUID principalId, String sessionId, String permissionCode);

    boolean staffChannelEligible(UUID principalId);
}
