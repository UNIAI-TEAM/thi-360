package vn.unicom.thi360.realtime.support;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.spi.Signal;

public class RecordingSignalSink implements SignalTransport {

    private final CopyOnWriteArrayList<Signal> recorded = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Signal> queue = new LinkedBlockingQueue<>();
    private final AtomicInteger resyncCount = new AtomicInteger();

    @Override
    public void publishSignals(List<Signal> signals) {
        for (Signal signal : signals) {
            recorded.add(signal);
            queue.offer(signal);
        }
    }

    @Override
    public void publishResync() {
        resyncCount.incrementAndGet();
    }

    public void clear() {
        recorded.clear();
        queue.clear();
        resyncCount.set(0);
    }

    public List<Signal> recorded() {
        return List.copyOf(recorded);
    }

    public int resyncCount() {
        return resyncCount.get();
    }

    public Signal awaitNext(Duration timeout) throws InterruptedException {
        Signal next = queue.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
        if (next == null) {
            throw new AssertionError("Timed out waiting for recorded realtime signal after " + timeout);
        }
        return next;
    }

    public List<Signal> awaitCount(int count, Duration timeout) throws InterruptedException {
        List<Signal> result = new ArrayList<>(count);
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        for (int i = 0; i < count; i++) {
            long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
            Signal next = queue.poll(remainingMs, TimeUnit.MILLISECONDS);
            if (next == null) {
                throw new AssertionError(
                        "Timed out waiting for " + count + " signals; got " + result.size() + ": " + result);
            }
            result.add(next);
        }
        return List.copyOf(result);
    }

    public boolean awaitQuiet(Duration quietWindow) throws InterruptedException {
        return queue.poll(quietWindow.toMillis(), TimeUnit.MILLISECONDS) == null;
    }

    @TestConfiguration
    public static class Config {
        @Bean
        @Primary
        public RecordingSignalSink recordingSignalSink() {
            return new RecordingSignalSink();
        }
    }
}
