package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.perf.PerfMarkSink;
import vn.unicom.thi360.realtime.publish.AfterCommitPublisher;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.web.TraceIdFilter;

@ExtendWith(OutputCaptureExtension.class)
class RealtimeStreamIT extends AbstractRealtimeStreamIT {

    @Autowired
    private RealtimePublisher realtimePublisher;

    @Autowired
    private RedisSignalTransport redisSignalTransport;

    @Autowired
    private PerfMarkSink perfMarkSink;

    @Autowired
    private Clock clock;

    @Test
    void headersFramesAndAccessLogsFollowContractWithoutTokenOrSid(CapturedOutput output) throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.stream.learner");
        LiveSession staff = provisionStaffAndLogin("rt.stream.staff", StaffPermissionCodes.ORDER_VIEW);

        String okTrace = "rt-open-ok-1";
        Map<String, String> learnerHeaders = Map.of(
                "Cookie", learner.cookieHeader().get("Cookie"),
                TraceIdFilter.REQUEST_ID_HEADER, okTrace);

        try (var learnerConn = openAndAwaitReady("/api/v1/me/events", learnerHeaders);
                var staffConn = openAndAwaitReady("/api/v1/admin/events", staff.cookieHeader())) {

            assertSseHeaders(learnerConn);
            assertSseHeaders(staffConn);

            realtimePublisher.afterCommit(new Signal(
                    Topic.ATTEMPT, "att-99", new Audience.Owner(learner.userId(), Realm.APP, null)));
            RealtimeStreamClient.SseFrame keyedFrame = learnerConn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(keyedFrame).isNotNull();
            assertThat(keyedFrame.event()).isEqualTo("attempt");
            assertThat(keyedFrame.id()).isNull();
            assertThat(keyedFrame.dataJson().fieldNames()).toIterable().containsExactly("key");
            assertThat(keyedFrame.key()).isEqualTo("att-99");

            realtimePublisher.afterCommit(new Signal(
                    Topic.OPS_QUEUES, null, new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null)));
            RealtimeStreamClient.SseFrame keylessFrame = staffConn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(keylessFrame).isNotNull();
            assertThat(keylessFrame.event()).isEqualTo("ops.queues");
            assertThat(keylessFrame.id()).isNull();
            assertThat(keylessFrame.rawData()).isEqualTo("{}");
        }

        String deniedTrace = "rt-open-denied-1";
        Map<String, String> deniedHeaders = Map.of(
                "Cookie", learner.cookieHeader().get("Cookie"),
                TraceIdFilter.REQUEST_ID_HEADER, deniedTrace);
        assertThat(streamClient().probe("/api/v1/admin/events", deniedHeaders).status()).isEqualTo(403);

        List<String> okLines = output.getOut().lines()
                .filter(l -> l.contains("thi360.access") && l.contains("trace=" + okTrace))
                .toList();
        assertThat(okLines).hasSize(1);
        assertThat(okLines.getFirst())
                .contains("GET /api/v1/me/events")
                .contains("status=\"200\"")
                .doesNotContain(learner.accessToken())
                .doesNotContain(learner.sid());

        List<String> deniedLines = output.getOut().lines()
                .filter(l -> l.contains("thi360.access") && l.contains("trace=" + deniedTrace))
                .toList();
        assertThat(deniedLines).hasSize(1);
        assertThat(deniedLines.getFirst())
                .contains("GET /api/v1/admin/events")
                .contains("status=\"403\"")
                .doesNotContain(learner.accessToken())
                .doesNotContain(learner.sid());
    }

    @Test
    void publishQueueOverflowEmitsSingleResyncFrameToAllOpenChannels() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.resync.learner");
        LiveSession staff = provisionStaffAndLogin("rt.resync.staff", StaffPermissionCodes.SUPPORT_VIEW);

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean blockFirst = new AtomicBoolean(true);

        SignalTransport latchedTransport = new SignalTransport() {
            @Override
            public void publishSignal(Signal signal) {
                if (blockFirst.compareAndSet(true, false)) {
                    entered.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }
                redisSignalTransport.publishSignal(signal);
            }

            @Override
            public void publishResync() {
                redisSignalTransport.publishResync();
            }
        };

        RealtimeProperties tinyQueueProps = new RealtimeProperties(
                null, null, 0, null, 1, null, null);
        AfterCommitPublisher tinyPublisher = new AfterCommitPublisher(
                latchedTransport, perfMarkSink, tinyQueueProps, clock, null);

        try (var learnerConn = openAndAwaitReady("/api/v1/me/events", learner.cookieHeader());
                var staffConn = openAndAwaitReady("/api/v1/admin/events", staff.cookieHeader())) {

            Audience owner = new Audience.Owner(learner.userId(), Realm.APP, null);
            tinyPublisher.afterCommit(new Signal(Topic.LEARNER_BELL, null, owner));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            tinyPublisher.afterCommit(new Signal(Topic.LEARNER_BELL, null, owner));
            tinyPublisher.afterCommit(new Signal(Topic.LEARNER_BELL, null, owner));
            tinyPublisher.afterCommit(new Signal(Topic.LEARNER_BELL, null, owner));
            assertThat(tinyPublisher.droppedCount()).isGreaterThanOrEqualTo(2);

            release.countDown();

            RealtimeStreamClient.SseFrame learnerResync = awaitEvent(learnerConn, "resync", Duration.ofSeconds(5));
            assertThat(learnerResync).isNotNull();
            assertThat(learnerResync.rawData()).isEqualTo("{}");
            assertThat(learnerResync.id()).isNull();

            RealtimeStreamClient.SseFrame staffResync = awaitEvent(staffConn, "resync", Duration.ofSeconds(5));
            assertThat(staffResync).isNotNull();
            assertThat(staffResync.rawData()).isEqualTo("{}");
            assertThat(staffResync.id()).isNull();
        } finally {
            tinyPublisher.destroy();
        }
    }

    private static void assertSseHeaders(RealtimeStreamClient.StreamConnection conn) {
        assertThat(conn.headers().firstValue("Content-Type").orElse(""))
                .startsWith("text/event-stream");
        assertThat(conn.headers().firstValue("Cache-Control").orElse(""))
                .isEqualTo("private, no-store");
        assertThat(conn.headers().firstValue("X-Accel-Buffering").orElse(""))
                .isEqualTo("no");
    }

    private static RealtimeStreamClient.SseFrame awaitEvent(
            RealtimeStreamClient.StreamConnection conn, String eventName, Duration timeout)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            long remMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
            RealtimeStreamClient.SseFrame frame = conn.nextNonPingFrame(Duration.ofMillis(remMs));
            if (frame == null) {
                return null;
            }
            if (eventName.equals(frame.event())) {
                return frame;
            }
        }
        return null;
    }
}
