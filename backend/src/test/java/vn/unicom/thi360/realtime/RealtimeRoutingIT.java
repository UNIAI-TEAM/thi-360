package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.ResourceAccess;
import vn.unicom.thi360.realtime.spi.ResourceRef;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.shared.security.Realm;

@Import(RealtimeRoutingIT.TestResourceAccessConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.windows.default=250ms",
    "thi360.realtime.windows.ops.queues=700ms"
})
class RealtimeRoutingIT extends AbstractRealtimeStreamIT {

    @TestConfiguration
    static class TestResourceAccessConfig {
        @Bean
        TestDocResourceAccess testDocResourceAccess() {
            return new TestDocResourceAccess();
        }
    }

    static class TestDocResourceAccess implements ResourceAccess {
        final Set<String> allowedPairs = ConcurrentHashMap.newKeySet();

        void allow(UUID principalId, String docId) {
            allowedPairs.add(principalId + ":" + docId);
        }

        void revoke(UUID principalId, String docId) {
            allowedPairs.remove(principalId + ":" + docId);
        }

        void clear() {
            allowedPairs.clear();
        }

        @Override
        public String kind() {
            return "test-doc";
        }

        @Override
        public boolean canRead(UUID principalId, Realm realm, String sessionId, String id) {
            return realm == Realm.MASTER || allowedPairs.contains(principalId + ":" + id);
        }
    }

    @Autowired
    private RealtimePublisher realtimePublisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TestDocResourceAccess docResourceAccess;

    @BeforeEach
    void resetDocAccess() {
        docResourceAccess.clear();
    }

    @Test
    void ownerAndStaffRoutingRespectsResourceAccessPlatformAdminAndRollback() throws Exception {
        LiveSession learnerA = provisionLearnerAndLogin("rt.route.la");
        LiveSession learnerB = provisionLearnerAndLogin("rt.route.lb");
        LiveSession staffOrder = provisionStaffAndLogin("rt.route.order", StaffPermissionCodes.ORDER_VIEW);
        LiveSession staffAudit = provisionStaffAndLogin("rt.route.audit", StaffPermissionCodes.AUDIT_VIEW);
        LiveSession platform = loginPlatformAdmin();

        try (var connA = openAndAwaitReady("/api/v1/me/events", learnerA.cookieHeader());
                var connB = openAndAwaitReady("/api/v1/me/events", learnerB.cookieHeader());
                var connOrder = openAndAwaitReady("/api/v1/admin/events", staffOrder.cookieHeader());
                var connAudit = openAndAwaitReady("/api/v1/admin/events", staffAudit.cookieHeader());
                var connPlatform = openAndAwaitReady("/api/v1/admin/events", platform.cookieHeader())) {

            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.executeWithoutResult(status -> {
                realtimePublisher.afterCommit(new Signal(
                        Topic.ATTEMPT, "rolled-back", new Audience.Owner(learnerA.userId(), Realm.APP, null)));
                status.setRollbackOnly();
            });
            assertThat(connA.pollNonPingFrame(Duration.ofMillis(300))).isNull();

            assertRecipients(
                    () -> tx.executeWithoutResult(status -> realtimePublisher.afterCommit(new Signal(
                            Topic.ATTEMPT, "att-1", new Audience.Owner(learnerA.userId(), Realm.APP, null)))),
                    Topic.ATTEMPT,
                    "att-1",
                    List.of(connA),
                    List.of(connB, connOrder, connPlatform));

            docResourceAccess.allow(learnerA.userId(), "doc-42");
            assertRecipients(
                    () -> realtimePublisher.afterCommit(new Signal(
                            Topic.SUPPORT_THREAD,
                            "doc-42",
                            new Audience.Owner(learnerA.userId(), Realm.APP, new ResourceRef("test-doc", "doc-42")))),
                    Topic.SUPPORT_THREAD,
                    "doc-42",
                    List.of(connA),
                    List.of(connB, connPlatform));

            docResourceAccess.revoke(learnerA.userId(), "doc-42");
            realtimePublisher.afterCommit(new Signal(
                    Topic.SUPPORT_THREAD,
                    "doc-43",
                    new Audience.Owner(learnerA.userId(), Realm.APP, new ResourceRef("test-doc", "doc-43"))));
            assertThat(connA.pollNonPingFrame(Duration.ofMillis(350))).isNull();

            assertRecipients(
                    () -> realtimePublisher.afterCommit(new Signal(
                            Topic.OPS_QUEUES,
                            null,
                            new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null))),
                    Topic.OPS_QUEUES,
                    null,
                    List.of(connOrder, connPlatform),
                    List.of(connAudit, connA));
        }
    }

    @Test
    void revokingPermissionInDbMidCoalescingWindowBlocksTrailingFrameEvenWithStaleSnapshot() throws Exception {
        LiveSession staff = provisionStaffAndLogin("rt.route.revoke", StaffPermissionCodes.ORDER_VIEW);
        try (var conn = openAndAwaitReady("/api/v1/admin/events", staff.cookieHeader())) {
            Audience orderAudience = new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null);

            realtimePublisher.afterCommit(new Signal(Topic.OPS_QUEUES, null, orderAudience));
            RealtimeStreamClient.SseFrame first = conn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(first).isNotNull();
            assertThat(first.event()).isEqualTo("ops.queues");

            realtimePublisher.afterCommit(new Signal(Topic.OPS_QUEUES, null, orderAudience));
            revokeDirectPermission(staff.userId(), StaffPermissionCodes.ORDER_VIEW);

            assertThat(conn.pollNonPingFrame(Duration.ofMillis(1100))).isNull();
        }
    }

    @Test
    void requiresNewTransactionIsolationMatchesCommitAndRollbackOverRealDbAndBus() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.route.reqnew");
        TransactionTemplate outerTx = new TransactionTemplate(transactionManager);
        TransactionTemplate innerTx = new TransactionTemplate(transactionManager);
        innerTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Audience owner = new Audience.Owner(learner.userId(), Realm.APP, null);

        try (var conn = openAndAwaitReady("/api/v1/me/events", learner.cookieHeader())) {
            // Outer commits, inner REQUIRES_NEW rolls back -> only outer-ok delivered
            outerTx.executeWithoutResult(outerStatus -> {
                realtimePublisher.afterCommit(new Signal(Topic.ATTEMPT, "outer-ok", owner));
                innerTx.executeWithoutResult(innerStatus -> {
                    realtimePublisher.afterCommit(new Signal(Topic.ATTEMPT, "inner-rb", owner));
                    innerStatus.setRollbackOnly();
                });
            });
            List<String> batch1 = collectAttemptKeysUntilAllSeen(conn, Set.of("outer-ok"));
            realtimePublisher.afterCommit(new Signal(Topic.ATTEMPT, "sentinel-1", owner));
            batch1.addAll(collectAttemptKeysUntilAllSeen(conn, Set.of("sentinel-1")));
            assertThat(batch1).containsExactly("outer-ok", "sentinel-1");

            // Outer rolls back, inner REQUIRES_NEW commits -> only inner-ok delivered
            outerTx.executeWithoutResult(outerStatus -> {
                realtimePublisher.afterCommit(new Signal(Topic.ATTEMPT, "outer-rb", owner));
                innerTx.executeWithoutResult(innerStatus ->
                        realtimePublisher.afterCommit(new Signal(Topic.ATTEMPT, "inner-ok", owner)));
                outerStatus.setRollbackOnly();
            });
            List<String> batch2 = collectAttemptKeysUntilAllSeen(conn, Set.of("inner-ok"));
            realtimePublisher.afterCommit(new Signal(Topic.ATTEMPT, "sentinel-2", owner));
            batch2.addAll(collectAttemptKeysUntilAllSeen(conn, Set.of("sentinel-2")));
            assertThat(batch2).containsExactly("inner-ok", "sentinel-2");
        }
    }

    private static List<String> collectAttemptKeysUntilAllSeen(
            RealtimeStreamClient.StreamConnection conn, Set<String> requiredKeys) throws InterruptedException {
        List<String> keys = new ArrayList<>();
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            long remMs = Math.max(1L, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
            RealtimeStreamClient.SseFrame frame = conn.nextNonPingFrame(Duration.ofMillis(remMs));
            assertThat(frame).as("expected frame for %s; got %s", requiredKeys, keys).isNotNull();
            if ("attempt".equals(frame.event())) {
                keys.add(frame.key());
                if (keys.containsAll(requiredKeys)) {
                    return keys;
                }
            }
        }
        throw new AssertionError("Did not receive " + requiredKeys + "; got " + keys);
    }
}
