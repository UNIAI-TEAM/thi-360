package vn.unicom.thi360.realtime.channel;

import java.time.Duration;

@FunctionalInterface
public interface WindowScheduler {

    Handle schedule(Duration delay, Runnable task);

    @FunctionalInterface
    interface Handle {
        void cancel();
    }
}
