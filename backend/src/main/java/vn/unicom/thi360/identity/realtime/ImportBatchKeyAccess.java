package vn.unicom.thi360.identity.realtime;

import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.ResourceAccess;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class ImportBatchKeyAccess implements ResourceAccess {

    public static final String KIND = "import-batch";

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean canRead(UUID principalId, Realm realm, String sessionId, String id) {
        return false;
    }
}
