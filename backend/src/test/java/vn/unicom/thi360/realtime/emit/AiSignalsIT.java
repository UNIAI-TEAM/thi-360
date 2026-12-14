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
import vn.unicom.thi360.attempt.spi.DraftConfidence;
import vn.unicom.thi360.attempt.spi.DraftCriterion;
import vn.unicom.thi360.attempt.spi.DraftResult;
import vn.unicom.thi360.attempt.spi.EssayDraftSink;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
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

    private final List<UUID> createdAttempts = new ArrayList<>();
    private final List<UUID> createdQuestions = new ArrayList<>();

    @BeforeEach
    void clearSink() {
        signalSink.clear();
    }

    @AfterEach
    void cleanupFixtures() {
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
        signalSink.clear();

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
                questionId,
                code,
                code.toLowerCase(),
                now,
                now);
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
                attemptId,
                ownerId,
                Ids.newId(),
                Ids.newId(),
                Ids.newId(),
                Ids.newId());
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt_part(
                    id, attempt_id, part_code, part_name, ord, max_points, question_count_required, state, seed
                ) VALUES (?, ?, 'P1', 'Tự luận', 0, 10.00, 1, 'CLOSED', 1)
                """,
                partId,
                attemptId);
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
