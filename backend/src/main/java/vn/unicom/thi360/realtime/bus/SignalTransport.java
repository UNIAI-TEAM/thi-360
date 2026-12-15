package vn.unicom.thi360.realtime.bus;

import java.util.List;
import vn.unicom.thi360.realtime.spi.Signal;

public interface SignalTransport {

    void publishSignals(List<Signal> signals);

    void publishResync();
}
