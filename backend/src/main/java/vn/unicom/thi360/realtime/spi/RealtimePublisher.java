package vn.unicom.thi360.realtime.spi;

public interface RealtimePublisher {

    void afterCommit(Signal signal);
}
