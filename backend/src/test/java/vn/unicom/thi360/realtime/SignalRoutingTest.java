package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.channel.Channel;
import vn.unicom.thi360.realtime.channel.ChannelKind;
import vn.unicom.thi360.realtime.channel.Coalescer;
import vn.unicom.thi360.realtime.channel.RecipientPolicy;
import vn.unicom.thi360.realtime.channel.WindowScheduler;
import vn.unicom.thi360.realtime.perf.PerfMarkSink;
import vn.unicom.thi360.realtime.publish.AfterCommitPublisher;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RecipientAccess;
import vn.unicom.thi360.realtime.spi.ResourceAccess;
import vn.unicom.thi360.realtime.spi.ResourceRef;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.security.Realm;

class SignalRoutingTest {

    private record Emitted(String channelId, Topic topic, String key, long atMs) {}

    private static final class VirtualScheduler implements WindowScheduler {
        private long nowMs = 0L;
        private final AtomicLong seq = new AtomicLong();
        private final PriorityQueue<Scheduled> queue = new PriorityQueue<>(
                Comparator.comparingLong(Scheduled::runAtMs).thenComparingLong(Scheduled::seq));

        @Override
        public Handle schedule(Duration delay, Runnable task) {
            Scheduled entry = new Scheduled(nowMs + Math.max(0L, delay.toMillis()), seq.incrementAndGet(), task);
            queue.add(entry);
            return entry::cancel;
        }

        void advanceBy(Duration delta) {
            long target = nowMs + delta.toMillis();
            while (!queue.isEmpty() && queue.peek().runAtMs <= target) {
                Scheduled next = queue.poll();
                if (next.cancelled) {
                    continue;
                }
                nowMs = next.runAtMs;
                next.task.run();
            }
            nowMs = target;
        }

        long nowMs() {
            return nowMs;
        }

        private static final class Scheduled {
            final long runAtMs;
            final long seq;
            final Runnable task;
            boolean cancelled;

            Scheduled(long runAtMs, long seq, Runnable task) {
                this.runAtMs = runAtMs;
                this.seq = seq;
                this.task = task;
            }

            long runAtMs() {
                return runAtMs;
            }

            long seq() {
                return seq;
            }

            void cancel() {
                cancelled = true;
            }
        }
    }

    private static final class FakeAccess implements RecipientAccess {
        final Set<UUID> activeLearners = new HashSet<>();
        final Map<UUID, Set<String>> staffPerms = new HashMap<>();
        final Set<UUID> platformAdmins = new HashSet<>();

        @Override
        public boolean learnerActive(UUID accountId, String sessionId) {
            return activeLearners.contains(accountId);
        }

        @Override
        public boolean staffHas(UUID principalId, String sessionId, String permissionCode) {
            return platformAdmins.contains(principalId)
                    || staffPerms.getOrDefault(principalId, Set.of()).contains(permissionCode);
        }

        @Override
        public boolean staffChannelEligible(UUID principalId) {
            return platformAdmins.contains(principalId)
                    || staffPerms.getOrDefault(principalId, Set.of()).stream()
                            .anyMatch(StaffPermissionCodes.ALL::contains);
        }
    }

    private static Channel readyChannel(String id, ChannelKind kind, Realm realm, UUID accountId) {
        Instant exp = Instant.parse("2026-12-13T12:00:00Z");
        Channel ch = new Channel(id, kind, realm, accountId, "sid-" + id, exp, exp);
        ch.markReady();
        return ch;
    }

    @Test
    void ownerSignalsFilteredByOwnerActiveAndResourceAndPlatformAdminExcluded() {
        FakeAccess access = new FakeAccess();
        UUID learnerA = UUID.randomUUID();
        UUID learnerB = UUID.randomUUID();
        UUID platformId = UUID.randomUUID();
        access.activeLearners.add(learnerA);
        access.activeLearners.add(learnerB);
        access.platformAdmins.add(platformId);

        AtomicBoolean ticketAllowedForA = new AtomicBoolean(true);
        ResourceAccess ticketAccess = new ResourceAccess() {
            @Override
            public String kind() {
                return "ticket";
            }

            @Override
            public boolean canRead(UUID principalId, Realm realm, String sessionId, String id) {
                return principalId.equals(learnerA) && "t-1".equals(id) && ticketAllowedForA.get();
            }
        };

        RecipientPolicy policy = new RecipientPolicy(access, List.of(ticketAccess));
        VirtualScheduler scheduler = new VirtualScheduler();
        List<Emitted> emitted = new ArrayList<>();
        Coalescer coalescer = new Coalescer(
                policy,
                RealtimeProperties.defaults(),
                scheduler,
                (ch, topic, key, audiences) -> emitted.add(new Emitted(ch.id(), topic, key, scheduler.nowMs())));

        Channel chA = readyChannel("ch-a", ChannelKind.LEARNER, Realm.APP, learnerA);
        Channel chB = readyChannel("ch-b", ChannelKind.LEARNER, Realm.APP, learnerB);
        Channel chPlatform = readyChannel("ch-platform", ChannelKind.STAFF, Realm.MASTER, platformId);

        Signal signal = new Signal(
                Topic.SUPPORT_THREAD,
                "t-1",
                new Audience.Owner(learnerA, Realm.APP, new ResourceRef("ticket", "t-1")));

        coalescer.offer(chA, signal);
        coalescer.offer(chB, signal);
        coalescer.offer(chPlatform, signal);

        assertThat(emitted).containsExactly(new Emitted("ch-a", Topic.SUPPORT_THREAD, "t-1", 0L));

        coalescer.offer(chA, signal);
        ticketAllowedForA.set(false);
        scheduler.advanceBy(Duration.ofSeconds(1));
        assertThat(emitted).hasSize(1);
    }

    @Test
    void coalescingWindowsOneFiveAndFifteenSecondsAndIndependentKeys() {
        FakeAccess access = new FakeAccess();
        UUID staffId = UUID.randomUUID();
        access.staffPerms.put(staffId, Set.of(
                StaffPermissionCodes.SUPPORT_VIEW,
                StaffPermissionCodes.ORDER_VIEW,
                StaffPermissionCodes.AUDIT_VIEW,
                StaffPermissionCodes.EXAM_VIEW));

        RecipientPolicy policy = new RecipientPolicy(access, List.of());
        VirtualScheduler scheduler = new VirtualScheduler();
        List<Emitted> emitted = new ArrayList<>();
        Coalescer coalescer = new Coalescer(
                policy,
                RealtimeProperties.defaults(),
                scheduler,
                (ch, topic, key, audiences) -> emitted.add(new Emitted(ch.id(), topic, key, scheduler.nowMs())));

        Channel staff = readyChannel("staff", ChannelKind.STAFF, Realm.APP, staffId);

        Signal k1 = new Signal(Topic.ADMIN_EXAM_CHECK, "job-1", new Audience.Staff(Set.of(StaffPermissionCodes.EXAM_VIEW), null));
        Signal k2 = new Signal(Topic.ADMIN_EXAM_CHECK, "job-2", new Audience.Staff(Set.of(StaffPermissionCodes.EXAM_VIEW), null));
        coalescer.offer(staff, k1);
        coalescer.offer(staff, k2);
        coalescer.offer(staff, k1);
        coalescer.offer(staff, k1);

        Signal desk = new Signal(Topic.DESK_TICKETS, null, new Audience.Staff(Set.of(StaffPermissionCodes.SUPPORT_VIEW), null));
        Signal audit = new Signal(Topic.AUDIT_FEED, null, new Audience.Staff(Set.of(StaffPermissionCodes.AUDIT_VIEW), null));
        coalescer.offer(staff, desk);
        coalescer.offer(staff, desk);
        coalescer.offer(staff, audit);
        coalescer.offer(staff, audit);

        assertThat(emitted).containsExactly(
                new Emitted("staff", Topic.ADMIN_EXAM_CHECK, "job-1", 0L),
                new Emitted("staff", Topic.ADMIN_EXAM_CHECK, "job-2", 0L),
                new Emitted("staff", Topic.DESK_TICKETS, null, 0L),
                new Emitted("staff", Topic.AUDIT_FEED, null, 0L));

        scheduler.advanceBy(Duration.ofSeconds(1));
        assertThat(emitted).containsExactly(
                new Emitted("staff", Topic.ADMIN_EXAM_CHECK, "job-1", 0L),
                new Emitted("staff", Topic.ADMIN_EXAM_CHECK, "job-2", 0L),
                new Emitted("staff", Topic.DESK_TICKETS, null, 0L),
                new Emitted("staff", Topic.AUDIT_FEED, null, 0L),
                new Emitted("staff", Topic.ADMIN_EXAM_CHECK, "job-1", 1_000L));

        scheduler.advanceBy(Duration.ofSeconds(4));
        assertThat(emitted).endsWith(new Emitted("staff", Topic.DESK_TICKETS, null, 5_000L));
        assertThat(emitted).hasSize(6);

        scheduler.advanceBy(Duration.ofSeconds(10));
        assertThat(emitted).endsWith(new Emitted("staff", Topic.AUDIT_FEED, null, 15_000L));
        assertThat(emitted).hasSize(7);
    }

    @Test
    void dualPermissionOneFirstOneTrailing() {
        FakeAccess access = new FakeAccess();
        UUID orderOnlyId = UUID.randomUUID();
        UUID gradingOnlyId = UUID.randomUUID();
        UUID dualId = UUID.randomUUID();
        UUID platformId = UUID.randomUUID();

        access.staffPerms.put(orderOnlyId, new HashSet<>(Set.of(StaffPermissionCodes.ORDER_VIEW)));
        access.staffPerms.put(gradingOnlyId, new HashSet<>(Set.of(StaffPermissionCodes.GRADING_VIEW)));
        access.staffPerms.put(dualId, new HashSet<>(Set.of(
                StaffPermissionCodes.ORDER_VIEW, StaffPermissionCodes.GRADING_VIEW)));
        access.platformAdmins.add(platformId);

        RecipientPolicy policy = new RecipientPolicy(access, List.of());
        VirtualScheduler scheduler = new VirtualScheduler();
        List<Emitted> emitted = new ArrayList<>();
        Coalescer coalescer = new Coalescer(
                policy,
                RealtimeProperties.defaults(),
                scheduler,
                (ch, topic, key, audiences) -> emitted.add(new Emitted(ch.id(), topic, key, scheduler.nowMs())));

        Channel chOrder = readyChannel("order-only", ChannelKind.STAFF, Realm.APP, orderOnlyId);
        Channel chGrading = readyChannel("grading-only", ChannelKind.STAFF, Realm.APP, gradingOnlyId);
        Channel chDual = readyChannel("dual", ChannelKind.STAFF, Realm.APP, dualId);
        Channel chPlatform = readyChannel("platform", ChannelKind.STAFF, Realm.MASTER, platformId);
        List<Channel> all = List.of(chOrder, chGrading, chDual, chPlatform);

        Signal orderSignal = new Signal(
                Topic.OPS_QUEUES, null, new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null));
        Signal gradingSignal = new Signal(
                Topic.OPS_QUEUES,
                null,
                new Audience.Staff(
                        Set.of(
                                StaffPermissionCodes.GRADING_VIEW,
                                StaffPermissionCodes.GRADING_MODIFY,
                                StaffPermissionCodes.GRADING_MANAGE),
                        null));

        all.forEach(ch -> coalescer.offer(ch, orderSignal));
        assertThat(emitted).containsExactly(
                new Emitted("order-only", Topic.OPS_QUEUES, null, 0L),
                new Emitted("dual", Topic.OPS_QUEUES, null, 0L),
                new Emitted("platform", Topic.OPS_QUEUES, null, 0L));

        scheduler.advanceBy(Duration.ofSeconds(1));
        all.forEach(ch -> coalescer.offer(ch, gradingSignal));
        assertThat(emitted).containsExactly(
                new Emitted("order-only", Topic.OPS_QUEUES, null, 0L),
                new Emitted("dual", Topic.OPS_QUEUES, null, 0L),
                new Emitted("platform", Topic.OPS_QUEUES, null, 0L),
                new Emitted("grading-only", Topic.OPS_QUEUES, null, 1_000L));

        scheduler.advanceBy(Duration.ofSeconds(1));
        all.forEach(ch -> coalescer.offer(ch, orderSignal));

        scheduler.advanceBy(Duration.ofSeconds(3));
        access.staffPerms.get(dualId).remove(StaffPermissionCodes.ORDER_VIEW);

        scheduler.advanceBy(Duration.ofSeconds(10));
        assertThat(emitted.stream().filter(e -> e.channelId().equals("order-only")).map(Emitted::atMs))
                .containsExactly(0L, 15_000L);
        assertThat(emitted.stream().filter(e -> e.channelId().equals("grading-only")).map(Emitted::atMs))
                .containsExactly(1_000L);
        assertThat(emitted.stream().filter(e -> e.channelId().equals("dual")).map(Emitted::atMs))
                .containsExactly(0L, 15_000L);
        assertThat(emitted.stream().filter(e -> e.channelId().equals("platform")).map(Emitted::atMs))
                .containsExactly(0L, 15_000L);

        access.staffPerms.get(dualId).add(StaffPermissionCodes.ORDER_VIEW);
        access.staffPerms.get(dualId).add(StaffPermissionCodes.GRADING_VIEW);
        coalescer.offer(chDual, orderSignal);
        coalescer.offer(chDual, gradingSignal);
        access.staffPerms.get(dualId).clear();
        scheduler.advanceBy(Duration.ofSeconds(15));
        assertThat(emitted.stream().filter(e -> e.channelId().equals("dual")).map(Emitted::atMs))
                .containsExactly(0L, 15_000L, 15_000L);
    }

    @Test
    void singleTransactionDeduplicatesIdenticalSignalsAndPreservesDistinctAudiences() throws Exception {
        List<Signal> delivered = new CopyOnWriteArrayList<>();
        CountDownLatch twoSignals = new CountDownLatch(2);
        SignalTransport transport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                for (Signal signal : signals) {
                    delivered.add(signal);
                    twoSignals.countDown();
                }
            }

            @Override
            public void publishResync() {}
        };
        RealtimeProperties props = RealtimeProperties.defaults();
        PerfMarkSink markSink = new PerfMarkSink(
                Mockito.mock(StringRedisTemplate.class), props, new ObjectMapper());
        AfterCommitPublisher publisher = new AfterCommitPublisher(
                transport, markSink, props, Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"), ZoneOffset.UTC), null);

        try {
            UUID userA = UUID.randomUUID();
            UUID userB = UUID.randomUUID();
            Signal same = new Signal(Topic.ATTEMPT, "att-1", new Audience.Owner(userA, Realm.APP, null));
            Signal distinctAudience = new Signal(Topic.ATTEMPT, "att-1", new Audience.Owner(userB, Realm.APP, null));

            TransactionSynchronizationManager.initSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                publisher.afterCommit(same);
                publisher.afterCommit(same);
                publisher.afterCommit(same);
                publisher.afterCommit(distinctAudience);

                assertThat(delivered).isEmpty();
                for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                    sync.afterCommit();
                }
                for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                    sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
                }
            } finally {
                TransactionSynchronizationManager.setActualTransactionActive(false);
                TransactionSynchronizationManager.clearSynchronization();
            }

            assertThat(twoSignals.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(delivered).containsExactly(same, distinctAudience);
        } finally {
            publisher.destroy();
        }
    }

    private static final class InMemoryTxManager extends AbstractPlatformTransactionManager {
        private Object activeTx;

        @Override
        protected Object doGetTransaction() {
            return activeTx == null ? new Object() : activeTx;
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return activeTx != null && activeTx == transaction;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            activeTx = transaction;
        }

        @Override
        protected Object doSuspend(Object transaction) {
            Object suspended = activeTx;
            activeTx = null;
            return suspended;
        }

        @Override
        protected void doResume(Object transaction, Object suspendedResources) {
            activeTx = suspendedResources;
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {}

        @Override
        protected void doRollback(DefaultTransactionStatus status) {}

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            if (activeTx == transaction) {
                activeTx = null;
            }
        }
    }

    @Test
    void requiresNewInnerRollbackDoesNotLeakSignalsIntoOuterCommit() throws Exception {
        BlockingQueue<String> sentKeys = new LinkedBlockingQueue<>();
        AfterCommitPublisher publisher = createTestPublisher(sentKeys);
        InMemoryTxManager tm = new InMemoryTxManager();
        TransactionTemplate outer = new TransactionTemplate(tm);
        TransactionTemplate inner = new TransactionTemplate(tm);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Audience audience = new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null);

        try {
            outer.executeWithoutResult(outerStatus -> {
                publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "outer-committed", audience));
                inner.executeWithoutResult(innerStatus -> {
                    publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "inner-rolled-back", audience));
                    innerStatus.setRollbackOnly();
                });
            });
            publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "end-marker", audience));

            List<String> received = drainUntil(sentKeys, "end-marker");
            assertThat(received).containsExactly("outer-committed", "end-marker");
        } finally {
            publisher.destroy();
        }
    }

    @Test
    void requiresNewInnerCommitDeliversEvenWhenOuterRollsBackAndBothCommitEmitsPerTransaction() throws Exception {
        BlockingQueue<String> sentKeys = new LinkedBlockingQueue<>();
        AfterCommitPublisher publisher = createTestPublisher(sentKeys);
        InMemoryTxManager tm = new InMemoryTxManager();
        TransactionTemplate outer = new TransactionTemplate(tm);
        TransactionTemplate inner = new TransactionTemplate(tm);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Audience audience = new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null);

        try {
            // Direction 2: outer rolls back, inner REQUIRES_NEW commits
            outer.executeWithoutResult(outerStatus -> {
                publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "outer-rolled-back", audience));
                inner.executeWithoutResult(innerStatus ->
                        publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "inner-committed", audience)));
                outerStatus.setRollbackOnly();
            });
            publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "marker-1", audience));
            assertThat(drainUntil(sentKeys, "marker-1")).containsExactly("inner-committed", "marker-1");

            // Both commit with identical signal -> each committed transaction delivers once
            outer.executeWithoutResult(outerStatus -> {
                publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "dup-key", audience));
                inner.executeWithoutResult(innerStatus ->
                        publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "dup-key", audience)));
            });
            publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "marker-2", audience));
            assertThat(drainUntil(sentKeys, "marker-2")).containsExactly("dup-key", "dup-key", "marker-2");

            // Normal single-transaction rollback delivers nothing
            outer.executeWithoutResult(status -> {
                publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "plain-rollback", audience));
                status.setRollbackOnly();
            });
            publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "marker-3", audience));
            assertThat(drainUntil(sentKeys, "marker-3")).containsExactly("marker-3");
        } finally {
            publisher.destroy();
        }
    }

    private static AfterCommitPublisher createTestPublisher(BlockingQueue<String> sentKeys) {
        SignalTransport transport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                for (Signal signal : signals) {
                    sentKeys.offer(signal.key() != null ? signal.key() : "<null>");
                }
            }

            @Override
            public void publishResync() {}
        };
        RealtimeProperties props = RealtimeProperties.defaults();
        PerfMarkSink markSink = new PerfMarkSink(
                Mockito.mock(StringRedisTemplate.class), props, new ObjectMapper());
        return new AfterCommitPublisher(
                transport, markSink, props, Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"), ZoneOffset.UTC), null);
    }

    private static List<String> drainUntil(BlockingQueue<String> queue, String sentinel) throws InterruptedException {
        List<String> keys = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            long remMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
            String next = queue.poll(remMs, TimeUnit.MILLISECONDS);
            assertThat(next).as("timed out waiting for sentinel %s; got %s", sentinel, keys).isNotNull();
            keys.add(next);
            if (sentinel.equals(next)) {
                return keys;
            }
        }
        throw new AssertionError("Did not receive sentinel " + sentinel + "; got " + keys);
    }
}
