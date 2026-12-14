package vn.unicom.thi360.realtime.spi;

import java.util.UUID;
import vn.unicom.thi360.shared.security.Realm;

public interface ResourceAccess {

    String kind();

    boolean canRead(UUID principalId, Realm realm, String sessionId, String id);
}
