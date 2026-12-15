package vn.unicom.thi360.realtime.publish;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.perf.PerfMarkSink;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;

@Component
public class AfterCommitPublisher implements RealtimePublisher, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(AfterCommitPublisher.class);
    private static final long DROP_LOG_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(5);

    private final SignalTransport transport;
    private final PerfMarkSink perfMarkSink;
    private final Clock clock;
    private final SignalDropFilter dropFilter;
    private final ArrayBlockingQueue<QueuedSignal> queue;
    private final AtomicBoolean resyncPending = new AtomicBoolean(false);
    private final AtomicLong droppedCount = new AtomicLong(0);
    private final AtomicLong lastWarnLogNanos = new AtomicLong(0);
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final Thread worker;

    @Autowired
    public AfterCommitPublisher(
            SignalTransport transport,
            PerfMarkSink perfMarkSink,
            RealtimeProperties properties,
            Clock clock,
            @Autowired(required = false) SignalDropFilter dropFilter) {
        this.transport = Objects.requireNonNull(transport, "transport must not be null");
        this.perfMarkSink = Objects.requireNonNull(perfMarkSink, "perfMarkSink must not be null");
        Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.dropFilter = dropFilter;
        this.queue = new ArrayBlockingQueue<>(Math.max(1, properties.publishQueue()));
        this.worker = new Thread(this::drainLoop, "rt-publish-worker");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    @Override
    public void afterCommit(Signal signal) {
        Objects.requireNonNull(signal, "signal must not be null");
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TxBatch batch = findOrRegisterTxBatch();
            if (batch != null) {
                batch.add(signal);
                return;
            }
        }
        enqueue(signal, clock.instant());
    }

    private TxBatch findOrRegisterTxBatch() {
        // Spring suspends/resumes the synchronizations list automatically across REQUIRES_NEW,
        // keeping each physical transaction's signal batch isolated without ThreadLocal resources.
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            if (sync instanceof TxBatch batch && batch.owner() == this) {
                return batch.committed ? null : batch;
            }
        }
        TxBatch batch = new TxBatch();
        TransactionSynchronizationManager.registerSynchronization(batch);
        return batch;
    }

    public long droppedCount() {
        return droppedCount.get();
    }

    private void enqueue(Signal signal, Instant commitAt) {
        if (dropFilter != null && dropFilter.shouldDrop(signal.topic())) {
            return;
        }
        if (!queue.offer(new QueuedSignal(signal, commitAt))) {
            long totalDropped = droppedCount.incrementAndGet();
            resyncPending.set(true);
            warnRateLimited("Realtime publish queue full; dropped signals so far: " + totalDropped, null);
        }
    }

    private void drainLoop() {
        while (running.get() || !queue.isEmpty()) {
            try {
                maybePublishResync();
                QueuedSignal item = resyncPending.get()
                        ? queue.poll(50, TimeUnit.MILLISECONDS)
                        : queue.poll(250, TimeUnit.MILLISECONDS);
                if (item != null) {
                    publishItem(item);
                    maybePublishResync();
                }
            } catch (InterruptedException ex) {
                if (!running.get()) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } catch (RuntimeException ex) {
                warnRateLimited("Unexpected error in realtime publish worker", ex);
            }
        }
    }

    private void publishItem(QueuedSignal item) {
        try {
            transport.publishSignals(List.of(item.signal()));
        } catch (RuntimeException ex) {
            warnRateLimited("Failed to publish realtime signal to bus", ex);
        }
        try {
            perfMarkSink.recordBatch(List.of(new PerfMarkSink.Mark(item.signal(), item.commitAt())));
        } catch (RuntimeException ex) {
            warnRateLimited("Failed to record realtime perf mark", ex);
        }
    }

    private void maybePublishResync() {
        if (queue.remainingCapacity() <= 0) {
            return;
        }
        if (!resyncPending.compareAndSet(true, false)) {
            return;
        }
        try {
            transport.publishResync();
        } catch (RuntimeException ex) {
            resyncPending.set(true);
            warnRateLimited("Failed to publish realtime resync to bus", ex);
        }
    }

    private void warnRateLimited(String message, Throwable cause) {
        long now = System.nanoTime();
        long prev = lastWarnLogNanos.get();
        if (now - prev >= DROP_LOG_INTERVAL_NANOS && lastWarnLogNanos.compareAndSet(prev, now)) {
            if (cause != null) {
                log.atWarn().setCause(cause).log(message);
            } else {
                log.atWarn().log(message);
            }
        }
    }

    @Override
    public void destroy() {
        running.set(false);
        worker.interrupt();
        try {
            worker.join(2_000);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private record QueuedSignal(Signal signal, Instant commitAt) {}

    private final class TxBatch implements TransactionSynchronization {
        private final Set<Signal> signals = new LinkedHashSet<>();
        private boolean committed;

        AfterCommitPublisher owner() {
            return AfterCommitPublisher.this;
        }

        void add(Signal signal) {
            signals.add(signal);
        }

        @Override
        public void afterCommit() {
            committed = true;
            Instant commitAt = clock.instant();
            for (Signal signal : signals) {
                enqueue(signal, commitAt);
            }
        }
    }
}
