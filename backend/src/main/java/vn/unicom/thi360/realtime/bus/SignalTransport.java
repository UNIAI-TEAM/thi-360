package vn.unicom.thi360.realtime.bus;

import vn.unicom.thi360.realtime.spi.Signal;

public interface SignalTransport {

    void publishSignal(Signal signal);

    void publishResync();
}
