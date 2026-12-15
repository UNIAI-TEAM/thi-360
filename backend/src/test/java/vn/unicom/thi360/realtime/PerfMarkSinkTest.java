package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.perf.PerfMarkSink;
import vn.unicom.thi360.realtime.publish.AfterCommitPublisher;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.security.Realm;

class PerfMarkSinkTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void disabledByDefaultDoesNotTouchRedis() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RealtimeProperties props = RealtimeProperties.defaults();
        PerfMarkSink sink = new PerfMarkSink(redis, props, objectMapper);

        assertThat(sink.isEnabled()).isFalse();
        sink.recordBatch(List.of(new PerfMarkSink.Mark(
                new Signal(Topic.LEARNER_BELL, null, new Audience.Owner(UUID.randomUUID(), Realm.APP, null)),
                Instant.parse("2026-12-13T10:00:00Z"))));

        verify(redis, never()).opsForList();
    }

    @Test
    void enabledWritesMarkViaPublishWorkerWithCallbackCommitAtAndNoFrameContent() throws Exception {
        @SuppressWarnings("unchecked")
        ListOperations<String, String> listOps = mock(ListOperations.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForList()).thenReturn(listOps);

        List<String> written = new CopyOnWriteArrayList<>();
        CountDownLatch workerEnteredTransport = new CountDownLatch(1);
        CountDownLatch releaseTransport = new CountDownLatch(1);
        CountDownLatch marksDone = new CountDownLatch(3);

        when(listOps.rightPushAll(eq(PerfMarkSink.REDIS_KEY), anyCollection())).thenAnswer(inv -> {
            Collection<String> batch = inv.getArgument(1);
            written.addAll(batch);
            for (int i = 0; i < batch.size(); i++) {
                marksDone.countDown();
            }
            return (long) written.size();
        });

        SignalTransport blockingTransport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                workerEnteredTransport.countDown();
                try {
                    releaseTransport.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public void publishResync() {}
        };

        RealtimeProperties props = new RealtimeProperties(
                null, null, 0, null, 100, null, new RealtimeProperties.PerfMarks(true));
        PerfMarkSink sink = new PerfMarkSink(redis, props, objectMapper);
        Instant commitInstant = Instant.parse("2026-12-13T10:15:30.123Z");
        AtomicReference<Instant> clockNow = new AtomicReference<>(commitInstant);
        Clock mutableTestClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return clockNow.get();
            }
        };

        AfterCommitPublisher publisher = new AfterCommitPublisher(
                blockingTransport, sink, props, mutableTestClock, null);

        try {
            UUID ownerId = UUID.randomUUID();
            Signal ownerSignal = new Signal(Topic.ATTEMPT, "att-77", new Audience.Owner(ownerId, Realm.APP, null));
            Signal keyedStaff = new Signal(
                    Topic.ADMIN_EXAM_CHECK, "run-9", new Audience.Staff(Set.of(StaffPermissionCodes.EXAM_VIEW), null));
            Signal keylessStaff = new Signal(
                    Topic.OPS_QUEUES, null, new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null));

            TransactionSynchronizationManager.initSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                publisher.afterCommit(ownerSignal);
                publisher.afterCommit(keyedStaff);
                publisher.afterCommit(keylessStaff);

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

            assertThat(workerEnteredTransport.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(written).isEmpty();
            clockNow.set(commitInstant.plusSeconds(30));
            releaseTransport.countDown();

            assertThat(marksDone.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(written).hasSize(3);

            JsonNode m1 = objectMapper.readTree(written.get(0));
            assertThat(m1.fieldNames()).toIterable().containsExactlyInAnyOrder("topic", "matchKey", "commitAt");
            assertThat(m1.get("topic").asText()).isEqualTo("attempt");
            assertThat(m1.get("matchKey").asText()).isEqualTo(ownerId.toString());
            assertThat(m1.get("commitAt").asLong()).isEqualTo(commitInstant.toEpochMilli());

            JsonNode m2 = objectMapper.readTree(written.get(1));
            assertThat(m2.get("topic").asText()).isEqualTo("admin.exam-check");
            assertThat(m2.get("matchKey").asText()).isEqualTo("run-9");
            assertThat(m2.get("commitAt").asLong()).isEqualTo(commitInstant.toEpochMilli());

            JsonNode m3 = objectMapper.readTree(written.get(2));
            assertThat(m3.get("topic").asText()).isEqualTo("ops.queues");
            assertThat(m3.get("matchKey").asText()).isEmpty();
            assertThat(m3.get("commitAt").asLong()).isEqualTo(commitInstant.toEpochMilli());
        } finally {
            publisher.destroy();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordBatchWritesMultipleMarksInSingleRightPushAll() throws Exception {
        ListOperations<String, String> listOps = mock(ListOperations.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForList()).thenReturn(listOps);

        List<List<String>> pushedBatches = new ArrayList<>();
        when(listOps.rightPushAll(eq(PerfMarkSink.REDIS_KEY), anyCollection())).thenAnswer(inv -> {
            Collection<String> values = inv.getArgument(1);
            pushedBatches.add(List.copyOf(values));
            return (long) values.size();
        });

        RealtimeProperties props = new RealtimeProperties(
                null, null, 0, null, 100, null, new RealtimeProperties.PerfMarks(true));
        PerfMarkSink sink = new PerfMarkSink(redis, props, objectMapper);

        UUID ownerId = UUID.randomUUID();
        Instant t1 = Instant.parse("2026-12-16T04:10:00.100Z");
        Instant t2 = Instant.parse("2026-12-16T04:10:00.200Z");
        Instant t3 = Instant.parse("2026-12-16T04:10:00.300Z");

        sink.recordBatch(List.of(
                new PerfMarkSink.Mark(
                        new Signal(Topic.LEARNER_BELL, null, new Audience.Owner(ownerId, Realm.APP, null)), t1),
                new PerfMarkSink.Mark(
                        new Signal(
                                Topic.DESK_TICKETS,
                                "tk-12",
                                new Audience.Staff(Set.of(StaffPermissionCodes.SUPPORT_VIEW), null)),
                        t2),
                new PerfMarkSink.Mark(
                        new Signal(
                                Topic.OPS_QUEUES,
                                null,
                                new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null)),
                        t3)));

        verify(listOps, times(1)).rightPushAll(eq(PerfMarkSink.REDIS_KEY), anyCollection());
        verify(listOps, never()).rightPush(anyString(), anyString());
        assertThat(pushedBatches).hasSize(1);
        List<String> marks = pushedBatches.getFirst();
        assertThat(marks).hasSize(3);

        JsonNode n1 = objectMapper.readTree(marks.get(0));
        assertThat(n1.get("topic").asText()).isEqualTo("learner.bell");
        assertThat(n1.get("matchKey").asText()).isEqualTo(ownerId.toString());
        assertThat(n1.get("commitAt").asLong()).isEqualTo(t1.toEpochMilli());

        JsonNode n2 = objectMapper.readTree(marks.get(1));
        assertThat(n2.get("topic").asText()).isEqualTo("desk.tickets");
        assertThat(n2.get("matchKey").asText()).isEqualTo("tk-12");
        assertThat(n2.get("commitAt").asLong()).isEqualTo(t2.toEpochMilli());

        JsonNode n3 = objectMapper.readTree(marks.get(2));
        assertThat(n3.get("topic").asText()).isEqualTo("ops.queues");
        assertThat(n3.get("matchKey").asText()).isEmpty();
        assertThat(n3.get("commitAt").asLong()).isEqualTo(t3.toEpochMilli());
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordBatchSkipsBrokenEntryWithoutDroppingValidMarks() throws Exception {
        ListOperations<String, String> listOps = mock(ListOperations.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForList()).thenReturn(listOps);

        List<String> pushed = new ArrayList<>();
        when(listOps.rightPushAll(eq(PerfMarkSink.REDIS_KEY), anyCollection())).thenAnswer(inv -> {
            Collection<String> values = inv.getArgument(1);
            pushed.addAll(values);
            return (long) values.size();
        });

        ObjectMapper flakyMapper = new ObjectMapper() {
            @Override
            public String writeValueAsString(Object value) throws JsonProcessingException {
                if (value instanceof JsonNode node && "bad-key".equals(node.path("matchKey").asText())) {
                    throw new JsonProcessingException("Simulated mark encoding error") {};
                }
                return super.writeValueAsString(value);
            }
        };

        RealtimeProperties props = new RealtimeProperties(
                null, null, 0, null, 100, null, new RealtimeProperties.PerfMarks(true));
        PerfMarkSink sink = new PerfMarkSink(redis, props, flakyMapper);

        Instant now = Instant.parse("2026-12-16T04:11:00Z");
        Audience staff = new Audience.Staff(Set.of(StaffPermissionCodes.SUPPORT_VIEW), null);
        sink.recordBatch(List.of(
                new PerfMarkSink.Mark(new Signal(Topic.DESK_TICKETS, "good-1", staff), now),
                new PerfMarkSink.Mark(new Signal(Topic.DESK_TICKETS, "bad-key", staff), now),
                new PerfMarkSink.Mark(new Signal(Topic.DESK_TICKETS, "good-2", staff), now)));

        verify(listOps, times(1)).rightPushAll(eq(PerfMarkSink.REDIS_KEY), anyCollection());
        assertThat(pushed).hasSize(2);
        assertThat(objectMapper.readTree(pushed.get(0)).get("matchKey").asText()).isEqualTo("good-1");
        assertThat(objectMapper.readTree(pushed.get(1)).get("matchKey").asText()).isEqualTo("good-2");
    }
}
