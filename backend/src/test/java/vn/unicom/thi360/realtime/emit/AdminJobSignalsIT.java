package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
import vn.unicom.thi360.exam.application.ExamCheckJobStore;
import vn.unicom.thi360.exam.application.ExamCheckResultStore;
import vn.unicom.thi360.exam.application.ExamCheckScope;
import vn.unicom.thi360.exam.realtime.ExamCheckKeyAccess;
import vn.unicom.thi360.identity.application.ImportBatchProcessorJob;
import vn.unicom.thi360.identity.domain.ImportBatch;
import vn.unicom.thi360.identity.domain.ImportBatchStatus;
import vn.unicom.thi360.identity.domain.ImportRow;
import vn.unicom.thi360.identity.domain.ImportRowRaw;
import vn.unicom.thi360.identity.infrastructure.ImportBatchRepository;
import vn.unicom.thi360.identity.infrastructure.ImportRowRepository;
import vn.unicom.thi360.identity.realtime.ImportBatchKeyAccess;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.channel.ChannelTimers;
import vn.unicom.thi360.realtime.channel.FrameWriter;
import vn.unicom.thi360.realtime.channel.RecipientPolicy;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.ResourceRef;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.realtime.support.RecordingSignalSink;
import vn.unicom.thi360.shared.ids.Ids;

@Import(AdminJobSignalsIT.TransportConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.windows.default=1500ms"
})
class AdminJobSignalsIT extends AbstractRealtimeStreamIT {

    @TestConfiguration
    static class TransportConfig {
        @Bean
        RecordingSignalSink adminJobSignalSink() {
            return new RecordingSignalSink();
        }

        @Bean
        @Primary
        SignalTransport adminJobForwardingTransport(
                RecordingSignalSink adminJobSignalSink, RedisSignalTransport redisSignalTransport) {
            return new SignalTransport() {
                @Override
                public void publishSignals(List<Signal> signals) {
                    adminJobSignalSink.publishSignals(signals);
                    redisSignalTransport.publishSignals(signals);
                }

                @Override
                public void publishResync() {
                    adminJobSignalSink.publishResync();
                    redisSignalTransport.publishResync();
                }
            };
        }

        @Bean
        @Primary
        OrderSignalsIT.CoalescerProbe adminJobCoalescerProbe(
                RecipientPolicy recipientPolicy,
                RealtimeProperties realtimeProperties,
                ChannelTimers channelTimers,
                FrameWriter frameWriter) {
            return new OrderSignalsIT.CoalescerProbe(recipientPolicy, realtimeProperties, channelTimers, frameWriter);
        }
    }

    @Autowired
    private RecordingSignalSink signalSink;

    @Autowired
    private OrderSignalsIT.CoalescerProbe coalescerProbe;

    @Autowired
    private RealtimeProperties realtimeProperties;

    @Autowired
    private ImportBatchRepository importBatchRepository;

    @Autowired
    private ImportRowRepository importRowRepository;

    @Autowired
    private ImportBatchProcessorJob importBatchProcessorJob;

    @Autowired
    private ImportBatchKeyAccess importBatchKeyAccess;

    @Autowired
    private ExamCheckJobStore examCheckJobStore;

    @Autowired
    private ExamCheckResultStore examCheckResultStore;

    @Autowired
    private ExamCheckKeyAccess examCheckKeyAccess;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<UUID> createdBatchIds = new ArrayList<>();
    private final List<UUID> createdExamIds = new ArrayList<>();
    private final List<String> createdIdempotencyKeys = new ArrayList<>();

    @BeforeEach
    void clearSink() {
        signalSink.clear();
        coalescerProbe.reset();
    }

    @AfterEach
    void cleanupFixtures() {
        for (UUID batchId : createdBatchIds) {
            jdbcTemplate.update("DELETE FROM identity.import_row WHERE batch_id = ?", batchId);
            jdbcTemplate.update("DELETE FROM identity.import_batch WHERE id = ?", batchId);
        }
        createdBatchIds.clear();
        for (UUID examId : createdExamIds) {
            jdbcTemplate.update("DELETE FROM exam.exam_check_run WHERE exam_id = ?", examId);
            jdbcTemplate.update("DELETE FROM exam.exam_check_job WHERE exam_id = ?", examId);
            jdbcTemplate.update("DELETE FROM exam.exam WHERE id = ?", examId);
        }
        createdExamIds.clear();
        for (String key : createdIdempotencyKeys) {
            jdbcTemplate.update("DELETE FROM shared.idempotency_key WHERE key = ?", key);
        }
        createdIdempotencyKeys.clear();
    }

    @Test
    void importBatchKeyFollowsGetCondition() throws Exception {
        LiveSession staffAllowed = provisionStaffAndLogin("rt.imp.allow", StaffPermissionCodes.USER_MODIFY);
        LiveSession staffDenied = provisionStaffAndLogin("rt.imp.deny", StaffPermissionCodes.EXAM_VIEW);
        LiveSession platform = loginPlatformAdmin();

        UUID batchId = insertValidatedBatch(staffAllowed.userId(), staffAllowed.username());
        String idemKey = "rt-confirm-" + UUID.randomUUID();
        createdIdempotencyKeys.add(idemKey);

        signalSink.clear();

        mockMvc.perform(post("/api/v1/admin/import-batches/{id}/confirm", batchId)
                        .header("Idempotency-Key", idemKey)
                        .with(asUser(staffAllowed.userId(), staffAllowed.username(), Permissions.USER_MODIFY)))
                .andExpect(status().isOk());

        List<Signal> batchSignals = awaitTopicSignals(Topic.ADMIN_IMPORT_BATCH, 1, Duration.ofMillis(400));
        assertThat(batchSignals)
                .as("confirming import batch must emit exactly 1 admin.import-batch signal with batchId")
                .hasSize(1);
        assertThat(batchSignals.getFirst().key()).isEqualTo(batchId.toString());
        assertThat(batchSignals.getFirst().audience())
                .isEqualTo(new Audience.Staff(
                        Set.of(StaffPermissionCodes.USER_MODIFY),
                        new ResourceRef(ImportBatchKeyAccess.KIND, batchId.toString())));

        assertThat(httpGetStatus("/api/v1/admin/import-batches/" + batchId, staffAllowed)).isEqualTo(200);
        assertThat(importBatchKeyAccess.canRead(
                staffAllowed.userId(), staffAllowed.realm(), staffAllowed.sid(), batchId.toString())).isTrue();

        assertThat(httpGetStatus("/api/v1/admin/import-batches/" + batchId, staffDenied)).isEqualTo(403);
        assertThat(importBatchKeyAccess.canRead(
                staffDenied.userId(), staffDenied.realm(), staffDenied.sid(), batchId.toString())).isFalse();

        assertThat(httpGetStatus("/api/v1/admin/import-batches/" + batchId, platform)).isEqualTo(200);
        assertThat(importBatchKeyAccess.canRead(
                platform.userId(), platform.realm(), platform.sid(), batchId.toString())).isTrue();

        UUID missingId = UUID.randomUUID();
        assertThat(httpGetStatus("/api/v1/admin/import-batches/" + missingId, staffAllowed)).isEqualTo(404);
        assertThat(importBatchKeyAccess.canRead(
                staffAllowed.userId(), staffAllowed.realm(), staffAllowed.sid(), missingId.toString())).isFalse();
    }

    @Test
    void examCheckJobLifecycleNonSourceWritesAndRollbackFollowContract() throws Exception {
        LiveSession staffExam = provisionStaffAndLogin("rt.exam.view", StaffPermissionCodes.EXAM_VIEW);
        UUID examId = insertExam();

        signalSink.clear();
        var start = examCheckJobStore.startOrGet(examId, staffExam.userId(), ExamCheckScope.from(null, null, null));
        assertThat(start.created()).isTrue();
        UUID runId = start.runId();

        List<Signal> startSignals = awaitTopicSignals(Topic.ADMIN_EXAM_CHECK, 1, Duration.ofMillis(500));
        assertThat(startSignals).hasSize(1);
        assertThat(startSignals.getFirst().key()).isEqualTo(runId.toString());
        assertThat(startSignals.getFirst().audience())
                .isEqualTo(new Audience.Staff(
                        Set.of(StaffPermissionCodes.EXAM_VIEW),
                        new ResourceRef(ExamCheckKeyAccess.KIND, runId.toString())));
        assertThat(examCheckKeyAccess.canRead(
                staffExam.userId(), staffExam.realm(), staffExam.sid(), runId.toString())).isTrue();

        signalSink.clear();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            assertThat(examCheckJobStore.complete(runId, "{\"status\":\"VALID\"}")).isTrue();
            status.setRollbackOnly();
        });
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(300))).isTrue();

        assertThat(examCheckJobStore.complete(runId, "{\"status\":\"VALID\"}")).isTrue();
        List<Signal> doneSignals = awaitTopicSignals(Topic.ADMIN_EXAM_CHECK, 1, Duration.ofMillis(500));
        assertThat(doneSignals).hasSize(1);
        assertThat(doneSignals.getFirst().key()).isEqualTo(runId.toString());

        signalSink.clear();
        assertThat(examCheckJobStore.fail(runId, "CHECK_RUN_FAILED")).isFalse();
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(300))).isTrue();

        UUID batchId = insertValidatedBatch(staffExam.userId(), staffExam.username());
        signalSink.clear();
        String u2 = "rtrow" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        importRowRepository.saveAndFlush(new ImportRow(
                Ids.newId(),
                batchId,
                2,
                new ImportRowRaw(u2, null, "Row Only", u2 + "@test.local", null, null),
                u2,
                u2 + "@test.local",
                null,
                null,
                true,
                List.of()));
        var empty = objectMapper.createObjectNode();
        assertThat(examCheckResultStore.save(
                new ExamCheckResultStore.Input(examId, 0, "h", empty, 1L, 1L, "fp", empty),
                "VALID",
                0,
                Instant.now(),
                10L,
                objectMapper.createObjectNode().put("status", "VALID").put("issueCount", 0),
                empty)).isTrue();
        assertThat(signalSink.awaitQuiet(Duration.ofMillis(300))).isTrue();

        jdbcTemplate.update("UPDATE exam.exam SET deleted_at = now() WHERE id = ?", examId);
        assertThat(examCheckKeyAccess.canRead(
                staffExam.userId(), staffExam.realm(), staffExam.sid(), runId.toString())).isFalse();
    }

    @Test
    void importBatchSnapshotFreshnessAndRevocationMatchGetAndStream() throws Exception {
        LiveSession staff = provisionStaffAndLogin("rt.imp.snap", StaffPermissionCodes.EXAM_VIEW);
        UUID batchId = insertConfirmedBatchWithoutRows(staff.userId(), staff.username());

        try (var conn = openAndAwaitReady("/api/v1/admin/events", staff.cookieHeader())) {
            // 1. Grant USER.MODIFY in DB WITHOUT evicting snapshot -> GET 403 and NO admin.import-batch frame
            grantDirectPermission(staff.userId(), StaffPermissionCodes.USER_MODIFY);
            assertThat(httpGetStatus("/api/v1/admin/import-batches/" + batchId, staff)).isEqualTo(403);

            UUID batch1 = insertConfirmedBatchWithoutRows(staff.userId(), staff.username());
            coalescerProbe.reset();
            importBatchProcessorJob.processBatch(batch1);
            assertThat(coalescerProbe.awaitCompletedOffers(
                            staff.userId(), Topic.ADMIN_IMPORT_BATCH, batch1.toString(), 2, Duration.ofSeconds(5)))
                    .isTrue();
            assertThat(coalescerProbe.leadingEmits(staff.userId(), Topic.ADMIN_IMPORT_BATCH, batch1.toString()))
                    .isZero();
            assertThat(conn.pollNonPingFrame(Duration.ofMillis(400))).isNull();

            // 2. Evict snapshot so snapshot refreshes with USER.MODIFY -> GET 200 and RECEIVES frames
            authzSnapshotService.evict(staff.userId());
            assertThat(httpGetStatus("/api/v1/admin/import-batches/" + batchId, staff)).isEqualTo(200);

            UUID batch2 = insertConfirmedBatchWithoutRows(staff.userId(), staff.username());
            coalescerProbe.reset();
            importBatchProcessorJob.processBatch(batch2);
            RealtimeStreamClient.SseFrame leadingFrame = conn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(leadingFrame).isNotNull();
            assertThat(leadingFrame.event()).isEqualTo(Topic.ADMIN_IMPORT_BATCH.wireName());
            assertThat(leadingFrame.key()).isEqualTo(batch2.toString());
            RealtimeStreamClient.SseFrame secondFrame = conn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(secondFrame).isNotNull();
            assertThat(secondFrame.event()).isEqualTo(Topic.ADMIN_IMPORT_BATCH.wireName());
            assertThat(secondFrame.key()).isEqualTo(batch2.toString());
            assertThat(coalescerProbe.awaitFlushCompleted(
                            staff.userId(), Topic.ADMIN_IMPORT_BATCH, batch2.toString(), 1, Duration.ofSeconds(5)))
                    .isTrue();

            // 3. AC-3 revoke before emit while snapshot still stale-has USER.MODIFY -> NO frame
            revokeDirectPermission(staff.userId(), StaffPermissionCodes.USER_MODIFY);
            assertThat(authzSnapshotService.resolve(staff.userId(), staff.realm())
                            .permissions()
                            .hasCode(StaffPermissionCodes.USER_MODIFY))
                    .isTrue();
            UUID batch3 = insertConfirmedBatchWithoutRows(staff.userId(), staff.username());
            coalescerProbe.reset();
            importBatchProcessorJob.processBatch(batch3);
            assertThat(coalescerProbe.awaitCompletedOffers(
                            staff.userId(), Topic.ADMIN_IMPORT_BATCH, batch3.toString(), 2, Duration.ofSeconds(5)))
                    .isTrue();
            assertThat(coalescerProbe.leadingEmits(staff.userId(), Topic.ADMIN_IMPORT_BATCH, batch3.toString()))
                    .isZero();
            assertThat(conn.pollNonPingFrame(Duration.ofMillis(400))).isNull();
        }
    }

    @Test
    void realStreamRecipients() throws Exception {
        assertThat(realtimeProperties.windowFor(Topic.ADMIN_IMPORT_BATCH)).isEqualTo(Duration.ofMillis(1500));
        assertThat(realtimeProperties.windowFor(Topic.ADMIN_EXAM_CHECK)).isEqualTo(Duration.ofMillis(1500));

        LiveSession staffUserMod = provisionStaffAndLogin("rt.job.umod", StaffPermissionCodes.USER_MODIFY);
        LiveSession staffExamView = provisionStaffAndLogin("rt.job.eview", StaffPermissionCodes.EXAM_VIEW);
        LiveSession staffAudit = provisionStaffAndLogin("rt.job.audit", StaffPermissionCodes.AUDIT_VIEW);
        LiveSession platform = loginPlatformAdmin();

        UUID batchId = insertConfirmedBatchWithoutRows(staffUserMod.userId(), staffUserMod.username());
        UUID batchRevokeId = insertConfirmedBatchWithoutRows(staffUserMod.userId(), staffUserMod.username());
        UUID examId = insertExam();

        try (var connUserMod = openAndAwaitReady("/api/v1/admin/events", staffUserMod.cookieHeader());
                var connExamView = openAndAwaitReady("/api/v1/admin/events", staffExamView.cookieHeader());
                var connAudit = openAndAwaitReady("/api/v1/admin/events", staffAudit.cookieHeader());
                var connPlatform = openAndAwaitReady("/api/v1/admin/events", platform.cookieHeader())) {

            coalescerProbe.reset();
            assertRecipients(
                    () -> importBatchProcessorJob.processBatch(batchId),
                    Topic.ADMIN_IMPORT_BATCH,
                    batchId.toString(),
                    List.of(connUserMod, connPlatform),
                    List.of(connExamView, connAudit));
            RealtimeStreamClient.SseFrame batchSecondUserMod = connUserMod.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(batchSecondUserMod).isNotNull();
            assertThat(batchSecondUserMod.event()).isEqualTo(Topic.ADMIN_IMPORT_BATCH.wireName());
            assertThat(batchSecondUserMod.key()).isEqualTo(batchId.toString());
            RealtimeStreamClient.SseFrame batchSecondPlatform = connPlatform.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(batchSecondPlatform).isNotNull();
            assertThat(batchSecondPlatform.event()).isEqualTo(Topic.ADMIN_IMPORT_BATCH.wireName());
            assertThat(batchSecondPlatform.key()).isEqualTo(batchId.toString());

            coalescerProbe.reset();
            assertThat(authzSnapshotService.resolve(staffUserMod.userId(), staffUserMod.realm())
                            .permissions()
                            .hasCode(StaffPermissionCodes.USER_MODIFY))
                    .isTrue();

            try (var ignoredHold = coalescerProbe.holdFlush(
                    Set.of(staffUserMod.userId(), platform.userId()),
                    Topic.ADMIN_IMPORT_BATCH,
                    batchRevokeId.toString())) {
                importBatchProcessorJob.processBatch(batchRevokeId);
                RealtimeStreamClient.SseFrame batchLeadingUserMod = connUserMod.nextNonPingFrame(Duration.ofSeconds(5));
                assertThat(batchLeadingUserMod).isNotNull();
                assertThat(batchLeadingUserMod.event()).isEqualTo(Topic.ADMIN_IMPORT_BATCH.wireName());
                assertThat(batchLeadingUserMod.key()).isEqualTo(batchRevokeId.toString());
                RealtimeStreamClient.SseFrame batchLeadingPlatform = connPlatform.nextNonPingFrame(Duration.ofSeconds(5));
                assertThat(batchLeadingPlatform).isNotNull();
                assertThat(batchLeadingPlatform.event()).isEqualTo(Topic.ADMIN_IMPORT_BATCH.wireName());
                assertThat(batchLeadingPlatform.key()).isEqualTo(batchRevokeId.toString());

                assertThat(coalescerProbe.awaitCompletedOffers(
                                staffUserMod.userId(),
                                Topic.ADMIN_IMPORT_BATCH,
                                batchRevokeId.toString(),
                                2,
                                Duration.ofSeconds(5)))
                        .as("second admin.import-batch signal must reach staffUserMod coalescer before revocation")
                        .isTrue();
                assertThat(coalescerProbe.awaitCompletedOffers(
                                platform.userId(),
                                Topic.ADMIN_IMPORT_BATCH,
                                batchRevokeId.toString(),
                                2,
                                Duration.ofSeconds(5)))
                        .as("second admin.import-batch signal must reach platform coalescer before revocation")
                        .isTrue();
                assertThat(coalescerProbe.scheduledWindows(
                                staffUserMod.userId(), Topic.ADMIN_IMPORT_BATCH, batchRevokeId.toString()))
                        .isEqualTo(1);
                assertThat(coalescerProbe.scheduledWindows(
                                platform.userId(), Topic.ADMIN_IMPORT_BATCH, batchRevokeId.toString()))
                        .isEqualTo(1);
                assertThat(coalescerProbe.flushStarted(
                                staffUserMod.userId(), Topic.ADMIN_IMPORT_BATCH, batchRevokeId.toString()))
                        .isZero();

                revokeDirectPermission(staffUserMod.userId(), StaffPermissionCodes.USER_MODIFY);
                assertThat(authzSnapshotService.resolve(staffUserMod.userId(), staffUserMod.realm())
                                .permissions()
                                .hasCode(StaffPermissionCodes.USER_MODIFY))
                        .isTrue();
                assertThat(coalescerProbe.flushStarted(
                                staffUserMod.userId(), Topic.ADMIN_IMPORT_BATCH, batchRevokeId.toString()))
                        .isZero();
            }

            RealtimeStreamClient.SseFrame batchTrailingPlatform = connPlatform.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(batchTrailingPlatform).isNotNull();
            assertThat(batchTrailingPlatform.event()).isEqualTo(Topic.ADMIN_IMPORT_BATCH.wireName());
            assertThat(batchTrailingPlatform.key()).isEqualTo(batchRevokeId.toString());
            assertThat(coalescerProbe.scheduledWindows(
                            platform.userId(), Topic.ADMIN_IMPORT_BATCH, batchRevokeId.toString()))
                    .isEqualTo(1);
            assertThat(coalescerProbe.leadingEmits(
                            platform.userId(), Topic.ADMIN_IMPORT_BATCH, batchRevokeId.toString()))
                    .isEqualTo(1);
            assertThat(coalescerProbe.trailingEmits(
                            platform.userId(), Topic.ADMIN_IMPORT_BATCH, batchRevokeId.toString()))
                    .isEqualTo(1);

            assertThat(coalescerProbe.awaitFlushCompleted(
                            staffUserMod.userId(),
                            Topic.ADMIN_IMPORT_BATCH,
                            batchRevokeId.toString(),
                            1,
                            Duration.ofSeconds(5)))
                    .as("staffUserMod admin.import-batch coalescing window must finish flushing")
                    .isTrue();
            assertThat(coalescerProbe.scheduledWindows(
                            staffUserMod.userId(), Topic.ADMIN_IMPORT_BATCH, batchRevokeId.toString()))
                    .isEqualTo(1);
            assertThat(coalescerProbe.leadingEmits(
                            staffUserMod.userId(), Topic.ADMIN_IMPORT_BATCH, batchRevokeId.toString()))
                    .isEqualTo(1);
            assertThat(coalescerProbe.trailingEmits(
                            staffUserMod.userId(), Topic.ADMIN_IMPORT_BATCH, batchRevokeId.toString()))
                    .isZero();
            assertThat(connUserMod.pollNonPingFrame(Duration.ofMillis(400))).isNull();

            coalescerProbe.reset();
            var started = examCheckJobStore.startOrGet(
                    examId, staffExamView.userId(), ExamCheckScope.from(null, null, null));
            UUID runId = started.runId();
            RealtimeStreamClient.SseFrame startExamFrame = connExamView.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(startExamFrame).isNotNull();
            assertThat(startExamFrame.event()).isEqualTo(Topic.ADMIN_EXAM_CHECK.wireName());
            assertThat(startExamFrame.key()).isEqualTo(runId.toString());
            RealtimeStreamClient.SseFrame startPlatformFrame = connPlatform.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(startPlatformFrame).isNotNull();
            assertThat(startPlatformFrame.event()).isEqualTo(Topic.ADMIN_EXAM_CHECK.wireName());
            assertThat(startPlatformFrame.key()).isEqualTo(runId.toString());
            assertThat(connUserMod.pollNonPingFrame(Duration.ofMillis(350))).isNull();
            assertThat(connAudit.pollNonPingFrame(Duration.ofMillis(350))).isNull();
            assertThat(coalescerProbe.awaitFlushCompleted(
                            staffExamView.userId(), Topic.ADMIN_EXAM_CHECK, runId.toString(), 1, Duration.ofSeconds(5)))
                    .isTrue();
            assertThat(coalescerProbe.awaitFlushCompleted(
                            platform.userId(), Topic.ADMIN_EXAM_CHECK, runId.toString(), 1, Duration.ofSeconds(5)))
                    .isTrue();

            assertRecipients(
                    () -> examCheckJobStore.complete(runId, "{\"status\":\"VALID\"}"),
                    Topic.ADMIN_EXAM_CHECK,
                    runId.toString(),
                    List.of(connExamView, connPlatform),
                    List.of(connUserMod, connAudit));

            coalescerProbe.reset();
            assertThat(authzSnapshotService.resolve(staffExamView.userId(), staffExamView.realm())
                            .permissions()
                            .hasCode(StaffPermissionCodes.EXAM_VIEW))
                    .isTrue();
            UUID runId2;
            try (var ignoredHold = coalescerProbe.holdFlushAnyKey(
                    Set.of(staffExamView.userId(), platform.userId()), Topic.ADMIN_EXAM_CHECK)) {
                var secondStart = examCheckJobStore.startOrGet(
                        examId, staffExamView.userId(), ExamCheckScope.from(null, null, null));
                runId2 = secondStart.runId();
                RealtimeStreamClient.SseFrame leading = connExamView.nextNonPingFrame(Duration.ofSeconds(5));
                assertThat(leading).isNotNull();
                assertThat(leading.event()).isEqualTo(Topic.ADMIN_EXAM_CHECK.wireName());
                assertThat(leading.key()).isEqualTo(runId2.toString());
                RealtimeStreamClient.SseFrame leadingPlatformExam = connPlatform.nextNonPingFrame(Duration.ofSeconds(5));
                assertThat(leadingPlatformExam).isNotNull();
                assertThat(leadingPlatformExam.event()).isEqualTo(Topic.ADMIN_EXAM_CHECK.wireName());
                assertThat(leadingPlatformExam.key()).isEqualTo(runId2.toString());

                examCheckJobStore.fail(runId2, "CHECK_RUN_FAILED");
                assertThat(coalescerProbe.awaitCompletedOffers(
                                staffExamView.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString(), 2, Duration.ofSeconds(5)))
                        .as("second admin.exam-check signal must reach staffExamView coalescer before revocation")
                        .isTrue();
                assertThat(coalescerProbe.awaitCompletedOffers(
                                platform.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString(), 2, Duration.ofSeconds(5)))
                        .as("second admin.exam-check signal must reach platform coalescer before revocation")
                        .isTrue();
                assertThat(coalescerProbe.scheduledWindows(staffExamView.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString()))
                        .isEqualTo(1);
                assertThat(coalescerProbe.scheduledWindows(platform.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString()))
                        .isEqualTo(1);
                assertThat(coalescerProbe.flushStarted(staffExamView.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString()))
                        .isZero();

                revokeDirectPermission(staffExamView.userId(), StaffPermissionCodes.EXAM_VIEW);
                assertThat(authzSnapshotService.resolve(staffExamView.userId(), staffExamView.realm())
                                .permissions()
                                .hasCode(StaffPermissionCodes.EXAM_VIEW))
                        .isTrue();
                assertThat(coalescerProbe.flushStarted(staffExamView.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString()))
                        .isZero();
            }

            RealtimeStreamClient.SseFrame trailingPlatform = connPlatform.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(trailingPlatform).isNotNull();
            assertThat(trailingPlatform.event()).isEqualTo(Topic.ADMIN_EXAM_CHECK.wireName());
            assertThat(trailingPlatform.key()).isEqualTo(runId2.toString());
            assertThat(coalescerProbe.scheduledWindows(platform.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString()))
                    .isEqualTo(1);
            assertThat(coalescerProbe.leadingEmits(platform.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString()))
                    .isEqualTo(1);
            assertThat(coalescerProbe.trailingEmits(platform.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString()))
                    .isEqualTo(1);

            assertThat(coalescerProbe.awaitFlushCompleted(
                            staffExamView.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString(), 1, Duration.ofSeconds(5)))
                    .as("staffExamView admin.exam-check coalescing window must finish flushing")
                    .isTrue();
            assertThat(coalescerProbe.scheduledWindows(staffExamView.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString()))
                    .isEqualTo(1);
            assertThat(coalescerProbe.leadingEmits(staffExamView.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString()))
                    .isEqualTo(1);
            assertThat(coalescerProbe.trailingEmits(staffExamView.userId(), Topic.ADMIN_EXAM_CHECK, runId2.toString()))
                    .isZero();
            assertThat(connExamView.pollNonPingFrame(Duration.ofMillis(400))).isNull();
        }
    }

    private UUID insertValidatedBatch(UUID actorId, String actorUsername) {
        UUID batchId = Ids.newId();
        createdBatchIds.add(batchId);
        Instant now = Instant.now();
        ImportBatch batch = new ImportBatch(
                batchId,
                "import-batches/" + batchId + "/source.xlsx",
                "students.xlsx",
                false,
                true,
                actorId,
                actorUsername,
                now);
        batch.markValidated(1, 1, 0, now);
        importBatchRepository.saveAndFlush(batch);

        String uniqueUser = "rtimp" + batchId.toString().replace("-", "").substring(0, 10);
        ImportRow row = new ImportRow(
                Ids.newId(),
                batchId,
                1,
                new ImportRowRaw(uniqueUser, null, "Import Learner", uniqueUser + "@test.local", null, null),
                uniqueUser,
                uniqueUser + "@test.local",
                null,
                null,
                true,
                List.of());
        importRowRepository.saveAndFlush(row);
        return batchId;
    }

    private UUID insertConfirmedBatchWithoutRows(UUID actorId, String actorUsername) {
        UUID batchId = Ids.newId();
        createdBatchIds.add(batchId);
        Instant now = Instant.now();
        ImportBatch batch = new ImportBatch(
                batchId,
                null,
                "empty.xlsx",
                false,
                false,
                actorId,
                actorUsername,
                now);
        batch.markValidated(0, 0, 0, now);
        batch.markConfirmed("idem-" + batchId, actorId, actorUsername, now);
        assertThat(batch.getStatus()).isEqualTo(ImportBatchStatus.CONFIRMED);
        importBatchRepository.saveAndFlush(batch);
        return batchId;
    }

    private UUID insertExam() {
        UUID examId = Ids.newId();
        createdExamIds.add(examId);
        jdbcTemplate.update(
                "INSERT INTO exam.exam (id, code, code_normalized, name, scope, timing) "
                        + "VALUES (?, ?, ?, 'Realtime Check Exam', 'FULL', 'SHARED')",
                examId, examId.toString(), examId.toString());
        return examId;
    }

    private int httpGetStatus(String path, LiveSession session) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Cookie", session.cookieHeader().get("Cookie"))
                .GET()
                .build();
        HttpResponse<String> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
        return resp.statusCode();
    }

    private List<Signal> awaitTopicSignals(Topic topic, int minCount, Duration maxWait) throws InterruptedException {
        long deadline = System.nanoTime() + maxWait.toNanos();
        while (System.nanoTime() < deadline) {
            List<Signal> matched = signalSink.recorded().stream()
                    .filter(s -> s.topic() == topic)
                    .toList();
            if (matched.size() >= minCount) {
                return matched;
            }
            Thread.sleep(20);
        }
        return signalSink.recorded().stream()
                .filter(s -> s.topic() == topic)
                .toList();
    }
}
