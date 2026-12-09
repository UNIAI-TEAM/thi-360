package vn.unicom.thi360.audit.spi;

import java.util.UUID;
import vn.unicom.thi360.audit.spi.AiTask.Failure;
import vn.unicom.thi360.audit.spi.AiTask.Feature;
import vn.unicom.thi360.audit.spi.AiTask.State;

public interface AiTaskRecorder {
    void record(UUID task, UUID change, Feature feature, State state, int version, Failure failure);
}
