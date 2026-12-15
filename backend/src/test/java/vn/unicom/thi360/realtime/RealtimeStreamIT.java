package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
import vn.unicom.thi360.shared.security.PrincipalKeyProperties;
import vn.unicom.thi360.shared.security.PrincipalTag;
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

    @Autowired
    private PrincipalKeyProperties principalKeyProperties;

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
        CountDownLatch resyncPublishedLatch = new CountDownLatch(1);
        CountDownLatch twoSignalsPublished = new CountDownLatch(2);
        AtomicBoolean blockFirst = new AtomicBoolean(true);
        AtomicInteger resyncPublishedCount = new AtomicInteger();

        SignalTransport latchedTransport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                if (blockFirst.compareAndSet(true, false)) {
                    entered.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }
                redisSignalTransport.publishSignals(signals);
                for (int i = 0; i < signals.size(); i++) {
                    twoSignalsPublished.countDown();
                }
            }

            @Override
            public void publishResync() {
                resyncPublishedCount.incrementAndGet();
                redisSignalTransport.publishResync();
                resyncPublishedLatch.countDown();
            }
        };

        RealtimeProperties tinyQueueProps = new RealtimeProperties(
                null, null, 0, null, 1, null, null);
        AfterCommitPublisher tinyPublisher = new AfterCommitPublisher(
                latchedTransport, perfMarkSink, tinyQueueProps, clock, null);

        try (var learnerConn = openAndAwaitReady("/api/v1/me/events", learner.cookieHeader());
                var staffConn = openAndAwaitReady("/api/v1/admin/events", staff.cookieHeader())) {

            Audience owner = new Audience.Owner(learner.userId(), Realm.APP, null);
            Audience staffAudience = new Audience.Staff(Set.of(StaffPermissionCodes.SUPPORT_VIEW), null);
            tinyPublisher.afterCommit(new Signal(Topic.LEARNER_BELL, null, owner));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            tinyPublisher.afterCommit(new Signal(Topic.LEARNER_BELL, null, owner));
            tinyPublisher.afterCommit(new Signal(Topic.LEARNER_BELL, null, owner));
            tinyPublisher.afterCommit(new Signal(Topic.LEARNER_BELL, null, owner));
            assertThat(tinyPublisher.droppedCount()).isEqualTo(2L);

            release.countDown();
            assertThat(twoSignalsPublished.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(resyncPublishedLatch.await(5, TimeUnit.SECONDS)).isTrue();

            // Send trailing sentinel signals so we drain all frames produced by the overflow batch
            // and verify each channel received EXACTLY one resync frame.
            realtimePublisher.afterCommit(new Signal(Topic.ATTEMPT, "after-resync-learner", owner));
            realtimePublisher.afterCommit(new Signal(Topic.DESK_TICKETS, "after-resync-staff", staffAudience));

            List<RealtimeStreamClient.SseFrame> learnerFrames =
                    collectNonPingFramesUntil(learnerConn, "attempt", "after-resync-learner", Duration.ofSeconds(5));
            List<RealtimeStreamClient.SseFrame> learnerResyncs = learnerFrames.stream()
                    .filter(f -> "resync".equals(f.event()))
                    .toList();
            assertThat(learnerResyncs)
                    .as("learner channel must receive exactly one resync frame; got %s", learnerFrames)
                    .hasSize(1);
            assertThat(learnerResyncs.getFirst().rawData()).isEqualTo("{}");
            assertThat(learnerResyncs.getFirst().id()).isNull();

            List<RealtimeStreamClient.SseFrame> staffFrames =
                    collectNonPingFramesUntil(staffConn, "desk.tickets", "after-resync-staff", Duration.ofSeconds(5));
            List<RealtimeStreamClient.SseFrame> staffResyncs = staffFrames.stream()
                    .filter(f -> "resync".equals(f.event()))
                    .toList();
            assertThat(staffResyncs)
                    .as("staff channel must receive exactly one resync frame; got %s", staffFrames)
                    .hasSize(1);
            assertThat(staffResyncs.getFirst().rawData()).isEqualTo("{}");
            assertThat(staffResyncs.getFirst().id()).isNull();
            assertThat(resyncPublishedCount.get())
                    .as("publisher must emit exactly one resync for the overflow batch")
                    .isEqualTo(1);
        } finally {
            tinyPublisher.destroy();
        }
    }

    @Test
    void streamsIncludePrincipalHeaderAcrossSessionsAndRealms() throws Exception {
        LiveSession learnerSession1 = provisionLearnerAndLogin("rt.principal.learner");
        LiveSession learnerSession2 = loginWeb(learnerSession1.username(), TEST_PASSWORD);
        LiveSession staff = provisionStaffAndLogin("rt.principal.staff", StaffPermissionCodes.ORDER_VIEW);
        LiveSession platformAdmin = loginPlatformAdmin();

        byte[] key = principalKeyProperties.keyBytes();
        String expectedLearnerTag = PrincipalTag.of(Realm.APP, learnerSession1.userId(), key).value();
        String expectedStaffTag = PrincipalTag.of(Realm.APP, staff.userId(), key).value();
        String expectedPlatformTag = PrincipalTag.of(Realm.MASTER, platformAdmin.userId(), key).value();

        try (var learnerConn1 = openAndAwaitReady("/api/v1/me/events", learnerSession1.cookieHeader());
                var learnerConn2 = openAndAwaitReady("/api/v1/me/events", learnerSession2.cookieHeader());
                var staffConn = openAndAwaitReady("/api/v1/admin/events", staff.cookieHeader());
                var platformConn = openAndAwaitReady("/api/v1/admin/events", platformAdmin.cookieHeader())) {

            String headerLearner1 = learnerConn1.headers().firstValue(PrincipalTag.HEADER_NAME).orElse(null);
            String headerLearner2 = learnerConn2.headers().firstValue(PrincipalTag.HEADER_NAME).orElse(null);
            String headerStaff = staffConn.headers().firstValue(PrincipalTag.HEADER_NAME).orElse(null);
            String headerPlatform = platformConn.headers().firstValue(PrincipalTag.HEADER_NAME).orElse(null);

            assertThat(headerLearner1)
                    .isEqualTo(expectedLearnerTag)
                    .isEqualTo(headerLearner2)
                    .doesNotContainIgnoringCase(learnerSession1.userId().toString());
            assertThat(headerStaff)
                    .isEqualTo(expectedStaffTag)
                    .isNotEqualTo(headerLearner1)
                    .doesNotContainIgnoringCase(staff.userId().toString());
            assertThat(headerPlatform)
                    .isEqualTo(expectedPlatformTag)
                    .isNotEqualTo(PrincipalTag.of(Realm.APP, platformAdmin.userId(), key).value())
                    .doesNotContainIgnoringCase(platformAdmin.userId().toString());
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

    private static List<RealtimeStreamClient.SseFrame> collectNonPingFramesUntil(
            RealtimeStreamClient.StreamConnection conn, String sentinelEvent, String sentinelKey, Duration timeout)
            throws InterruptedException {
        List<RealtimeStreamClient.SseFrame> frames = new ArrayList<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            long remMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
            RealtimeStreamClient.SseFrame frame = conn.nextNonPingFrame(Duration.ofMillis(remMs));
            assertThat(frame)
                    .as("timed out waiting for %s(%s); received %s", sentinelEvent, sentinelKey, frames)
                    .isNotNull();
            frames.add(frame);
            if (sentinelEvent.equals(frame.event()) && sentinelKey.equals(frame.key())) {
                return frames;
            }
        }
        throw new AssertionError("Did not receive sentinel " + sentinelEvent + "(" + sentinelKey + "); got " + frames);
    }
}
