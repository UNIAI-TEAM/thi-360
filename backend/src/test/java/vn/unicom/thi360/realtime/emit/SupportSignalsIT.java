package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.VerifiedChannelProvider;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.ResourceRef;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.realtime.support.RecordingSignalSink;
import vn.unicom.thi360.shared.config.OpsChannelPolicy;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.RateLimitFilter;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.support.evidence.EvidenceInspection;
import vn.unicom.thi360.support.evidence.EvidenceRetention;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake;
import vn.unicom.thi360.support.realtime.SupportSignals;
import vn.unicom.thi360.support.realtime.TicketResourceAccess;

@Import(SupportSignalsIT.SupportRealtimeTestConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.windows.default=500ms",
    "thi360.realtime.windows.desk.tickets=500ms"
})
class SupportSignalsIT extends AbstractRealtimeStreamIT {

    private static final String SENTINEL_PREFIX = "s6-drain-sentinel:";
    private static final byte[] PNG = Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+X2ZkAAAAASUVORK5CYII=");

    @TestConfiguration
    static class SupportRealtimeTestConfig {

        @Bean
        @Primary
        RecordingSignalSink forwardingSignalSink(RedisSignalTransport redisSignalTransport) {
            return new RecordingSignalSink() {
                @Override
                public void publishSignal(Signal signal) {
                    super.publishSignal(signal);
                    if (signal.key() == null || !signal.key().startsWith(SENTINEL_PREFIX)) {
                        redisSignalTransport.publishSignal(signal);
                    }
                }

                @Override
                public void publishResync() {
                    super.publishResync();
                    redisSignalTransport.publishResync();
                }
            };
        }

        @Bean(name = "supportEvidenceStore", defaultCandidate = false)
        ObjectStorage supportSignalsEvidenceStore() {
            return new InMemoryObjectStorage();
        }

        @Bean
        EvidenceInspection supportSignalsInspection() {
            return (type, bytes) -> EvidenceInspection.Verdict.SAFE;
        }

        @Bean
        @Primary
        OpsChannelPolicy supportSignalsChannelPolicy(Clock clock) {
            MockEnvironment env = new MockEnvironment();
            for (VerifiedIntakeChannel channel : new VerifiedIntakeChannel[] {
                VerifiedIntakeChannel.WEB, VerifiedIntakeChannel.ANDROID, VerifiedIntakeChannel.IOS
            }) {
                String prefix = "thi360.operations.intake." + channel.name().toLowerCase(Locale.ROOT);
                env.setProperty(prefix + ".enabled", "true");
                env.setProperty(prefix + ".version", "fixture-1");
            }
            return new OpsChannelPolicy(
                    env, clock, new ClassPathResource("ops-policy/fixture-publications.json"));
        }
    }

    static final class InMemoryObjectStorage implements ObjectStorage {
        private final Map<String, byte[]> store = new ConcurrentHashMap<>();

        @Override
        public void put(String key, byte[] content, String contentType) {
            store.put(key, content.clone());
        }

        @Override
        public Optional<byte[]> get(String key) {
            return Optional.ofNullable(store.get(key)).map(byte[]::clone);
        }

        @Override
        public void delete(String key) {
            store.remove(key);
        }

        @Override
        public boolean exists(String key) {
            return store.containsKey(key);
        }
    }

    private record WebAuth(LiveSession session, String xsrf) {}

    @Autowired
    private RecordingSignalSink signalSink;

    @Autowired
    private RealtimePublisher realtimePublisher;

    @Autowired
    private SupportGroupDirectory supportGroups;

    @Autowired
    private QuestionConflictIntake questionConflicts;

    @Autowired
    private EvidenceRetention evidenceRetention;

    @Autowired
    private SupportSignals supportSignals;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Value("${thi360.security.admin-origins[0]}")
    private String adminOrigin;

    private final List<UUID> grantedStaffIds = new ArrayList<>();
    private final List<UUID> createdDelegationIds = new ArrayList<>();
    private final List<UUID> createdGroupIds = new ArrayList<>();
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void clearSink() {
        signalSink.clear();
    }

    @AfterEach
    void cleanupSupportGrants() {
        for (UUID delegationId : createdDelegationIds) {
            jdbcTemplate.update("DELETE FROM identity.ops_delegation WHERE id = ?", delegationId);
        }
        createdDelegationIds.clear();
        for (UUID staffId : grantedStaffIds) {
            jdbcTemplate.update(
                    "DELETE FROM identity.ops_group_grant WHERE realm = 'APP' AND principal_id = ?", staffId);
        }
        grantedStaffIds.clear();
        for (UUID groupId : createdGroupIds) {
            jdbcTemplate.update("DELETE FROM identity.support_group WHERE id = ?", groupId);
        }
        createdGroupIds.clear();
    }

    @Test
    void noteStillSignalsDesk() throws Exception {
        LiveSession learner = provisionLearnerMobile("s6.red.note.l");
        WebAuth staff = provisionDeskStaff("s6.red.note.s", supportGroups.intakeGroupId());

        UUID ticketId = createTicket(learner, "req-" + UUID.randomUUID(), "Learner initial question", List.of());

        resetSignalSink();
        postAdmin(
                staff,
                "/api/v1/admin/support/tickets/" + ticketId + "/notes",
                Map.of(
                        "messageKey", "note-" + UUID.randomUUID(),
                        "expectedVersion", 0,
                        "text", "Internal staff note",
                        "fileIds", List.of()),
                200);

        List<Signal> signals = drainEmittedSignals();
        long deskCount = countDeskSignals(signals);
        assertThat(deskCount).as("desk.tickets signal count after adding NOTE").isEqualTo(1);
    }

    @Test
    void heldFileStillSignalsOwner() throws Exception {
        LiveSession learner = provisionLearnerMobile("s6.red.hold.l");
        WebAuth staff = provisionDeskStaff("s6.red.hold.s", supportGroups.intakeGroupId());

        String intentKey = "intent-" + UUID.randomUUID();
        UUID fileId = uploadDraft(learner, intentKey, "file-" + UUID.randomUUID(), PNG);
        UUID ticketId = createTicket(learner, intentKey, "Ticket with attachment", List.of(fileId));

        UUID caseId = UUID.randomUUID();
        grantEvidenceDelegation(staff.session().userId(), "MANAGE_EVIDENCE_HOLD", caseId, ticketId, fileId);

        resetSignalSink();
        postAdmin(
                staff,
                "/api/v1/admin/support/files/" + fileId + "/holds",
                Map.of(
                        "caseId", caseId.toString(),
                        "basis", "LEGAL_REVIEW",
                        "reviewAt", Instant.now().plusSeconds(3600).toString()),
                204);

        List<Signal> signals = drainEmittedSignals();
        long ownerUploadCount = countOwnerSignals(signals, Topic.SUPPORT_UPLOAD, ticketId, learner.userId());
        assertThat(ownerUploadCount)
                .as("support.upload signal count to ticket owner after holding bound file")
                .isEqualTo(1);
        assertThat(countOwnerSignals(signals, Topic.SUPPORT_THREAD, ticketId, learner.userId())).isEqualTo(1);
        assertThat(countDeskSignals(signals)).isEqualTo(1);
    }

    @Test
    void unboundDraftAndPublicThreadChangesEmitExpectedTopics() throws Exception {
        LiveSession learner = provisionLearnerMobile("s6.ac1.l");
        WebAuth staff = provisionDeskStaff("s6.ac1.s", supportGroups.intakeGroupId());

        String draftKey = "draft-" + UUID.randomUUID();
        resetSignalSink();
        UUID fileId = uploadDraft(learner, draftKey, "f1-" + UUID.randomUUID(), PNG);
        List<Signal> uploadSignals = drainEmittedSignals();
        assertThat(uploadSignals)
                .anySatisfy(s -> {
                    assertThat(s.topic()).isEqualTo(Topic.SUPPORT_UPLOAD);
                    assertThat(s.key()).isEqualTo(draftKey);
                    assertThat(s.audience()).isEqualTo(new Audience.Owner(learner.userId(), Realm.APP, null));
                });
        assertThat(uploadSignals).noneMatch(s -> s.topic() == Topic.SUPPORT_THREAD);
        assertThat(countDeskSignals(uploadSignals)).isGreaterThanOrEqualTo(1);

        resetSignalSink();
        UUID ticketId = createTicket(learner, draftKey, "Need help with exam", List.of(fileId));
        List<Signal> createSignals = drainEmittedSignals();
        assertThat(countOwnerSignals(createSignals, Topic.SUPPORT_THREAD, ticketId, learner.userId())).isEqualTo(1);
        assertThat(countOwnerSignals(createSignals, Topic.SUPPORT_UPLOAD, ticketId, learner.userId())).isEqualTo(1);
        assertThat(countDeskSignals(createSignals)).isEqualTo(1);

        resetSignalSink();
        postLearner(
                learner,
                "/api/v1/me/support/tickets/" + ticketId + "/messages",
                Map.of("messageKey", "sup-" + UUID.randomUUID(), "text", "Extra details", "fileIds", List.of()),
                200);
        List<Signal> supSignals = drainEmittedSignals();
        assertThat(countOwnerSignals(supSignals, Topic.SUPPORT_THREAD, ticketId, learner.userId())).isEqualTo(1);
        assertThat(countDeskSignals(supSignals)).isEqualTo(1);

        resetSignalSink();
        postAdmin(
                staff,
                "/api/v1/admin/support/tickets/" + ticketId + "/replies",
                Map.of(
                        "messageKey", "rep-" + UUID.randomUUID(),
                        "expectedVersion", 1,
                        "text", "We are looking into this",
                        "fileIds", List.of()),
                200);
        List<Signal> replySignals = drainEmittedSignals();
        assertThat(countOwnerSignals(replySignals, Topic.SUPPORT_THREAD, ticketId, learner.userId())).isEqualTo(1);
        assertThat(countDeskSignals(replySignals)).isEqualTo(1);

        resetSignalSink();
        postAdmin(
                staff,
                "/api/v1/admin/support/tickets/" + ticketId + "/assignments",
                Map.of("expectedVersion", 2),
                200);
        List<Signal> assignSignals = drainEmittedSignals();
        assertThat(countOwnerSignals(assignSignals, Topic.SUPPORT_THREAD, ticketId, learner.userId())).isEqualTo(1);
        assertThat(countDeskSignals(assignSignals)).isEqualTo(1);

        resetSignalSink();
        postAdmin(
                staff,
                "/api/v1/admin/support/tickets/" + ticketId + "/closure",
                Map.of(
                        "expectedVersion", 3,
                        "conclusion", "Resolved internally",
                        "publicResponse", "Your issue has been resolved"),
                200);
        List<Signal> closeSignals = drainEmittedSignals();
        assertThat(countOwnerSignals(closeSignals, Topic.SUPPORT_THREAD, ticketId, learner.userId())).isEqualTo(1);
        assertThat(countDeskSignals(closeSignals)).isEqualTo(1);
    }

    @Test
    void noteNeverReachesLearner() throws Exception {
        LiveSession learner = provisionLearnerMobile("s6.priv.note.l");
        WebAuth staff = provisionDeskStaff("s6.priv.note.s", supportGroups.intakeGroupId());

        UUID ticketId = createTicket(learner, "req-" + UUID.randomUUID(), "Initial text", List.of());

        resetSignalSink();
        postAdmin(
                staff,
                "/api/v1/admin/support/tickets/" + ticketId + "/notes",
                Map.of(
                        "messageKey", "note-" + UUID.randomUUID(),
                        "expectedVersion", 0,
                        "text", "Private staff note",
                        "fileIds", List.of()),
                200);

        List<Signal> noteSignals = drainEmittedSignals();
        assertThat(countDeskSignals(noteSignals)).isEqualTo(1);
        assertThat(noteSignals).noneMatch(s -> s.topic() == Topic.SUPPORT_THREAD || s.topic() == Topic.SUPPORT_UPLOAD);

        String noteFileIntent = "notefile-" + UUID.randomUUID();
        UUID noteFileId = uploadDraft(learner, noteFileIntent, "nf-" + UUID.randomUUID(), PNG);
        UUID noteMsgId = jdbcTemplate.queryForObject(
                "SELECT id FROM support.message WHERE ticket_id = ? AND kind = 'NOTE'", UUID.class, ticketId);
        jdbcTemplate.update("UPDATE support.evidence SET message_id = ? WHERE id = ?", noteMsgId, noteFileId);
        jdbcTemplate.update(
                "INSERT INTO support.message_file(message_id, file_id) VALUES (?, ?)", noteMsgId, noteFileId);

        UUID caseId = UUID.randomUUID();
        grantEvidenceDelegation(staff.session().userId(), "MANAGE_EVIDENCE_HOLD", caseId, ticketId, noteFileId);

        resetSignalSink();
        postAdmin(
                staff,
                "/api/v1/admin/support/files/" + noteFileId + "/holds",
                Map.of(
                        "caseId", caseId.toString(),
                        "basis", "INTERNAL_HOLD",
                        "reviewAt", Instant.now().plusSeconds(3600).toString()),
                204);
        List<Signal> noteHoldSignals = drainEmittedSignals();
        assertThat(countDeskSignals(noteHoldSignals)).isEqualTo(1);
        assertThat(noteHoldSignals)
                .noneMatch(s -> s.topic() == Topic.SUPPORT_THREAD || s.topic() == Topic.SUPPORT_UPLOAD);
    }

    @Test
    void releaseQuarantineAndSystemTicketFollowPrivacyRules() throws Exception {
        LiveSession learner = provisionLearnerMobile("s6.ac2.l");
        WebAuth staff = provisionDeskStaff("s6.ac2.s", supportGroups.intakeGroupId());

        String intentKey = "q-" + UUID.randomUUID();
        UUID fileId = uploadDraft(learner, intentKey, "qf-" + UUID.randomUUID(), PNG);
        UUID ticketId = createTicket(learner, intentKey, "Sensitive text " + UUID.randomUUID(), List.of(fileId));
        UUID initialMsgId = jdbcTemplate.queryForObject(
                "SELECT id FROM support.message WHERE ticket_id = ? AND kind = 'INITIAL'", UUID.class, ticketId);

        UUID caseId = UUID.randomUUID();
        grantEvidenceDelegation(staff.session().userId(), "MANAGE_EVIDENCE_HOLD", caseId, ticketId, fileId);
        postAdmin(
                staff,
                "/api/v1/admin/support/files/" + fileId + "/holds",
                Map.of(
                        "caseId", caseId.toString(),
                        "basis", "REVIEW",
                        "reviewAt", Instant.now().plusSeconds(3600).toString()),
                204);

        resetSignalSink();
        deleteAdmin(staff, "/api/v1/admin/support/files/" + fileId + "/holds/" + caseId, 204);
        List<Signal> releaseSignals = drainEmittedSignals();
        assertThat(countOwnerSignals(releaseSignals, Topic.SUPPORT_UPLOAD, ticketId, learner.userId())).isEqualTo(1);
        assertThat(countOwnerSignals(releaseSignals, Topic.SUPPORT_THREAD, ticketId, learner.userId())).isEqualTo(1);
        assertThat(countDeskSignals(releaseSignals)).isEqualTo(1);

        resetSignalSink();
        postAdmin(
                staff,
                "/api/v1/admin/support/tickets/" + ticketId + "/messages/" + initialMsgId + "/quarantine",
                Map.of(),
                204);
        List<Signal> quarantineSignals = drainEmittedSignals();
        assertThat(countOwnerSignals(quarantineSignals, Topic.SUPPORT_THREAD, ticketId, learner.userId()))
                .isEqualTo(1);
        assertThat(countOwnerSignals(quarantineSignals, Topic.SUPPORT_UPLOAD, ticketId, learner.userId()))
                .isEqualTo(1);
        assertThat(countDeskSignals(quarantineSignals)).isEqualTo(1);

        resetSignalSink();
        UUID questionId = UUID.randomUUID();
        UUID outputId = UUID.randomUUID();
        questionConflicts.report(new QuestionConflictIntake.QuestionConflict(
                questionId, 1, "Detected answer conflict", outputId));
        List<Signal> systemSignals = drainEmittedSignals();
        assertThat(countDeskSignals(systemSignals)).isEqualTo(1);
        assertThat(systemSignals)
                .noneMatch(s -> s.topic() == Topic.SUPPORT_THREAD || s.topic() == Topic.SUPPORT_UPLOAD);
    }

    @Test
    void rollbackEmitsNothing() throws Exception {
        LiveSession learner = provisionLearnerMobile("s6.rb.l");
        UUID ticketId = createTicket(learner, "rb-" + UUID.randomUUID(), "Ticket before rollback", List.of());

        resetSignalSink();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            jdbcTemplate.update("UPDATE support.ticket SET version = version + 1 WHERE id = ?", ticketId);
            supportSignals.ticketThreadAndUpload(ticketId, learner.userId());
            status.setRollbackOnly();
        });

        List<Signal> signals = drainEmittedSignals();
        assertThat(signals).isEmpty();
    }

    @Test
    void zeroRowUpdateEmitsNothing() throws Exception {
        LiveSession learner = provisionLearnerMobile("s6.zero.l");
        String requestKey = "idem-" + UUID.randomUUID();
        createTicket(learner, requestKey, "Idempotent body", List.of());

        resetSignalSink();
        createTicket(learner, requestKey, "Idempotent body", List.of());
        List<Signal> replaySignals = drainEmittedSignals();
        assertThat(replaySignals).isEmpty();

        UUID outputId = UUID.randomUUID();
        UUID conflictQuestionId = UUID.randomUUID();
        questionConflicts.report(new QuestionConflictIntake.QuestionConflict(
                conflictQuestionId, 1, "Conflict once", outputId));
        resetSignalSink();
        questionConflicts.report(new QuestionConflictIntake.QuestionConflict(
                conflictQuestionId, 1, "Conflict once", outputId));
        List<Signal> dupConflictSignals = drainEmittedSignals();
        assertThat(dupConflictSignals).isEmpty();

        evidenceRetention.sweep();
        resetSignalSink();
        evidenceRetention.sweep();
        List<Signal> sweepSignals = drainEmittedSignals();
        assertThat(sweepSignals).isEmpty();
    }

    @Test
    void realStreamRecipients() throws Exception {
        LiveSession ownerLearner = provisionLearnerAndLogin("s6.stream.owner");
        LiveSession ownerMobile = loginMobile(ownerLearner.username(), TEST_PASSWORD);
        LiveSession otherLearner = provisionLearnerAndLogin("s6.stream.other");

        UUID otherQueue = createAuxiliarySupportGroup();
        WebAuth staffInIntake = provisionDeskStaff("s6.stream.intake", supportGroups.intakeGroupId());
        WebAuth staffInOtherQueue = provisionDeskStaff("s6.stream.otherq", otherQueue);
        LiveSession staffNoSupport = provisionStaffAndLogin("s6.stream.order", StaffPermissionCodes.ORDER_VIEW);
        LiveSession platform = loginPlatformAdmin();

        try (var ownerConn = openAndAwaitReady("/api/v1/me/events", ownerLearner.cookieHeader());
                var otherConn = openAndAwaitReady("/api/v1/me/events", otherLearner.cookieHeader());
                var otherQueueDeskConn = openAndAwaitReady(
                        "/api/v1/admin/events", staffInOtherQueue.session().cookieHeader());
                var noSupportConn = openAndAwaitReady("/api/v1/admin/events", staffNoSupport.cookieHeader());
                var platformConn = openAndAwaitReady("/api/v1/admin/events", platform.cookieHeader())) {

            String draftKey = "draft-" + UUID.randomUUID();
            List<UUID> uploadedFileHolder = new ArrayList<>();
            assertRecipients(
                    () -> {
                        try {
                            uploadedFileHolder.add(uploadDraft(ownerMobile, draftKey, "f1-" + UUID.randomUUID(), PNG));
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    },
                    Topic.SUPPORT_UPLOAD,
                    draftKey,
                    List.of(ownerConn),
                    List.of(otherConn, noSupportConn));
            drainFramesQuietly(ownerConn, otherQueueDeskConn, platformConn);

            UUID fileId = uploadedFileHolder.getFirst();
            UUID ticketId = createTicket(ownerMobile, draftKey, "Ticket with file in one tx", List.of(fileId));
            Set<String> ownerEvents = collectEvents(ownerConn, 2, Duration.ofSeconds(5));
            assertThat(ownerEvents)
                    .containsExactlyInAnyOrder("support.thread:" + ticketId, "support.upload:" + ticketId);
            assertThat(otherConn.pollNonPingFrame(Duration.ofMillis(400))).isNull();

            RealtimeStreamClient.SseFrame deskFrame = otherQueueDeskConn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(deskFrame).isNotNull();
            assertThat(deskFrame.event()).isEqualTo("desk.tickets");
            assertThat(deskFrame.key()).isNull();
            assertThat(otherQueueDeskConn.pollNonPingFrame(Duration.ofMillis(700))).isNull();

            RealtimeStreamClient.SseFrame platformFrame = platformConn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(platformFrame).isNotNull();
            assertThat(platformFrame.event()).isEqualTo("desk.tickets");
            assertThat(platformFrame.key()).isNull();
            assertThat(platformConn.pollNonPingFrame(Duration.ofMillis(700))).isNull();
            assertThat(noSupportConn.pollNonPingFrame(Duration.ofMillis(300))).isNull();

            assertRecipients(
                    () -> {
                        try {
                            postAdmin(
                                    staffInIntake,
                                    "/api/v1/admin/support/tickets/" + ticketId + "/notes",
                                    Map.of(
                                            "messageKey", "note-" + UUID.randomUUID(),
                                            "expectedVersion", 0,
                                            "text", "Staff-only note",
                                            "fileIds", List.of()),
                                    200);
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    },
                    Topic.DESK_TICKETS,
                    null,
                    List.of(otherQueueDeskConn, platformConn),
                    List.of(ownerConn, otherConn, noSupportConn));
            drainFramesQuietly(otherQueueDeskConn, platformConn);

            UUID caseId = UUID.randomUUID();
            grantEvidenceDelegation(staffInIntake.session().userId(), "MANAGE_EVIDENCE_HOLD", caseId, ticketId, fileId);
            postAdmin(
                    staffInIntake,
                    "/api/v1/admin/support/files/" + fileId + "/holds",
                    Map.of(
                            "caseId", caseId.toString(),
                            "basis", "HOLD_CHECK",
                            "reviewAt", Instant.now().plusSeconds(3600).toString()),
                    204);
            Set<String> heldOwnerEvents = collectEvents(ownerConn, 2, Duration.ofSeconds(5));
            assertThat(heldOwnerEvents)
                    .containsExactlyInAnyOrder("support.thread:" + ticketId, "support.upload:" + ticketId);
            assertThat(otherConn.pollNonPingFrame(Duration.ofMillis(400))).isNull();
            drainFramesQuietly(ownerConn, otherQueueDeskConn, platformConn);

            postAdmin(
                    staffInIntake,
                    "/api/v1/admin/support/tickets/" + ticketId + "/replies",
                    Map.of(
                            "messageKey", "rep1-" + UUID.randomUUID(),
                            "expectedVersion", 1,
                            "text", "First reply opens window",
                            "fileIds", List.of()),
                    200);
            RealtimeStreamClient.SseFrame firstReplyFrame = ownerConn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(firstReplyFrame).isNotNull();
            assertThat(firstReplyFrame.event()).isEqualTo("support.thread");
            assertThat(firstReplyFrame.key()).isEqualTo(ticketId.toString());

            postAdmin(
                    staffInIntake,
                    "/api/v1/admin/support/tickets/" + ticketId + "/replies",
                    Map.of(
                            "messageKey", "rep2-" + UUID.randomUUID(),
                            "expectedVersion", 2,
                            "text", "Second reply queued in coalescing window",
                            "fileIds", List.of()),
                    200);
            jdbcTemplate.update("UPDATE support.ticket SET owner_id = ? WHERE id = ?", otherLearner.userId(), ticketId);

            assertThat(ownerConn.pollNonPingFrame(Duration.ofMillis(900))).isNull();
        }
    }

    @Test
    void draftKeyCollidesWithTicket() throws Exception {
        LiveSession learnerA = provisionLearnerAndLogin("s6.collide.a");
        LiveSession learnerAMobile = loginMobile(learnerA.username(), TEST_PASSWORD);
        LiveSession learnerB = provisionLearnerAndLogin("s6.collide.b");
        LiveSession learnerBMobile = loginMobile(learnerB.username(), TEST_PASSWORD);

        UUID ticketId = createTicket(learnerBMobile, "req-b-" + UUID.randomUUID(), "Learner B ticket", List.of());
        String collidingKey = ticketId.toString();

        try (var connA = openAndAwaitReady("/api/v1/me/events", learnerA.cookieHeader());
                var connB = openAndAwaitReady("/api/v1/me/events", learnerB.cookieHeader())) {

            realtimePublisher.afterCommit(new Signal(
                    Topic.SUPPORT_UPLOAD,
                    collidingKey,
                    new Audience.Owner(
                            learnerA.userId(), Realm.APP, new ResourceRef(TicketResourceAccess.KIND, collidingKey))));
            assertThat(connA.pollNonPingFrame(Duration.ofMillis(450))).isNull();

            assertRecipients(
                    () -> {
                        try {
                            postLearner(
                                    learnerBMobile,
                                    "/api/v1/me/support/tickets/" + ticketId + "/messages",
                                    Map.of(
                                            "messageKey", "b-msg-" + UUID.randomUUID(),
                                            "text", "Owner B update",
                                            "fileIds", List.of()),
                                    200);
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    },
                    Topic.SUPPORT_THREAD,
                    collidingKey,
                    List.of(connB),
                    List.of(connA));

            assertRecipients(
                    () -> {
                        try {
                            uploadDraft(learnerAMobile, collidingKey, "collide-f-" + UUID.randomUUID(), PNG);
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    },
                    Topic.SUPPORT_UPLOAD,
                    collidingKey,
                    List.of(connA),
                    List.of(connB));
        }
    }

    private long countDeskSignals(List<Signal> signals) {
        return signals.stream()
                .filter(s -> s.topic() == Topic.DESK_TICKETS
                        && s.key() == null
                        && s.audience() instanceof Audience.Staff staffAudience
                        && staffAudience.anyOfPermissionCodes().equals(Set.of(StaffPermissionCodes.SUPPORT_VIEW))
                        && staffAudience.resource() == null)
                .count();
    }

    private long countOwnerSignals(List<Signal> signals, Topic topic, UUID ticketId, UUID ownerId) {
        ResourceRef expectedRef = new ResourceRef(TicketResourceAccess.KIND, ticketId.toString());
        return signals.stream()
                .filter(s -> s.topic() == topic
                        && ticketId.toString().equals(s.key())
                        && s.audience() instanceof Audience.Owner owner
                        && owner.accountId().equals(ownerId)
                        && owner.realm() == Realm.APP
                        && expectedRef.equals(owner.resource()))
                .count();
    }

    private static Set<String> collectEvents(
            RealtimeStreamClient.StreamConnection conn, int expectedCount, Duration timeout)
            throws InterruptedException {
        Set<String> seen = new HashSet<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        while (seen.size() < expectedCount && System.nanoTime() < deadline) {
            long remMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
            RealtimeStreamClient.SseFrame frame = conn.nextNonPingFrame(Duration.ofMillis(remMs));
            assertThat(frame).as("expected %d frames; got %s", expectedCount, seen).isNotNull();
            seen.add(frame.event() + ":" + frame.key());
        }
        return seen;
    }

    private static void drainFramesQuietly(RealtimeStreamClient.StreamConnection... connections)
            throws InterruptedException {
        for (RealtimeStreamClient.StreamConnection conn : connections) {
            while (conn.pollNonPingFrame(Duration.ofMillis(700)) != null) {
            }
        }
    }

    private void resetSignalSink() throws InterruptedException {
        drainEmittedSignals();
        signalSink.clear();
    }

    private List<Signal> drainEmittedSignals() throws InterruptedException {
        String sentinelKey = SENTINEL_PREFIX + UUID.randomUUID();
        Signal sentinel = new Signal(
                Topic.AUDIT_FEED,
                sentinelKey,
                new Audience.Staff(Set.of(StaffPermissionCodes.AUDIT_VIEW), null));
        realtimePublisher.afterCommit(sentinel);
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            Signal next = signalSink.awaitNext(Duration.ofSeconds(5));
            if (sentinelKey.equals(next.key())) {
                break;
            }
        }
        return signalSink.recorded().stream()
                .filter(s -> s.key() == null || !s.key().startsWith(SENTINEL_PREFIX))
                .toList();
    }

    private UUID createAuxiliarySupportGroup() {
        UUID groupId = UUID.randomUUID();
        createdGroupIds.add(groupId);
        String suffix = groupId.toString().substring(0, 8);
        String vi = "Nhóm phụ S6 " + suffix;
        String en = "Aux S6 team " + suffix;
        jdbcTemplate.update(
                """
                INSERT INTO identity.support_group(id, name_vi, name_en, name_vi_norm, name_en_norm, status, intake)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', false)
                """,
                groupId,
                vi,
                en,
                vi.toLowerCase(Locale.ROOT),
                en.toLowerCase(Locale.ROOT));
        return groupId;
    }

    private LiveSession provisionLearnerMobile(String prefix) throws IOException, InterruptedException {
        LiveSession webSession = provisionLearnerAndLogin(prefix);
        return loginMobile(webSession.username(), TEST_PASSWORD);
    }

    private WebAuth provisionDeskStaff(String prefix, UUID queueId) throws IOException, InterruptedException {
        LiveSession session = provisionStaffAndLogin(
                prefix, StaffPermissionCodes.SUPPORT_VIEW, "SUPPORT.MODIFY");
        grantedStaffIds.add(session.userId());
        jdbcTemplate.update(
                """
                INSERT INTO identity.ops_group_grant(realm, principal_id, kind, group_key)
                VALUES ('APP', ?, 'QUEUE', ?)
                ON CONFLICT DO NOTHING
                """,
                session.userId(),
                queueId.toString());
        return loginWebWithXsrf(session.username(), TEST_PASSWORD);
    }

    private WebAuth loginWebWithXsrf(String username, String password) throws IOException, InterruptedException {
        redisTemplate.delete(RateLimitFilter.KEY_PREFIX + TEST_IP);
        String body = objectMapper.writeValueAsString(Map.of("identifier", username, "password", password));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .header(ClientIpResolver.X_FORWARDED_FOR, TEST_IP)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("web login for %s: %s", username, resp.body()).isEqualTo(200);
        List<String> cookies = resp.headers().allValues("Set-Cookie");
        String access = extractCookieValue(cookies, AuthCookieService.ACCESS_TOKEN_COOKIE);
        String xsrf = extractCookieValue(cookies, AuthCookieService.XSRF_COOKIE);
        assertThat(access).isNotBlank();
        assertThat(xsrf).isNotBlank();
        var jwt = jwtDecoder.decodeAllowingExpired(access);
        UUID userId = UUID.fromString(jwt.getSubject());
        Realm realm = jwtDecoder.platformIssuer().equals(jwt.getIssuer().toString()) ? Realm.MASTER : Realm.APP;
        LiveSession live = new LiveSession(userId, realm, username, access, jwt.getClaimAsString("sid"), jwt.getExpiresAt());
        return new WebAuth(live, xsrf);
    }

    private UUID uploadDraft(LiveSession learner, String messageKey, String fileKey, byte[] bytes)
            throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/me/support/uploads/" + messageKey + "/" + fileKey))
                .header("Authorization", "Bearer " + learner.accessToken())
                .header(VerifiedChannelProvider.PLATFORM_HEADER, VerifiedIntakeChannel.ANDROID.name())
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("upload draft: %s", resp.body()).isEqualTo(200);
        JsonNode json = objectMapper.readTree(resp.body());
        assertThat(json.required("state").asText()).isEqualTo("READY");
        return UUID.fromString(json.required("fileId").asText());
    }

    private UUID createTicket(LiveSession learner, String requestKey, String description, List<UUID> fileIds)
            throws IOException, InterruptedException {
        HttpResponse<String> resp = postLearner(
                learner,
                "/api/v1/me/support/tickets",
                Map.of(
                        "requestKey", requestKey,
                        "category", "OTHER",
                        "description", description,
                        "fileIds", fileIds),
                200);
        return UUID.fromString(objectMapper.readTree(resp.body()).required("ticketId").asText());
    }

    private HttpResponse<String> postLearner(LiveSession learner, String path, Object body, int expectedStatus)
            throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + learner.accessToken())
                .header(VerifiedChannelProvider.PLATFORM_HEADER, VerifiedIntakeChannel.ANDROID.name())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("POST %s: %s", path, resp.body()).isEqualTo(expectedStatus);
        return resp;
    }

    private HttpResponse<String> postAdmin(WebAuth auth, String path, Object body, int expectedStatus)
            throws IOException, InterruptedException {
        String cookie = AuthCookieService.ACCESS_TOKEN_COOKIE + "=" + auth.session().accessToken()
                + "; " + AuthCookieService.XSRF_COOKIE + "=" + auth.xsrf();
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Cookie", cookie)
                .header(AuthCookieService.XSRF_HEADER, auth.xsrf())
                .header("Origin", adminOrigin)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("POST %s: %s", path, resp.body()).isEqualTo(expectedStatus);
        return resp;
    }

    private HttpResponse<String> deleteAdmin(WebAuth auth, String path, int expectedStatus)
            throws IOException, InterruptedException {
        String cookie = AuthCookieService.ACCESS_TOKEN_COOKIE + "=" + auth.session().accessToken()
                + "; " + AuthCookieService.XSRF_COOKIE + "=" + auth.xsrf();
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Cookie", cookie)
                .header(AuthCookieService.XSRF_HEADER, auth.xsrf())
                .header("Origin", adminOrigin)
                .DELETE()
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("DELETE %s: %s", path, resp.body()).isEqualTo(expectedStatus);
        return resp;
    }

    private void grantEvidenceDelegation(UUID custodian, String action, UUID caseId, UUID ticketId, UUID fileId) {
        UUID grantId = UUID.randomUUID();
        createdDelegationIds.add(grantId);
        jdbcTemplate.update(
                """
                INSERT INTO identity.ops_delegation(
                    id, owner_realm, owner_id, action, case_id, source_id, source_revision, item_ids,
                    valid_from, valid_until, grantor_realm, grantor_id, basis_id)
                SELECT ?, 'APP', ?, ?, ?, ?, version, ARRAY[id],
                       now() - interval '1 minute', now() + interval '1 hour', 'MASTER', ?, ?
                FROM support.evidence
                WHERE id = ?
                """,
                grantId,
                custodian,
                action,
                caseId,
                ticketId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                fileId);
    }

    private static String extractCookieValue(List<String> setCookies, String name) {
        String prefix = name + "=";
        for (String header : setCookies) {
            for (String part : header.split(";")) {
                String trimmed = part.trim();
                if (trimmed.startsWith(prefix)) {
                    return trimmed.substring(prefix.length());
                }
            }
        }
        return null;
    }
}
