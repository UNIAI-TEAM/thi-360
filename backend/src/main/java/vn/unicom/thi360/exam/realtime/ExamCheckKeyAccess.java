package vn.unicom.thi360.exam.realtime;

import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.ResourceAccess;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class ExamCheckKeyAccess implements ResourceAccess {

    public static final String KIND = "exam-check";

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean canRead(UUID principalId, Realm realm, String sessionId, String id) {
        return false;
    }
}
