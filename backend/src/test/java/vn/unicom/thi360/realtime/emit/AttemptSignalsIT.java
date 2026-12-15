package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.CompleteResult;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.OutputDraft;
import vn.unicom.thi360.ai.domain.Failure;
import vn.unicom.thi360.ai.domain.LeaseToken;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.TaskState;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest;
import vn.unicom.thi360.attempt.api.SubmitAppealRequest;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.attempt.application.AttemptLifecycleService;
import vn.unicom.thi360.attempt.application.AttemptStaleWorker;
import vn.unicom.thi360.attempt.application.regrade.RegradeCaseService;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EndReason;
import vn.unicom.thi360.attempt.domain.PartCloseReason;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.audit.spi.AiTask;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.identity.spi.Permissions;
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
import vn.unicom.thi360.shared.security.SecurityProperties;

@Import(AttemptSignalsIT.ForwardingSinkConfig.class)
@TestPropertySource(properties = {
    "thi360.attempt.score-corrections.enabled=true",
    "thi360.realtime.windows.default=500ms",
    "thi360.realtime.windows.[ops.queues]=500ms"
})
class AttemptSignalsIT extends AbstractRealtimeStreamIT {

    private static final UUID SUBJECT_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000002");
    private static final UUID HSA_KIND = UUID.fromString("00000000-0000-7000-8200-000000000101");

    private static final Set<String> GRADING_PERMISSIONS = Set.of(
            StaffPermissionCodes.GRADING_VIEW,
            StaffPermissionCodes.GRADING_MODIFY,
            StaffPermissionCodes.GRADING_MANAGE);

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
    private AttemptGradingService attemptGradingService;

    @Autowired
    private AttemptLifecycleService attemptLifecycleService;

    @Autowired
    private AttemptStaleWorker attemptStaleWorker;

    @Autowired
    private AttemptRepository attemptRepository;

    @Autowired
    private AttemptPartRepository attemptPartRepository;

    @Autowired
    private RegradeCaseService regradeCaseService;

    @Autowired
    private LeasedTaskWriter leasedTaskWriter;

    @Autowired
    private EntitlementGrantService entitlementGrantService;

    @Autowired
    private EntitlementPort entitlementPort;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private SecurityProperties securityProperties;

    @BeforeEach
    void clearSink() throws InterruptedException {
        drainWithBarrier();
    }

    @Test
    void correctionPublishEmitsAfterCommitToOwner() throws Exception {
        LiveSession maker = provisionStaffAndLogin("rt.corr.maker", StaffPermissionCodes.GRADING_MODIFY);
        LiveSession reviewer = provisionStaffAndLogin("rt.corr.rev", StaffPermissionCodes.GRADING_MODIFY);
        LiveSession learner = provisionLearnerAndLogin("rt.corr.learner");

        UUID questionId = insertSingleChoiceQuestionTwoVersions();
        UUID attemptId = insertAndGradeSingleChoiceAttempt(learner.userId(), questionId, 1, "b", 1);

        drainWithBarrier();

        JsonNode created = postAdmin(
                maker,
                "/api/v1/admin/grading/corrections",
                Map.of(
                        "questionId", questionId,
                        "issuedVersion", 1,
                        "ruleVersion", 2,
                        "evidenceId", Ids.newId()));
        UUID correctionId = UUID.fromString(created.required("id").asText());

        postAdmin(maker, "/api/v1/admin/grading/corrections/" + correctionId + "/preview", Map.of("version", 0));

        UUID delegationId = Ids.newId();
        jdbcTemplate.update(
                """
                INSERT INTO identity.ops_delegation(
                    id, owner_realm, owner_id, action, case_id, source_id, source_revision,
                    item_ids, maker_realm, maker_id, valid_from, valid_until,
                    grantor_realm, grantor_id, basis_id
                ) VALUES (
                    ?, 'APP', ?, 'APPROVE_SCORE_CORRECTION', ?, ?, 1,
                    ?, 'APP', ?, clock_timestamp() - interval '1 minute',
                    clock_timestamp() + interval '1 hour', 'MASTER', ?, ?
                )
                """,
                delegationId,
                reviewer.userId(),
                correctionId,
                questionId,
                new SqlArrayValue("uuid", new UUID[] {attemptId}),
                maker.userId(),
                Ids.newId(),
                Ids.newId());

        postAdmin(
                reviewer,
                "/api/v1/admin/grading/corrections/" + correctionId + "/approval",
                Map.of("version", 1, "attemptIds", List.of(attemptId), "decision", "APPROVE"));

        List<Signal> prePublish = drainWithBarrier();
        assertThat(prePublish)
                .filteredOn(s -> s.topic() == Topic.ATTEMPT && attemptId.toString().equals(s.key()))
                .isEmpty();

        postAdmin(maker, "/api/v1/admin/grading/corrections/" + correctionId + "/publication", Map.of("version", 2));

        List<Signal> published = drainWithBarrier();
        List<Signal> attemptSignals = published.stream()
                .filter(s -> s.topic() == Topic.ATTEMPT && attemptId.toString().equals(s.key()))
                .toList();
        assertThat(attemptSignals)
                .as("published score correction must emit 1 attempt signal to owner")
                .hasSize(1);
        assertThat(attemptSignals.getFirst())
                .isEqualTo(new Signal(
                        Topic.ATTEMPT,
                        attemptId.toString(),
                        new Audience.Owner(learner.userId(), Realm.APP, null)));
    }

    @Test
    void lifecycleTransitionsMultiQuestionDedupAnswerExemptAndCompensated() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.life.learner");
        LiveSession opsAdmin = provisionStaffAndLogin("rt.life.ops", Permissions.ATTEMPT_COMPENSATE);

        UUID questionId = insertSingleChoiceQuestionTwoVersions();
        OpenAttemptFixture open = insertOpenAttemptWithMultipleQuestions(learner.userId(), questionId, 3);
        drainWithBarrier();

        putLearner(
                learner,
                "/api/v1/me/attempts/" + open.attemptId() + "/answers",
                open.editSessionId(),
                Map.of(
                        "changes", List.of(Map.of(
                                "itemId", open.itemIds().getFirst(),
                                "seq", 1,
                                "answer", Map.of("type", "SINGLE_CHOICE", "optionId", "a"))),
                        "position", Map.of("partId", open.partId(), "itemId", open.itemIds().getFirst())));
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.ATTEMPT && open.attemptId().toString().equals(s.key()))
                .isEmpty();

        attemptLifecycleService.closeAttempt(open.attemptId(), EndReason.SUBMITTED, Instant.now());
        List<Signal> closeSignals = drainWithBarrier().stream()
                .filter(s -> s.topic() == Topic.ATTEMPT && open.attemptId().toString().equals(s.key()))
                .toList();
        assertThat(closeSignals)
                .containsExactly(new Signal(
                        Topic.ATTEMPT,
                        open.attemptId().toString(),
                        new Audience.Owner(learner.userId(), Realm.APP, null)));

        attemptGradingService.gradeFinishedAttempt(open.attemptId());
        List<Signal> gradeSignals = drainWithBarrier().stream()
                .filter(s -> s.topic() == Topic.ATTEMPT && open.attemptId().toString().equals(s.key()))
                .toList();
        assertThat(gradeSignals)
                .containsExactly(new Signal(
                        Topic.ATTEMPT,
                        open.attemptId().toString(),
                        new Audience.Owner(learner.userId(), Realm.APP, null)));

        CompensatableAttemptFixture comp = insertFaultedCompensatableAttempt(learner.userId());
        drainWithBarrier();
        postAdminWithIdempotency(
                opsAdmin,
                "/api/v1/admin/attempts/" + comp.attemptId() + "/compensate",
                "comp-" + Ids.newId(),
                Map.of("reason", "Hệ thống lỗi sinh phần thi"));
        List<Signal> compSignals = drainWithBarrier().stream()
                .filter(s -> s.topic() == Topic.ATTEMPT && comp.attemptId().toString().equals(s.key()))
                .toList();
        assertThat(compSignals)
                .containsExactly(new Signal(
                        Topic.ATTEMPT,
                        comp.attemptId().toString(),
                        new Audience.Owner(learner.userId(), Realm.APP, null)));
    }

    @Test
    void startGenerateAndFinishFirstPartEmitAttemptPerCommittedTransaction() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.start.learner");
        UUID examId = insertTwoPartSequentialPublishedExam();
        AttemptTestFixtures.bindJdbc(jdbcTemplate);
        var grant = AttemptTestFixtures.grantExam(entitlementGrantService, learner.userId(), examId, 1, List.of(), 1);
        drainWithBarrier();

        JsonNode started = postLearnerWithIdempotency(
                learner,
                "/api/v1/me/attempts",
                "start-" + Ids.newId(),
                Map.of("entitlementId", grant.entitlementId()),
                202);
        UUID attemptId = UUID.fromString(started.required("attemptId").asText());
        assertThat(started.required("state").asText()).isEqualTo("STARTING");
        assertThat(started.required("resumed").asBoolean()).isFalse();

        Attempt opened = awaitAttemptState(attemptId, AttemptState.IN_PROGRESS, Duration.ofSeconds(15));
        assertThat(opened.getState()).isEqualTo(AttemptState.IN_PROGRESS);

        Signal expected = new Signal(
                Topic.ATTEMPT,
                attemptId.toString(),
                new Audience.Owner(learner.userId(), Realm.APP, null));

        List<Signal> startAndGenSignals = new ArrayList<>(
                awaitMatchingSignals(Topic.ATTEMPT, attemptId.toString(), 2, Duration.ofSeconds(5)));
        for (Signal trailing : drainWithBarrier()) {
            if (trailing.topic() == Topic.ATTEMPT && attemptId.toString().equals(trailing.key())) {
                startAndGenSignals.add(trailing);
            }
        }
        assertThat(startAndGenSignals)
                .as("start (STARTING) and generation (IN_PROGRESS) must each emit 1 attempt signal to owner")
                .containsExactly(expected, expected);

        List<AttemptPart> initialParts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptId);
        assertThat(initialParts).hasSize(2);
        assertThat(initialParts.get(0).getState()).isEqualTo(PartState.OPEN);
        assertThat(initialParts.get(1).getState()).isEqualTo(PartState.PENDING);

        JsonNode claimed = postLearner(learner, "/api/v1/me/attempts/" + attemptId + "/session", null, Map.of());
        UUID sessionId = UUID.fromString(claimed.required("sessionId").asText());
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.ATTEMPT && attemptId.toString().equals(s.key()))
                .isEmpty();

        UUID firstPartId = initialParts.get(0).getId();
        postLearner(
                learner,
                "/api/v1/me/attempts/" + attemptId + "/parts/" + firstPartId + "/finish",
                sessionId,
                Map.of("finalAnswers", List.of()));

        List<Signal> finishPartSignals = drainWithBarrier().stream()
                .filter(s -> s.topic() == Topic.ATTEMPT && attemptId.toString().equals(s.key()))
                .toList();
        assertThat(finishPartSignals)
                .as("finishing part 1 of a 2-part attempt must emit 1 attempt signal to owner")
                .containsExactly(expected);

        Attempt afterPart1 = attemptRepository.findById(attemptId).orElseThrow();
        assertThat(afterPart1.getState()).isEqualTo(AttemptState.IN_PROGRESS);
        assertThat(afterPart1.getFinishedAt()).isNull();

        List<AttemptPart> updatedParts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptId);
        assertThat(updatedParts).hasSize(2);
        assertThat(updatedParts.get(0).getState()).isEqualTo(PartState.CLOSED);
        assertThat(updatedParts.get(0).getCloseReason()).isEqualTo(PartCloseReason.FINISHED);
        assertThat(updatedParts.get(1).getState()).isEqualTo(PartState.OPEN);
    }

    @Test
    void gradingQueueOperationsEmitOpsQueuesAndDraftDoesNotEmitAttempt() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.grade.learner");
        LiveSession grader = provisionStaffAndLogin(
                "rt.grade.grader", StaffPermissionCodes.GRADING_MODIFY, StaffPermissionCodes.GRADING_MANAGE);
        LiveSession manager = provisionStaffAndLogin("rt.grade.mgr", StaffPermissionCodes.GRADING_MANAGE);

        UUID essayQuestionId = insertEssayQuestionWithRubric();
        EssayFixture essay = insertGradingEssayAttempt(learner.userId(), essayQuestionId);
        drainWithBarrier();

        attemptGradingService.gradeFinishedAttempt(essay.attemptId());
        List<Signal> pendingSignals = drainWithBarrier();
        assertThat(pendingSignals)
                .contains(new Signal(
                        Topic.ATTEMPT,
                        essay.attemptId().toString(),
                        new Audience.Owner(learner.userId(), Realm.APP, null)))
                .contains(new Signal(Topic.OPS_QUEUES, null, new Audience.Staff(GRADING_PERMISSIONS, null)));

        putAdmin(
                manager,
                "/api/v1/admin/grading/assignments",
                Map.of("itemIds", List.of(essay.itemId()), "assigneeId", grader.userId()));
        List<Signal> assignSignals = drainWithBarrier();
        assertThat(assignSignals)
                .filteredOn(s -> s.topic() == Topic.OPS_QUEUES)
                .containsExactly(new Signal(Topic.OPS_QUEUES, null, new Audience.Staff(GRADING_PERMISSIONS, null)));
        assertThat(assignSignals).filteredOn(s -> s.topic() == Topic.ATTEMPT).isEmpty();

        JsonNode claimed = postAdmin(grader, "/api/v1/admin/grading/items/" + essay.itemId() + "/claim", Map.of());
        long draftVersion = claimed.required("version").asLong();
        List<Signal> claimSignals = drainWithBarrier();
        assertThat(claimSignals).filteredOn(s -> s.topic() == Topic.OPS_QUEUES).hasSize(1);
        assertThat(claimSignals).filteredOn(s -> s.topic() == Topic.ATTEMPT).isEmpty();

        putAdmin(
                grader,
                "/api/v1/admin/grading/items/" + essay.itemId(),
                Map.of(
                        "criteria", List.of(Map.of("id", "c1", "points", 7.0)),
                        "points", 7.0,
                        "comment", "Nháp chấm",
                        "expectedVersion", draftVersion));
        List<Signal> draftSignals = drainWithBarrier();
        assertThat(draftSignals).filteredOn(s -> s.topic() == Topic.OPS_QUEUES).hasSize(1);
        assertThat(draftSignals).filteredOn(s -> s.topic() == Topic.ATTEMPT).isEmpty();

        postAdmin(
                grader,
                "/api/v1/admin/grading/items/" + essay.itemId() + "/finalize",
                Map.of(
                        "criteria", List.of(Map.of("id", "c1", "points", 8.0)),
                        "points", 8.0,
                        "comment", "Đạt yêu cầu"));
        List<Signal> finalizeSignals = drainWithBarrier();
        assertThat(finalizeSignals)
                .contains(new Signal(
                        Topic.ATTEMPT,
                        essay.attemptId().toString(),
                        new Audience.Owner(learner.userId(), Realm.APP, null)))
                .contains(new Signal(Topic.OPS_QUEUES, null, new Audience.Staff(GRADING_PERMISSIONS, null)))
                .contains(new Signal(
                        Topic.LEARNER_BELL, null, new Audience.Owner(learner.userId(), Realm.APP, null)));

        regradeCaseService.submitAppeal(
                learner.userId(),
                essay.attemptId(),
                new SubmitAppealRequest(
                        List.of(essay.itemId()), "Đề nghị phúc khảo lại phần lập luận ở câu tự luận này."),
                "appeal-" + Ids.newId());
        List<Signal> appealSignals = drainWithBarrier();
        assertThat(appealSignals)
                .contains(new Signal(
                        Topic.ATTEMPT,
                        essay.attemptId().toString(),
                        new Audience.Owner(learner.userId(), Realm.APP, null)))
                .contains(new Signal(Topic.OPS_QUEUES, null, new Audience.Staff(GRADING_PERMISSIONS, null)));

        UUID caseId = jdbcTemplate.queryForObject(
                "SELECT id FROM attempt.regrade_case WHERE attempt_id = ?", UUID.class, essay.attemptId());
        postAdmin(
                manager,
                "/api/v1/admin/grading/appeals/" + caseId + "/decision",
                new RegradeDecisionRequest(RegradeDecisionRequest.Decision.APPROVE, grader.userId(), null, 0L));
        List<Signal> decideSignals = drainWithBarrier();
        assertThat(decideSignals)
                .contains(new Signal(
                        Topic.ATTEMPT,
                        essay.attemptId().toString(),
                        new Audience.Owner(learner.userId(), Realm.APP, null)))
                .contains(new Signal(Topic.OPS_QUEUES, null, new Audience.Staff(GRADING_PERMISSIONS, null)));
    }

    @Test
    void repeatedUnassignDoesNotEmitOpsQueuesAndDueChangeStillEmits() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.unassign.learner");
        LiveSession grader = provisionStaffAndLogin("rt.unassign.grader", StaffPermissionCodes.GRADING_MODIFY);
        LiveSession manager = provisionStaffAndLogin("rt.unassign.mgr", StaffPermissionCodes.GRADING_MANAGE);

        UUID essayQuestionId = insertEssayQuestionWithRubric();
        EssayFixture essay = insertGradingEssayAttempt(learner.userId(), essayQuestionId);
        attemptGradingService.gradeFinishedAttempt(essay.attemptId());
        drainWithBarrier();

        JsonNode assigned = putAdmin(
                manager,
                "/api/v1/admin/grading/assignments",
                Map.of("itemIds", List.of(essay.itemId()), "assigneeId", grader.userId()));
        assertThat(assigned.path("results").get(0).path("outcome").asText()).isEqualTo("ASSIGNED");
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.OPS_QUEUES)
                .containsExactly(new Signal(Topic.OPS_QUEUES, null, new Audience.Staff(GRADING_PERMISSIONS, null)));
        long versionAfterAssign = jdbcTemplate.queryForObject(
                "SELECT version FROM attempt.essay_assignment WHERE item_id = ?", Long.class, essay.itemId());

        Map<String, Object> unassignBody = new LinkedHashMap<>();
        unassignBody.put("itemIds", List.of(essay.itemId()));
        unassignBody.put("assigneeId", null);
        unassignBody.put("dueAt", null);

        JsonNode firstUnassign = putAdmin(manager, "/api/v1/admin/grading/assignments", unassignBody);
        assertThat(firstUnassign.path("results").get(0).path("outcome").asText()).isEqualTo("UNASSIGNED");
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.OPS_QUEUES)
                .containsExactly(new Signal(Topic.OPS_QUEUES, null, new Audience.Staff(GRADING_PERMISSIONS, null)));
        long versionAfterFirstUnassign = jdbcTemplate.queryForObject(
                "SELECT version FROM attempt.essay_assignment WHERE item_id = ?", Long.class, essay.itemId());
        assertThat(versionAfterFirstUnassign).isGreaterThan(versionAfterAssign);
        Instant dueAfterFirstUnassign = jdbcTemplate.queryForObject(
                "SELECT due_at FROM attempt.essay_assignment WHERE item_id = ?", Timestamp.class, essay.itemId())
                .toInstant();
        Integer unassignAuditsBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = 'audit' "
                        + "AND payload->>'action' = 'ESSAY_UNASSIGNED' AND payload->>'targetId' = ?",
                Integer.class,
                essay.itemId().toString());
        assertThat(unassignAuditsBefore).isEqualTo(1);

        JsonNode repeatedUnassign = putAdmin(manager, "/api/v1/admin/grading/assignments", unassignBody);
        assertThat(repeatedUnassign.path("results").get(0).path("outcome").asText()).isEqualTo("UNASSIGNED");
        long versionAfterRepeatUnassign = jdbcTemplate.queryForObject(
                "SELECT version FROM attempt.essay_assignment WHERE item_id = ?", Long.class, essay.itemId());
        assertThat(versionAfterRepeatUnassign).isEqualTo(versionAfterFirstUnassign);
        Integer unassignAuditsAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = 'audit' "
                        + "AND payload->>'action' = 'ESSAY_UNASSIGNED' AND payload->>'targetId' = ?",
                Integer.class,
                essay.itemId().toString());
        assertThat(unassignAuditsAfter).isEqualTo(2);
        List<Signal> repeatSignals = drainWithBarrier();
        assertThat(repeatSignals)
                .as("repeated unassign without state change must not emit ops.queues")
                .filteredOn(s -> s.topic() == Topic.OPS_QUEUES)
                .isEmpty();

        Instant newDueAt = dueAfterFirstUnassign.plus(Duration.ofDays(2));
        Map<String, Object> dueOnlyBody = new LinkedHashMap<>();
        dueOnlyBody.put("itemIds", List.of(essay.itemId()));
        dueOnlyBody.put("assigneeId", null);
        dueOnlyBody.put("dueAt", newDueAt.toString());

        JsonNode dueChanged = putAdmin(manager, "/api/v1/admin/grading/assignments", dueOnlyBody);
        assertThat(dueChanged.path("results").get(0).path("outcome").asText()).isEqualTo("UNASSIGNED");
        long versionAfterDueChange = jdbcTemplate.queryForObject(
                "SELECT version FROM attempt.essay_assignment WHERE item_id = ?", Long.class, essay.itemId());
        assertThat(versionAfterDueChange).isGreaterThan(versionAfterRepeatUnassign);
        List<Signal> dueChangeSignals = drainWithBarrier();
        assertThat(dueChangeSignals)
                .as("changing dueAt on unassigned item must still emit ops.queues")
                .filteredOn(s -> s.topic() == Topic.OPS_QUEUES)
                .containsExactly(new Signal(Topic.OPS_QUEUES, null, new Audience.Staff(GRADING_PERMISSIONS, null)));
    }

    @Test
    void rollbackEmitsNothing() throws Exception {
        UUID ownerId = Ids.newId();
        UUID questionId = insertSingleChoiceQuestionTwoVersions();
        UUID attemptId = insertAndGradeSingleChoiceAttempt(ownerId, questionId, 1, "a", 2);
        drainWithBarrier();

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            Attempt locked = attemptRepository.findByIdForUpdate(attemptId).orElseThrow();
            attemptGradingService.reaggregateLockedAttempt(locked, Instant.now());
            status.setRollbackOnly();
        });

        List<Signal> signals = drainWithBarrier();
        assertThat(signals)
                .filteredOn(s -> s.topic() == Topic.ATTEMPT && attemptId.toString().equals(s.key()))
                .isEmpty();
    }

    @Test
    void lostLeaseEmitsNothing() throws Exception {
        assertThat(attemptStaleWorker.sweepStaleStarting()).isGreaterThanOrEqualTo(0);
        drainWithBarrier();

        UUID ownerId = Ids.newId();
        UUID attemptId = Ids.newId();
        UUID taskId = Ids.newId();
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                INSERT INTO ai.task (
                    id, feature, result_key, owner_id, subject, locale, fingerprint,
                    state, created_at, calls_sent, lease_epoch, lease_until
                ) VALUES (?, 'EXPLANATION', ?, ?, ?::jsonb, 'vi', 'fp-lost', 'RUNNING', ?, 1, 2, ?)
                """,
                taskId,
                "EXPL:lost:" + taskId,
                ownerId,
                "{\"attemptId\":\"" + attemptId + "\"}",
                Timestamp.from(now),
                Timestamp.from(now.plusSeconds(60)));

        LeaseToken staleToken = new LeaseToken(taskId, 1L);
        TaskRow row = new TaskRow(
                taskId,
                TaskFeature.EXPLANATION,
                "EXPL:lost:" + taskId,
                ownerId,
                Map.of("attemptId", attemptId.toString()),
                "vi",
                "fp-lost",
                TaskState.RUNNING,
                null,
                1L,
                1,
                1L,
                now.plusSeconds(60),
                now,
                now,
                null);
        CompleteResult completed = leasedTaskWriter.completeMainTask(
                staleToken,
                new OutputDraft(row, null, Map.of("whyCorrect", "ok"), 1, 1, List.of(), AiTask.Feature.EXPLANATION),
                () -> true,
                null,
                now);
        assertThat(completed.applied()).isFalse();

        int failed = leasedTaskWriter.failTask(staleToken, row, Failure.TIMEOUT, now, null);
        assertThat(failed).isZero();

        List<Signal> signals = drainWithBarrier();
        assertThat(signals)
                .filteredOn(s -> s.topic() == Topic.ATTEMPT && attemptId.toString().equals(s.key()))
                .isEmpty();
    }

    @Test
    void realStreamRecipients() throws Exception {
        LiveSession owner = provisionLearnerAndLogin("rt.stream.att.owner");
        LiveSession otherLearner = provisionLearnerAndLogin("rt.stream.att.other");
        LiveSession grader = provisionStaffAndLogin("rt.stream.att.grader", StaffPermissionCodes.GRADING_VIEW);
        LiveSession auditOnly = provisionStaffAndLogin("rt.stream.att.audit", StaffPermissionCodes.AUDIT_VIEW);
        LiveSession manager = provisionStaffAndLogin("rt.stream.att.mgr", StaffPermissionCodes.GRADING_MANAGE);
        LiveSession platform = loginPlatformAdmin();

        UUID questionId = insertSingleChoiceQuestionTwoVersions();
        UUID essayQuestionId = insertEssayQuestionWithRubric();
        OpenAttemptFixture openAttempt = insertOpenAttemptWithMultipleQuestions(owner.userId(), questionId, 1);
        EssayFixture essay = insertGradingEssayAttempt(owner.userId(), essayQuestionId);
        attemptGradingService.gradeFinishedAttempt(essay.attemptId());
        UUID lockAttemptId = insertAndGradeSingleChoiceAttempt(owner.userId(), questionId, 1, "a", 1);
        drainWithBarrier();

        try (var ownerConn = openAndAwaitReady("/api/v1/me/events", owner.cookieHeader());
                var otherConn = openAndAwaitReady("/api/v1/me/events", otherLearner.cookieHeader());
                var graderConn = openAndAwaitReady("/api/v1/admin/events", grader.cookieHeader());
                var auditConn = openAndAwaitReady("/api/v1/admin/events", auditOnly.cookieHeader());
                var platformConn = openAndAwaitReady("/api/v1/admin/events", platform.cookieHeader())) {

            assertRecipients(
                    () -> attemptLifecycleService.closeAttempt(
                            openAttempt.attemptId(), EndReason.SUBMITTED, Instant.now()),
                    Topic.ATTEMPT,
                    openAttempt.attemptId().toString(),
                    List.of(ownerConn),
                    List.of(otherConn, graderConn, platformConn));

            long assignmentVersion = jdbcTemplate.queryForObject(
                    "SELECT version FROM attempt.essay_assignment WHERE item_id = ?", Long.class, essay.itemId());
            assertRecipients(
                    () -> {
                        try {
                            putAdmin(
                                    manager,
                                    "/api/v1/admin/grading/items/" + essay.itemId() + "/due",
                                    Map.of(
                                            "dueAt", Instant.now().plus(Duration.ofDays(3)).toString(),
                                            "version", assignmentVersion));
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    },
                    Topic.OPS_QUEUES,
                    null,
                    List.of(graderConn, platformConn),
                    List.of(auditConn, ownerConn));

            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.executeWithoutResult(status -> {
                Attempt locked = attemptRepository.findByIdForUpdate(lockAttemptId).orElseThrow();
                attemptGradingService.reaggregateLockedAttempt(locked, Instant.now());
            });
            RealtimeStreamClient.SseFrame leading = ownerConn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(leading).isNotNull();
            assertThat(leading.event()).isEqualTo("attempt");
            assertThat(leading.key()).isEqualTo(lockAttemptId.toString());

            tx.executeWithoutResult(status -> {
                Attempt locked = attemptRepository.findByIdForUpdate(lockAttemptId).orElseThrow();
                attemptGradingService.reaggregateLockedAttempt(locked, Instant.now());
            });
            jdbcTemplate.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", owner.userId());

            assertThat(ownerConn.pollNonPingFrame(Duration.ofMillis(900))).isNull();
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

    private JsonNode postAdmin(LiveSession actor, String path, Object body) throws Exception {
        return sendJson("POST", path, actor, null, null, body);
    }

    private JsonNode postAdminWithIdempotency(LiveSession actor, String path, String idempotencyKey, Object body)
            throws Exception {
        return sendJson("POST", path, actor, idempotencyKey, null, body);
    }

    private JsonNode putAdmin(LiveSession actor, String path, Object body) throws Exception {
        return sendJson("PUT", path, actor, null, null, body);
    }

    private JsonNode postLearner(LiveSession learner, String path, UUID editSessionId, Object body) throws Exception {
        return sendJson("POST", path, learner, null, editSessionId, body, 200);
    }

    private JsonNode postLearnerWithIdempotency(
            LiveSession learner, String path, String idempotencyKey, Object body, int expectedStatus)
            throws Exception {
        return sendJson("POST", path, learner, idempotencyKey, null, body, expectedStatus);
    }

    private JsonNode putLearner(LiveSession learner, String path, UUID editSessionId, Object body) throws Exception {
        return sendJson("PUT", path, learner, null, editSessionId, body, 200);
    }

    private JsonNode sendJson(
            String method, String path, LiveSession actor, String idempotencyKey, UUID attemptSessionId, Object body)
            throws Exception {
        return sendJson(method, path, actor, idempotencyKey, attemptSessionId, body, 200);
    }

    private JsonNode sendJson(
            String method,
            String path,
            LiveSession actor,
            String idempotencyKey,
            UUID attemptSessionId,
            Object body,
            int expectedStatus)
            throws Exception {
        String payload = objectMapper.writeValueAsString(body);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + actor.accessToken())
                .header("Origin", securityProperties.adminOrigins().getFirst())
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(payload));
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        if (attemptSessionId != null) {
            builder.header("X-Attempt-Session", attemptSessionId.toString());
        }
        HttpResponse<String> resp = HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("%s %s body=%s", method, path, resp.body()).isEqualTo(expectedStatus);
        return objectMapper.readTree(resp.body());
    }

    private Attempt awaitAttemptState(UUID attemptId, AttemptState target, Duration timeout)
            throws InterruptedException {
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadlineNanos) {
            Attempt current = attemptRepository.findById(attemptId).orElse(null);
            if (current != null && current.getState() == target) {
                return current;
            }
            if (current != null && current.getState() == AttemptState.ABORTED) {
                throw new AssertionError(
                        "Attempt " + attemptId + " aborted unexpectedly: " + current.getAbortReason());
            }
            Thread.sleep(25);
        }
        Attempt latest = attemptRepository.findById(attemptId).orElse(null);
        throw new AssertionError(
                "Timed out waiting for attempt "
                        + attemptId
                        + " to reach "
                        + target
                        + ", actual="
                        + (latest == null ? "MISSING" : latest.getState()));
    }

    private List<Signal> awaitMatchingSignals(Topic topic, String key, int expectedCount, Duration timeout)
            throws InterruptedException {
        List<Signal> matched = new ArrayList<>();
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        while (matched.size() < expectedCount) {
            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0) {
                break;
            }
            Duration step = Duration.ofNanos(Math.min(remainingNanos, Duration.ofMillis(250).toNanos()));
            try {
                Signal next = signalSink.awaitNext(step);
                if (next.topic() == topic && Objects.equals(key, next.key())) {
                    matched.add(next);
                }
            } catch (AssertionError ignored) {
                // Keep polling until overall deadline.
            }
        }
        return List.copyOf(matched);
    }

    private UUID insertTwoPartSequentialPublishedExam() throws Exception {
        UUID subjectId = Ids.newId();
        String subjectCode = "RTS5_" + subjectId.toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        jdbcTemplate.update(
                """
                INSERT INTO catalog.catalog_item(
                    id, group_id, code, code_normalized, value, name_vi, name_en,
                    display_order, status, is_system, depth, path
                ) VALUES (
                    ?, ?, ?, ?, (SELECT coalesce(max(value), 0) + 1 FROM catalog.catalog_item WHERE group_id = ?),
                    'Realtime S5 Subject', 'Realtime S5 Subject', 0, 1, false, 1, ?
                )
                """,
                subjectId,
                SUBJECT_GROUP,
                subjectCode,
                subjectCode.toLowerCase(Locale.ROOT),
                SUBJECT_GROUP,
                "/" + subjectId + "/");

        Timestamp now = Timestamp.from(Instant.now());
        String qSnapshot = objectMapper.writeValueAsString(Map.of(
                "content", "<p>Realtime S5 start fixture question</p>",
                "points", 1,
                "body", Map.of(
                        "type", "SINGLE_CHOICE",
                        "options", List.of(
                                Map.of("id", "a", "content", "<p>A</p>", "correct", true),
                                Map.of("id", "b", "content", "<p>B</p>", "correct", false),
                                Map.of("id", "c", "content", "<p>C</p>", "correct", false),
                                Map.of("id", "d", "content", "<p>D</p>", "correct", false)))));
        for (int i = 0; i < 4; i++) {
            UUID qId = Ids.newId();
            String qCode = "QRTS5-" + qId.toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
            jdbcTemplate.update(
                    """
                    INSERT INTO questionbank.question (
                        id, code, type, status, subject_item_id, points, current_version_no,
                        content_text, search_text, has_solution, created_at, updated_at, revision
                    ) VALUES (?, ?, 'SINGLE_CHOICE', 'READY', ?, 1.00, 1, 'Realtime S5 question', ?, false, ?, ?, 0)
                    """,
                    qId, qCode, subjectId, qCode.toLowerCase(Locale.ROOT), now, now);
            jdbcTemplate.update(
                    """
                    INSERT INTO questionbank.question_version (question_id, version_no, snapshot, saved_at, ready_at)
                    VALUES (?, 1, ?::jsonb, ?, ?)
                    """,
                    qId, qSnapshot, now, now);
        }

        UUID examId = Ids.newId();
        String examCode = "EXRTS5-" + examId.toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        jdbcTemplate.update(
                """
                INSERT INTO exam.exam(
                    id, code, code_normalized, name, kind_item_id, scope, timing,
                    navigation_mode, duration_minutes, max_score, practice_scoring,
                    status, serving_version, check_status, question_count, has_unpublished_changes
                ) VALUES (
                    ?, ?, ?, 'Realtime Two-Part Fixture', ?, 'FULL', 'SHARED',
                    'SEQUENTIAL', 60, 2.00, 'RAW',
                    'PUBLISHED', 1, 'VALID', 2, false
                )
                """,
                examId, examCode, examCode.toLowerCase(Locale.ROOT), HSA_KIND);

        String configJson = objectMapper.writeValueAsString(Map.of(
                "code", examCode,
                "name", "Realtime Two-Part Fixture",
                "kindItemId", HSA_KIND.toString(),
                "kindCode", "HSA",
                "scope", "FULL",
                "timing", "SHARED",
                "navigationMode", "SEQUENTIAL",
                "durationMinutes", 60,
                "maxScore", 2,
                "practiceScoring", "RAW"));
        String partsJson = objectMapper.writeValueAsString(Map.of(
                "parts", List.of(
                        publishedPartSpec("p1", 1, "Phần 1", "s1", "b1", subjectCode),
                        publishedPartSpec("p2", 2, "Phần 2", "s2", "b2", subjectCode))));

        jdbcTemplate.update(
                """
                INSERT INTO exam.exam_version(
                    id, exam_id, version_no, config, parts, published_path_ids, serving_path_ids,
                    check_run_id, state, status, published_at, published_by
                ) VALUES (
                    ?, ?, 1, ?::jsonb, ?::jsonb, ARRAY['default']::text[], ARRAY['default']::text[],
                    ?, 'SERVING', 'PUBLISHED', ?, ?
                )
                """,
                Ids.newId(), examId, configJson, partsJson, Ids.newId(), now, Ids.newId());
        return examId;
    }

    private static Map<String, Object> publishedPartSpec(
            String partId, int order, String name, String sectionId, String blockId, String subjectCode) {
        Map<String, Object> participation = new LinkedHashMap<>();
        participation.put("mode", "ALL");
        participation.put("choose", null);

        Map<String, Object> pathEntry = new LinkedHashMap<>();
        pathEntry.put("pathId", "default");
        pathEntry.put("questionCount", 1);
        pathEntry.put("maxPoints", 1);
        pathEntry.put("durationMinutes", null);

        Map<String, Object> part = new LinkedHashMap<>();
        part.put("id", partId);
        part.put("order", order);
        part.put("name", name);
        part.put("questionCount", 1);
        part.put("questionCountOnPaper", 1);
        part.put("questionCountRequired", 1);
        part.put("maxPoints", 1);
        part.put("participation", participation);
        part.put("sections", List.of(Map.of(
                "id", sectionId,
                "subjectCode", subjectCode,
                "questionCount", 1,
                "blocks", List.of(Map.of(
                        "id", blockId,
                        "questionType", "SINGLE_CHOICE",
                        "questionCount", 1)))));
        part.put("options", List.of());
        part.put("paths", List.of(pathEntry));
        return part;
    }

    private UUID insertSingleChoiceQuestionTwoVersions() throws Exception {
        UUID questionId = Ids.newId();
        String code = "QRT-" + questionId.toString().replace("-", "").substring(0, 10).toUpperCase();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                """
                INSERT INTO questionbank.question (
                    id, code, type, status, points, current_version_no,
                    content_text, search_text, has_solution, created_at, updated_at, revision
                ) VALUES (?, ?, 'SINGLE_CHOICE', 'READY', 1.00, 2, 'Correction fixture', ?, false, ?, ?, 0)
                """,
                questionId, code, code.toLowerCase(), now, now);
        String v1 = objectMapper.writeValueAsString(Map.of(
                "content", "<p>Correction fixture</p>",
                "body", Map.of(
                        "type", "SINGLE_CHOICE",
                        "options", List.of(
                                Map.of("id", "a", "content", "<p>A</p>", "correct", true),
                                Map.of("id", "b", "content", "<p>B</p>", "correct", false)))));
        String v2 = objectMapper.writeValueAsString(Map.of(
                "content", "<p>Correction fixture</p>",
                "body", Map.of(
                        "type", "SINGLE_CHOICE",
                        "options", List.of(
                                Map.of("id", "a", "content", "<p>A</p>", "correct", false),
                                Map.of("id", "b", "content", "<p>B</p>", "correct", true)))));
        jdbcTemplate.update(
                """
                INSERT INTO questionbank.question_version (question_id, version_no, snapshot, saved_at, ready_at)
                VALUES (?, 1, ?::jsonb, ?, ?), (?, 2, ?::jsonb, ?, ?)
                """,
                questionId, v1, now, now, questionId, v2, now, now);
        return questionId;
    }

    private UUID insertEssayQuestionWithRubric() throws Exception {
        UUID questionId = Ids.newId();
        String code = "QES-" + questionId.toString().replace("-", "").substring(0, 10).toUpperCase();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                """
                INSERT INTO questionbank.question (
                    id, code, type, status, points, current_version_no,
                    content_text, search_text, has_solution, created_at, updated_at, revision
                ) VALUES (?, ?, 'ESSAY', 'READY', 10.00, 1, 'Essay fixture', ?, false, ?, ?, 0)
                """,
                questionId, code, code.toLowerCase(), now, now);
        String snapshot = objectMapper.writeValueAsString(Map.of(
                "content", "<p>Viết đoạn văn phân tích.</p>",
                "body", Map.of(
                        "type", "ESSAY",
                        "gradingGuide", "Chấm theo ý chính",
                        "rubric", List.of(Map.of("id", "c1", "description", "Nội dung", "points", 10)))));
        jdbcTemplate.update(
                """
                INSERT INTO questionbank.question_version (question_id, version_no, snapshot, saved_at, ready_at)
                VALUES (?, 1, ?::jsonb, ?, ?)
                """,
                questionId, snapshot, now, now);
        return questionId;
    }

    private UUID insertAndGradeSingleChoiceAttempt(
            UUID ownerId, UUID questionId, int versionNo, String chosenOption, int itemCount) {
        UUID attemptId = Ids.newId();
        UUID partId = Ids.newId();
        BigDecimal maxScore = BigDecimal.valueOf(itemCount);
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt(
                    id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name,
                    exam_kind_code, scope, timing, navigation_mode, seed, generation_token, state,
                    started_at, finished_at, practice_scoring, max_score
                ) VALUES (
                    ?, ?, ?, 1, ?, ?, 'Realtime Correction Fixture',
                    'HSA', 'PART', 'SHARED', 'SEQUENTIAL', 1, ?, 'GRADING',
                    now(), now(), 'RAW', ?
                )
                """,
                attemptId, ownerId, Ids.newId(), Ids.newId(), Ids.newId(), Ids.newId(), maxScore);
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt_part(
                    id, attempt_id, part_code, part_name, ord, max_points, question_count_required, state, seed
                ) VALUES (?, ?, 'P1', 'Phần 1', 0, ?, ?, 'CLOSED', 1)
                """,
                partId, attemptId, maxScore, itemCount);
        for (int i = 0; i < itemCount; i++) {
            jdbcTemplate.update(
                    """
                    INSERT INTO attempt.attempt_item(
                        id, attempt_id, part_id, section_id, block_id, ord, unit_count, question_id,
                        question_version_no, question_type, points_max, answer
                    ) VALUES (?, ?, ?, 's', 'b', ?, 1, ?, ?, 'SINGLE_CHOICE', 1.00, ?::jsonb)
                    """,
                    Ids.newId(),
                    attemptId,
                    partId,
                    i,
                    questionId,
                    versionNo,
                    "{\"type\":\"SINGLE_CHOICE\",\"optionId\":\"" + chosenOption + "\"}");
        }
        attemptGradingService.gradeFinishedAttempt(attemptId);
        return attemptId;
    }

    private OpenAttemptFixture insertOpenAttemptWithMultipleQuestions(UUID ownerId, UUID questionId, int count) {
        UUID examId = Ids.newId();
        UUID attemptId = Ids.newId();
        UUID partId = Ids.newId();
        UUID editSessionId = Ids.newId();
        AttemptTestFixtures.bindJdbc(jdbcTemplate);
        var grant = AttemptTestFixtures.grantExam(entitlementGrantService, ownerId, examId, 1, List.of(), 1);
        entitlementPort.reserve(ownerId, grant.entitlementId(), attemptId);

        BigDecimal maxScore = BigDecimal.valueOf(count);
        Timestamp now = Timestamp.from(Instant.now());
        Timestamp deadline = Timestamp.from(Instant.now().plus(Duration.ofMinutes(30)));
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt(
                    id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name,
                    exam_kind_code, scope, timing, navigation_mode, seed, generation_token, state,
                    started_at, deadline_at, edit_session_id, edit_session_seen_at, practice_scoring, max_score
                ) VALUES (
                    ?, ?, ?, 1, ?, ?, 'Realtime Open Fixture',
                    'HSA', 'PART', 'SHARED', 'SEQUENTIAL', 1, ?, 'IN_PROGRESS',
                    ?, ?, ?, ?, 'RAW', ?
                )
                """,
                attemptId, ownerId, examId, grant.entitlementId(), grant.grantId(), Ids.newId(),
                now, deadline, editSessionId, now, maxScore);
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt_part(
                    id, attempt_id, part_code, part_name, ord, max_points, question_count_required,
                    state, started_at, deadline_at, seed
                ) VALUES (?, ?, 'P1', 'Phần 1', 0, ?, ?, 'OPEN', ?, ?, 1)
                """,
                partId, attemptId, maxScore, count, now, deadline);
        List<UUID> itemIds = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            UUID itemId = Ids.newId();
            itemIds.add(itemId);
            jdbcTemplate.update(
                    """
                    INSERT INTO attempt.attempt_item(
                        id, attempt_id, part_id, section_id, block_id, ord, unit_count, question_id,
                        question_version_no, question_type, points_max, answer
                    ) VALUES (?, ?, ?, 's', 'b', ?, 1, ?, 1, 'SINGLE_CHOICE', 1.00, ?::jsonb)
                    """,
                    itemId, attemptId, partId, i, questionId, "{\"type\":\"SINGLE_CHOICE\",\"optionId\":\"a\"}");
        }
        return new OpenAttemptFixture(attemptId, partId, editSessionId, List.copyOf(itemIds));
    }

    private EssayFixture insertGradingEssayAttempt(UUID ownerId, UUID questionId) {
        UUID attemptId = Ids.newId();
        UUID partId = Ids.newId();
        UUID itemId = Ids.newId();
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt(
                    id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name,
                    exam_kind_code, scope, timing, navigation_mode, seed, generation_token, state,
                    started_at, finished_at, practice_scoring, max_score
                ) VALUES (
                    ?, ?, ?, 1, ?, ?, 'Realtime Essay Queue Fixture',
                    'BCA', 'PART', 'SHARED', 'SEQUENTIAL', 1, ?, 'GRADING',
                    now(), now(), 'RAW', 10.00
                )
                """,
                attemptId, ownerId, Ids.newId(), Ids.newId(), Ids.newId(), Ids.newId());
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt_part(
                    id, attempt_id, part_code, part_name, ord, max_points, question_count_required, state, seed
                ) VALUES (?, ?, 'P1', 'Tự luận', 0, 10.00, 1, 'CLOSED', 1)
                """,
                partId, attemptId);
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt_item(
                    id, attempt_id, part_id, section_id, block_id, ord, display_no, unit_count, question_id,
                    question_version_no, question_type, points_max, answer
                ) VALUES (?, ?, ?, 's', 'b', 0, 1, 1, ?, 1, 'ESSAY', 10.00, ?::jsonb)
                """,
                itemId,
                attemptId,
                partId,
                questionId,
                "{\"type\":\"ESSAY\",\"html\":\"<p>Bài tự luận mẫu đủ dài</p>\",\"wordCount\":6}");
        return new EssayFixture(attemptId, partId, itemId);
    }

    private CompensatableAttemptFixture insertFaultedCompensatableAttempt(UUID ownerId) {
        UUID examId = Ids.newId();
        UUID attemptId = Ids.newId();
        UUID partId = Ids.newId();
        UUID evidenceEventId = Ids.newId();
        AttemptTestFixtures.bindJdbc(jdbcTemplate);
        var grant = AttemptTestFixtures.grantExam(entitlementGrantService, ownerId, examId, 1, List.of(), 1);
        entitlementPort.reserve(ownerId, grant.entitlementId(), attemptId);
        entitlementPort.confirmUse(attemptId);

        Timestamp startedAt = Timestamp.from(Instant.now().minus(Duration.ofMinutes(5)));
        Timestamp finishedAt = Timestamp.from(Instant.now().minus(Duration.ofMinutes(1)));
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt(
                    id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name,
                    exam_kind_code, scope, timing, navigation_mode, seed, generation_token, state,
                    end_reason, started_at, finished_at, fault_flag, fault_reason, fault_evidence_id,
                    practice_scoring, max_score
                ) VALUES (
                    ?, ?, ?, 1, ?, ?, 'Realtime Fault Fixture',
                    'HSA', 'FULL', 'SHARED', 'SEQUENTIAL', 1, ?, 'SCORED',
                    'FAULT_CLOSED', ?, ?, 'SYSTEM_FAULT', 'Lỗi sinh đề', ?, 'RAW', 10.00
                )
                """,
                attemptId, ownerId, examId, grant.entitlementId(), grant.grantId(), Ids.newId(),
                startedAt, finishedAt, evidenceEventId);
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt_part(
                    id, attempt_id, part_code, part_name, ord, max_points, question_count_required,
                    state, choice, choice_confirmed_at, generation_tries, generation_error, seed
                ) VALUES (
                    ?, ?, 'P3', 'Phần chọn', 0, 10.00, 1,
                    'SKIPPED', '{"optionCode":"LY_HOA"}'::jsonb, ?, 4, 'TIMEOUT', 1
                )
                """,
                partId, attemptId, startedAt);
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt_event(id, attempt_id, type, part_id, at, data)
                VALUES (?, ?, 'GENERATION_FAILED', ?, ?, '{"generationTries":4,"reason":"TIMEOUT"}'::jsonb)
                """,
                evidenceEventId, attemptId, partId, startedAt);
        return new CompensatableAttemptFixture(attemptId, evidenceEventId);
    }

    private record OpenAttemptFixture(UUID attemptId, UUID partId, UUID editSessionId, List<UUID> itemIds) {}

    private record EssayFixture(UUID attemptId, UUID partId, UUID itemId) {}

    private record CompensatableAttemptFixture(UUID attemptId, UUID evidenceEventId) {}
}
