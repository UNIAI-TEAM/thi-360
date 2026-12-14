package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.application.AttemptSignals;
import vn.unicom.thi360.attempt.notification.JdbcAnnouncementNotificationSink;
import vn.unicom.thi360.attempt.notification.JdbcStudentNotificationWriter;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter.Kind;
import vn.unicom.thi360.attempt.spi.AnnouncementContent;
import vn.unicom.thi360.attempt.spi.AnnouncementNotificationSink;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.realtime.support.RecordingSignalSink;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Realm;

@Import(BellSignalsIT.ForwardingSinkConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.windows.default=500ms",
    "thi360.realtime.windows.ops.queues=500ms"
})
class BellSignalsIT extends AbstractRealtimeStreamIT {

    @TestConfiguration
    static class ForwardingSinkConfig {
        @Bean
        @Primary
        RecordingSignalSink recordingSignalSink(RedisSignalTransport redisTransport) {
            return new RecordingSignalSink() {
                @Override
                public void publishSignal(Signal signal) {
                    redisTransport.publishSignal(signal);
                    super.publishSignal(signal);
                }

                @Override
                public void publishResync() {
                    redisTransport.publishResync();
                    super.publishResync();
                }
            };
        }
    }

    @Autowired
    private RecordingSignalSink signalSink;

    @Autowired
    private RealtimePublisher realtimePublisher;

    @Autowired
    private StudentNotificationWriter studentNotificationWriter;

    @Autowired
    private AnnouncementNotificationSink announcementNotificationSink;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Clock clock;

    private final List<UUID> createdNotificationUsers = new ArrayList<>();

    @BeforeEach
    void clearSink() throws InterruptedException {
        drainWithBarrier();
    }

    @AfterEach
    void cleanupNotifications() {
        for (UUID userId : createdNotificationUsers) {
            jdbcTemplate.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        createdNotificationUsers.clear();
    }

    @Test
    void systemNotificationAndAnnouncementBatchEmitOnlyForNewlyInsertedRows() throws Exception {
        UUID userA = Ids.newId();
        UUID userB = Ids.newId();
        UUID userC = Ids.newId();
        createdNotificationUsers.addAll(List.of(userA, userB, userC));
        UUID attemptId = Ids.newId();

        // System notification emits 1 learner.bell to owner
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Optional<UUID> sysId = tx.execute(status -> studentNotificationWriter.record(
                userA, Kind.ESSAY_GRADED, "ESSAY_GRADED:" + attemptId, attemptId, Map.of("examName", "Đề 1")));
        assertThat(sysId).isPresent();
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.LEARNER_BELL)
                .containsExactly(new Signal(
                        Topic.LEARNER_BELL, null, new Audience.Owner(userA, Realm.APP, null)));

        // Announcement batch emits 1 learner.bell per inserted recipient
        UUID announcementId = Ids.newId();
        AnnouncementContent content = new AnnouncementContent("Thông báo mới", "Nội dung thông báo", null);
        Map<UUID, UUID> batch1 = announcementNotificationSink.insert(announcementId, content, List.of(userA, userB));
        assertThat(batch1).containsOnlyKeys(userA, userB);
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.LEARNER_BELL)
                .containsExactlyInAnyOrder(
                        new Signal(Topic.LEARNER_BELL, null, new Audience.Owner(userA, Realm.APP, null)),
                        new Signal(Topic.LEARNER_BELL, null, new Audience.Owner(userB, Realm.APP, null)));

        // Mixed batch (userA duplicate via ON CONFLICT DO NOTHING, userC new) emits ONLY for userC
        Map<UUID, UUID> batch2 = announcementNotificationSink.insert(announcementId, content, List.of(userA, userC));
        assertThat(batch2).containsOnlyKeys(userA, userC);
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.LEARNER_BELL)
                .containsExactly(new Signal(
                        Topic.LEARNER_BELL, null, new Audience.Owner(userC, Realm.APP, null)));
    }

    @Test
    void conflictDoNothingEmitsNothing() throws Exception {
        UUID userA = Ids.newId();
        createdNotificationUsers.add(userA);
        UUID attemptId = Ids.newId();
        String sourceKey = "ESSAY_GRADED:" + attemptId;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        tx.executeWithoutResult(status -> studentNotificationWriter.record(
                userA, Kind.ESSAY_GRADED, sourceKey, attemptId, Map.of("examName", "Đề 1")));
        drainWithBarrier();

        // Duplicate system notification hits ON CONFLICT DO NOTHING -> emits nothing
        Optional<UUID> duplicate = tx.execute(status -> studentNotificationWriter.record(
                userA, Kind.ESSAY_GRADED, sourceKey, attemptId, Map.of("examName", "Đề 1")));
        assertThat(duplicate).isEmpty();
        assertThat(drainWithBarrier()).filteredOn(s -> s.topic() == Topic.LEARNER_BELL).isEmpty();

        // Duplicate announcement batch for existing user hits ON CONFLICT DO NOTHING -> emits nothing
        UUID announcementId = Ids.newId();
        AnnouncementContent content = new AnnouncementContent("Thông báo trùng", "Nội dung", null);
        announcementNotificationSink.insert(announcementId, content, List.of(userA));
        drainWithBarrier();

        announcementNotificationSink.insert(announcementId, content, List.of(userA));
        assertThat(drainWithBarrier()).filteredOn(s -> s.topic() == Topic.LEARNER_BELL).isEmpty();
    }

    @Test
    void publishErrorDoesNotFailNotificationBatch() {
        UUID userA = Ids.newId();
        UUID userB = Ids.newId();
        createdNotificationUsers.addAll(List.of(userA, userB));
        AttemptSignals failingSignals = new AttemptSignals(signal -> {
            throw new RuntimeException("simulated realtime publish failure");
        });

        JdbcAnnouncementNotificationSink sink = new JdbcAnnouncementNotificationSink(
                jdbcTemplate, objectMapper, clock, List.of(), failingSignals);
        JdbcStudentNotificationWriter writer = new JdbcStudentNotificationWriter(
                jdbcTemplate, objectMapper, clock, List.of(), failingSignals);

        UUID announcementId = Ids.newId();
        Map<UUID, UUID> inserted = sink.insert(
                announcementId, new AnnouncementContent("Thông báo", "Nội dung", null), List.of(userA, userB));
        assertThat(inserted).containsOnlyKeys(userA, userB);

        UUID attemptId = Ids.newId();
        Optional<UUID> sysId = new TransactionTemplate(transactionManager)
                .execute(status -> writer.record(
                        userA, Kind.ESSAY_GRADED, "FAIL_PUB:" + attemptId, attemptId, Map.of("examName", "Đề lỗi phát")));
        assertThat(sysId).isPresent();

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE user_id IN (?, ?)",
                Integer.class,
                userA,
                userB);
        assertThat(count).isEqualTo(3);
    }

    @Test
    void rollbackEmitsNothing() throws Exception {
        UUID userId = Ids.newId();
        createdNotificationUsers.add(userId);
        UUID attemptId = Ids.newId();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            studentNotificationWriter.record(
                    userId, Kind.APPEAL_APPROVED, "ROLLBACK:" + attemptId, attemptId, Map.of("examName", "Đề rollback"));
            status.setRollbackOnly();
        });

        assertThat(drainWithBarrier()).filteredOn(s -> s.topic() == Topic.LEARNER_BELL).isEmpty();
    }

    @Test
    void realStreamRecipients() throws Exception {
        LiveSession learnerA = provisionLearnerAndLogin("rt.stream.bell.a");
        LiveSession learnerB = provisionLearnerAndLogin("rt.stream.bell.b");
        createdNotificationUsers.addAll(List.of(learnerA.userId(), learnerB.userId()));

        try (var connA = openAndAwaitReady("/api/v1/me/events", learnerA.cookieHeader());
                var connB = openAndAwaitReady("/api/v1/me/events", learnerB.cookieHeader())) {

            // 1. Real learner.bell reaches only inserted recipient over Redis pub/sub
            assertRecipients(
                    () -> announcementNotificationSink.insert(
                            Ids.newId(),
                            new AnnouncementContent("Thông báo trực tiếp", "Nội dung", null),
                            List.of(learnerA.userId())),
                    Topic.LEARNER_BELL,
                    null,
                    List.of(connA),
                    List.of(connB));

            // 2. QC-1 mid-window learner account lock blocks trailing learner.bell frame
            Thread.sleep(600);
            announcementNotificationSink.insert(
                    Ids.newId(),
                    new AnnouncementContent("Tin 1", "Mở cửa sổ", null),
                    List.of(learnerA.userId()));
            RealtimeStreamClient.SseFrame leading = connA.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(leading).isNotNull();
            assertThat(leading.event()).isEqualTo("learner.bell");

            announcementNotificationSink.insert(
                    Ids.newId(),
                    new AnnouncementContent("Tin 2", "Trong cửa sổ", null),
                    List.of(learnerA.userId()));
            jdbcTemplate.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", learnerA.userId());

            assertThat(connA.pollNonPingFrame(Duration.ofMillis(900))).isNull();
        }
    }

    private List<Signal> drainWithBarrier() throws InterruptedException {
        Signal sentinel = new Signal(
                Topic.AUDIT_FEED,
                "barrier-" + UUID.randomUUID(),
                new Audience.Staff(Set.of(StaffPermissionCodes.AUDIT_VIEW), null));
        realtimePublisher.afterCommit(sentinel);
        List<Signal> collected = new ArrayList<>();
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            Signal next = signalSink.awaitNext(Duration.ofSeconds(5));
            if (next.equals(sentinel)) {
                return collected;
            }
            collected.add(next);
        }
        throw new AssertionError("Barrier sentinel did not arrive in time");
    }
}
