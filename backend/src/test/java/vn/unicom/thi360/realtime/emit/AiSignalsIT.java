package vn.unicom.thi360.realtime.emit;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.CompleteResult;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.OutputDraft;
import vn.unicom.thi360.ai.domain.Failure;
import vn.unicom.thi360.ai.domain.LeaseToken;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.infrastructure.AiTaskRepository;
import vn.unicom.thi360.attempt.spi.DraftAutoDecision;
import vn.unicom.thi360.attempt.spi.DraftConfidence;
import vn.unicom.thi360.attempt.spi.DraftCriterion;
import vn.unicom.thi360.attempt.spi.DraftResult;
import vn.unicom.thi360.attempt.spi.EssayDraftSink;
import vn.unicom.thi360.audit.spi.AiTask;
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

@Import(AiSignalsIT.ForwardingSinkConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.windows.default=500ms",
    "thi360.realtime.windows.ops.queues=500ms"
})
class AiSignalsIT extends AbstractRealtimeStreamIT {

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
    private EssayDraftSink essayDraftSink;

    @Autowired
    private AiTaskRepository aiTaskRepository;

    @Autowired
    private LeasedTaskWriter leasedTaskWriter;

    private final List<UUID> createdAttempts = new ArrayList<>();
    private final List<UUID> createdQuestions = new ArrayList<>();
    private final List<UUID> createdTasks = new ArrayList<>();

    @BeforeEach
    void clearSink() throws InterruptedException {
        drainWithBarrier();
    }

    @AfterEach
    void cleanupFixtures() {
        for (UUID taskId : createdTasks) {
            jdbcTemplate.update("DELETE FROM ai.output WHERE task_id = ?", taskId);
            jdbcTemplate.update("DELETE FROM ai.task_wait WHERE task_id = ? OR step_id = ?", taskId, taskId);
            jdbcTemplate.update("DELETE FROM ai.task WHERE id = ?", taskId);
        }
        createdTasks.clear();
        for (UUID attemptId : createdAttempts) {
            jdbcTemplate.update(
                    "DELETE FROM attempt.essay_ai_draft WHERE item_id IN (SELECT id FROM attempt.attempt_item WHERE attempt_id = ?)",
                    attemptId);
            jdbcTemplate.update("DELETE FROM attempt.attempt_item WHERE attempt_id = ?", attemptId);
            jdbcTemplate.update("DELETE FROM attempt.attempt_part WHERE attempt_id = ?", attemptId);
            jdbcTemplate.update("DELETE FROM attempt.attempt WHERE id = ?", attemptId);
        }
        createdAttempts.clear();
        for (UUID questionId : createdQuestions) {
            jdbcTemplate.update("DELETE FROM questionbank.question_version WHERE question_id = ?", questionId);
            jdbcTemplate.update("DELETE FROM questionbank.question WHERE id = ?", questionId);
        }
        createdQuestions.clear();
    }

    @Test
    void essayDraftPublishSignalsAttemptOwner() throws Exception {
        UUID ownerId = Ids.newId();
        UUID questionId = insertEssayQuestionWithRubric();
        EssayAttemptFixture fixture = insertPendingEssayAttempt(ownerId, questionId);
        String resultKey = "ESSAY_DRAFT:" + fixture.itemId() + ":v1";

        essayDraftSink.markGenerating(fixture.itemId(), resultKey);
        drainWithBarrier();

        DraftResult draftResult = new DraftResult(
                List.of(new DraftCriterion("c1", new BigDecimal("8.00"), "Đạt yêu cầu")),
                new BigDecimal("8.00"),
                "Bài làm rõ ràng",
                DraftConfidence.HIGH);
        essayDraftSink.publish(fixture.itemId(), resultKey, draftResult, Ids.newId());

        List<Signal> signals = drainWithBarrier();
        List<Signal> attemptSignals = signals.stream()
                .filter(s -> s.topic() == Topic.ATTEMPT)
                .toList();
        assertThat(attemptSignals)
                .as("essay draft publish must emit 1 attempt signal with attemptId (not itemId) to owner")
                .hasSize(1);
        assertThat(attemptSignals.getFirst())
                .isEqualTo(new Signal(
                        Topic.ATTEMPT,
                        fixture.attemptId().toString(),
                        new Audience.Owner(ownerId, Realm.APP, null)));
        assertThat(attemptSignals.getFirst().key()).isNotEqualTo(fixture.itemId().toString());
    }

    @Test
    void essayDraftMarkGeneratingMarkFailedAndEarlyReturnBranches() throws Exception {
        UUID ownerId = Ids.newId();
        UUID questionId = insertEssayQuestionWithRubric();
        EssayAttemptFixture fixture = insertPendingEssayAttempt(ownerId, questionId);
        String resultKey = "ESSAY_DRAFT:" + fixture.itemId() + ":v1";
        drainWithBarrier();

        // recordAutoDecision writes state=NONE -> exempt, emits nothing
        assertThat(essayDraftSink.recordAutoDecision(fixture.itemId(), DraftAutoDecision.REQUESTED)).isTrue();
        assertThat(drainWithBarrier()).filteredOn(s -> s.topic() == Topic.ATTEMPT).isEmpty();

        // markGenerating transitions state -> emits 1 attempt signal with attemptId
        essayDraftSink.markGenerating(fixture.itemId(), resultKey);
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.ATTEMPT)
                .containsExactly(new Signal(
                        Topic.ATTEMPT,
                        fixture.attemptId().toString(),
                        new Audience.Owner(ownerId, Realm.APP, null)));

        // Early returns (wrong resultKey) must emit nothing
        essayDraftSink.markFailed(fixture.itemId(), "wrong-key", "TIMEOUT");
        essayDraftSink.publish(
                fixture.itemId(),
                "wrong-key",
                new DraftResult(
                        List.of(new DraftCriterion("c1", new BigDecimal("5.00"), "ok")),
                        new BigDecimal("5.00"),
                        "summary",
                        DraftConfidence.MEDIUM),
                Ids.newId());
        assertThat(drainWithBarrier()).filteredOn(s -> s.topic() == Topic.ATTEMPT).isEmpty();

        // Valid markFailed mutates row -> emits 1 attempt signal
        essayDraftSink.markFailed(fixture.itemId(), resultKey, "TIMEOUT");
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.ATTEMPT)
                .containsExactly(new Signal(
                        Topic.ATTEMPT,
                        fixture.attemptId().toString(),
                        new Audience.Owner(ownerId, Realm.APP, null)));

        // Re-enter GENERATING and publish invalid rubric points -> transitions to FAILED(INVALID_RESULT) -> emits 1 attempt signal
        String key2 = "ESSAY_DRAFT:" + fixture.itemId() + ":v2";
        essayDraftSink.markGenerating(fixture.itemId(), key2);
        drainWithBarrier();
        essayDraftSink.publish(
                fixture.itemId(),
                key2,
                new DraftResult(
                        List.of(new DraftCriterion("c1", new BigDecimal("99.00"), "out of range")),
                        new BigDecimal("99.00"),
                        "invalid",
                        DraftConfidence.LOW),
                Ids.newId());
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.ATTEMPT)
                .containsExactly(new Signal(
                        Topic.ATTEMPT,
                        fixture.attemptId().toString(),
                        new Audience.Owner(ownerId, Realm.APP, null)));
    }

    @Test
    void explanationAndCommentaryPublishStaleConflictFailAndEssayDraftDelegation() throws Exception {
        UUID ownerId = Ids.newId();
        UUID attemptId = Ids.newId();
        Instant now = Instant.now();

        // 1. EXPLANATION with stillCurrent=false -> published=false -> emits nothing (P-16, AC-2)
        TaskRow staleExpl = insertAndClaimTask(
                TaskFeature.EXPLANATION,
                "EXPL:stale:" + Ids.newId(),
                ownerId,
                Map.of("attemptId", attemptId.toString(), "itemId", Ids.newId().toString()),
                now);
        assertThat(drainWithBarrier()).isEmpty();

        CompleteResult staleRes = leasedTaskWriter.completeMainTask(
                new LeaseToken(staleExpl.id(), staleExpl.leaseEpoch()),
                new OutputDraft(staleExpl, null, Map.of("summary", "stale"), 1, 1, List.of(), AiTask.Feature.EXPLANATION),
                () -> false,
                null,
                now);
        assertThat(staleRes.applied()).isTrue();
        assertThat(staleRes.published()).isFalse();
        assertThat(drainWithBarrier()).filteredOn(s -> s.topic() == Topic.ATTEMPT).isEmpty();

        // 2. EXPLANATION with stillCurrent=true -> emits attempt(attemptId) to owner
        String explKey = "EXPL:ok:" + Ids.newId();
        TaskRow okExpl = insertAndClaimTask(
                TaskFeature.EXPLANATION,
                explKey,
                ownerId,
                Map.of("attemptId", attemptId.toString(), "itemId", Ids.newId().toString()),
                now);
        CompleteResult okRes = leasedTaskWriter.completeMainTask(
                new LeaseToken(okExpl.id(), okExpl.leaseEpoch()),
                new OutputDraft(okExpl, null, Map.of("summary", "ok"), 1, 1, List.of(), AiTask.Feature.EXPLANATION),
                () -> true,
                null,
                now);
        assertThat(okRes.published()).isTrue();
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.ATTEMPT)
                .containsExactly(new Signal(
                        Topic.ATTEMPT,
                        attemptId.toString(),
                        new Audience.Owner(ownerId, Realm.APP, null)));

        // 3. Conflict on same (feature, resultKey) -> published=false -> emits nothing
        TaskRow dupExpl = insertAndClaimTask(
                TaskFeature.EXPLANATION,
                explKey,
                ownerId,
                Map.of("attemptId", attemptId.toString(), "itemId", Ids.newId().toString()),
                now);
        CompleteResult dupRes = leasedTaskWriter.completeMainTask(
                new LeaseToken(dupExpl.id(), dupExpl.leaseEpoch()),
                new OutputDraft(dupExpl, null, Map.of("summary", "dup"), 1, 1, List.of(), AiTask.Feature.EXPLANATION),
                () -> true,
                null,
                now);
        assertThat(dupRes.applied()).isTrue();
        assertThat(dupRes.published()).isFalse();
        assertThat(drainWithBarrier()).filteredOn(s -> s.topic() == Topic.ATTEMPT).isEmpty();

        // 4. STRENGTH_WEAKNESS publish -> emits practice.commentary(null) to owner
        TaskRow commentary = insertAndClaimTask(
                TaskFeature.STRENGTH_WEAKNESS,
                "COMM:ok:" + Ids.newId(),
                ownerId,
                Map.of("examKindCode", "HSA", "range", "ALL"),
                now);
        CompleteResult commRes = leasedTaskWriter.completeMainTask(
                new LeaseToken(commentary.id(), commentary.leaseEpoch()),
                new OutputDraft(
                        commentary,
                        "scope:" + ownerId,
                        Map.of("headline", "Tốt"),
                        1,
                        1,
                        List.of(),
                        AiTask.Feature.STRENGTH_WEAKNESS),
                () -> true,
                null,
                now);
        assertThat(commRes.published()).isTrue();
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.PRACTICE_COMMENTARY)
                .containsExactly(new Signal(
                        Topic.PRACTICE_COMMENTARY,
                        null,
                        new Audience.Owner(ownerId, Realm.APP, null)));

        // 5. STRENGTH_WEAKNESS failTask -> emits practice.commentary; stale lease -> emits nothing
        TaskRow failedComm = insertAndClaimTask(
                TaskFeature.STRENGTH_WEAKNESS,
                "COMM:fail:" + Ids.newId(),
                ownerId,
                Map.of("examKindCode", "HSA", "range", "ALL"),
                now);
        assertThat(leasedTaskWriter.failTask(
                new LeaseToken(failedComm.id(), failedComm.leaseEpoch() + 1),
                failedComm,
                Failure.TIMEOUT,
                now,
                null)).isZero();
        assertThat(drainWithBarrier()).filteredOn(s -> s.topic() == Topic.PRACTICE_COMMENTARY).isEmpty();

        assertThat(leasedTaskWriter.failTask(
                new LeaseToken(failedComm.id(), failedComm.leaseEpoch()),
                failedComm,
                Failure.TIMEOUT,
                now,
                null)).isOne();
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.PRACTICE_COMMENTARY)
                .containsExactly(new Signal(
                        Topic.PRACTICE_COMMENTARY,
                        null,
                        new Audience.Owner(ownerId, Realm.APP, null)));

        // 6. ESSAY_DRAFT in LeasedTaskWriter does NOT emit directly (emitted by EssayDraftSinkAdapter in attempt, P-16)
        TaskRow essayDraftTask = insertAndClaimTask(
                TaskFeature.ESSAY_DRAFT,
                "EDRAFT:deleg:" + Ids.newId(),
                ownerId,
                Map.of("itemId", Ids.newId().toString()),
                now);
        CompleteResult essayRes = leasedTaskWriter.completeMainTask(
                new LeaseToken(essayDraftTask.id(), essayDraftTask.leaseEpoch()),
                new OutputDraft(essayDraftTask, null, Map.of("summary", "ok"), 1, 1, List.of(), AiTask.Feature.ESSAY_DRAFT),
                () -> true,
                null,
                now);
        assertThat(essayRes.published()).isTrue();
        assertThat(drainWithBarrier())
                .filteredOn(s -> s.topic() == Topic.ATTEMPT || s.topic() == Topic.PRACTICE_COMMENTARY)
                .isEmpty();
    }

    @Test
    void realStreamRecipients() throws Exception {
        LiveSession owner = provisionLearnerAndLogin("rt.stream.ai.owner");
        LiveSession otherLearner = provisionLearnerAndLogin("rt.stream.ai.other");
        UUID attemptId = Ids.newId();
        Instant now = Instant.now();

        TaskRow commentaryTask = insertAndClaimTask(
                TaskFeature.STRENGTH_WEAKNESS,
                "COMM:stream:" + Ids.newId(),
                owner.userId(),
                Map.of("examKindCode", "HSA", "range", "ALL"),
                now);
        TaskRow explTask = insertAndClaimTask(
                TaskFeature.EXPLANATION,
                "EXPL:stream:" + Ids.newId(),
                owner.userId(),
                Map.of("attemptId", attemptId.toString(), "itemId", Ids.newId().toString()),
                now);

        try (var ownerConn = openAndAwaitReady("/api/v1/me/events", owner.cookieHeader());
                var otherConn = openAndAwaitReady("/api/v1/me/events", otherLearner.cookieHeader())) {

            // 1. practice.commentary reaches only owner
            assertRecipients(
                    () -> leasedTaskWriter.completeMainTask(
                            new LeaseToken(commentaryTask.id(), commentaryTask.leaseEpoch()),
                            new OutputDraft(
                                    commentaryTask,
                                    "scope:" + owner.userId(),
                                    Map.of("headline", "Phân tích"),
                                    1,
                                    1,
                                    List.of(),
                                    AiTask.Feature.STRENGTH_WEAKNESS),
                            () -> true,
                            null,
                            now),
                    Topic.PRACTICE_COMMENTARY,
                    null,
                    List.of(ownerConn),
                    List.of(otherConn));

            // 2. EXPLANATION attempt signal reaches only owner
            assertRecipients(
                    () -> leasedTaskWriter.completeMainTask(
                            new LeaseToken(explTask.id(), explTask.leaseEpoch()),
                            new OutputDraft(
                                    explTask,
                                    null,
                                    Map.of("summary", "Giải thích"),
                                    1,
                                    1,
                                    List.of(),
                                    AiTask.Feature.EXPLANATION),
                            () -> true,
                            null,
                            now),
                    Topic.ATTEMPT,
                    attemptId.toString(),
                    List.of(ownerConn),
                    List.of(otherConn));

            // 3. QC-1 mid-window learner lock prevents trailing practice.commentary frame
            Thread.sleep(600);
            TaskRow comm1 = insertAndClaimTask(
                    TaskFeature.STRENGTH_WEAKNESS,
                    "COMM:lock1:" + Ids.newId(),
                    owner.userId(),
                    Map.of("examKindCode", "HSA", "range", "ALL"),
                    now);
            TaskRow comm2 = insertAndClaimTask(
                    TaskFeature.STRENGTH_WEAKNESS,
                    "COMM:lock2:" + Ids.newId(),
                    owner.userId(),
                    Map.of("examKindCode", "HSA", "range", "ALL"),
                    now);
            leasedTaskWriter.failTask(
                    new LeaseToken(comm1.id(), comm1.leaseEpoch()), comm1, Failure.TIMEOUT, now, null);
            RealtimeStreamClient.SseFrame leading = ownerConn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(leading).isNotNull();
            assertThat(leading.event()).isEqualTo("practice.commentary");

            leasedTaskWriter.failTask(
                    new LeaseToken(comm2.id(), comm2.leaseEpoch()), comm2, Failure.TIMEOUT, now, null);
            jdbcTemplate.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", owner.userId());

            assertThat(ownerConn.pollNonPingFrame(Duration.ofMillis(900))).isNull();
        }
    }

    private TaskRow insertAndClaimTask(
            TaskFeature feature, String resultKey, UUID ownerId, Map<String, Object> subject, Instant now) {
        UUID taskId = Ids.newId();
        createdTasks.add(taskId);
        boolean inserted = aiTaskRepository.insertRequestedIfAbsent(
                taskId, feature, resultKey, ownerId, subject, "vi", "fp-" + taskId, now);
        assertThat(inserted).isTrue();
        return aiTaskRepository.claimById(taskId, now, now.plusSeconds(60)).orElseThrow();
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

    private UUID insertEssayQuestionWithRubric() throws Exception {
        UUID questionId = Ids.newId();
        createdQuestions.add(questionId);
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
                "content", "<p>Viết đoạn văn ngắn.</p>",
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

    private EssayAttemptFixture insertPendingEssayAttempt(UUID ownerId, UUID questionId) {
        UUID attemptId = Ids.newId();
        UUID partId = Ids.newId();
        UUID itemId = Ids.newId();
        createdAttempts.add(attemptId);
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt(
                    id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name,
                    exam_kind_code, scope, timing, navigation_mode, seed, generation_token, state,
                    started_at, finished_at, practice_scoring, max_score
                ) VALUES (
                    ?, ?, ?, 1, ?, ?, 'Realtime Essay Fixture',
                    'HSA', 'PART', 'SHARED', 'SEQUENTIAL', 1, ?, 'PENDING_REVIEW',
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
                    id, attempt_id, part_id, section_id, block_id, ord, unit_count, question_id,
                    question_version_no, question_type, points_max, answer, outcome
                ) VALUES (?, ?, ?, 's', 'b', 0, 1, ?, 1, 'ESSAY', 10.00, ?::jsonb, 'PENDING_REVIEW')
                """,
                itemId,
                attemptId,
                partId,
                questionId,
                "{\"type\":\"ESSAY\",\"html\":\"<p>Bài làm thử nghiệm</p>\",\"wordCount\":4}");
        return new EssayAttemptFixture(attemptId, partId, itemId);
    }

    private record EssayAttemptFixture(UUID attemptId, UUID partId, UUID itemId) {}
}
