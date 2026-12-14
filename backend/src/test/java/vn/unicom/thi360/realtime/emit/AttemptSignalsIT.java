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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.test.context.TestPropertySource;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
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
import vn.unicom.thi360.shared.security.SecurityProperties;

@Import(AttemptSignalsIT.ForwardingSinkConfig.class)
@TestPropertySource(properties = {
    "thi360.attempt.score-corrections.enabled=true",
    "thi360.realtime.windows.default=500ms",
    "thi360.realtime.windows.ops.queues=500ms"
})
class AttemptSignalsIT extends AbstractRealtimeStreamIT {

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
    private SecurityProperties securityProperties;

    private final List<UUID> createdAttempts = new ArrayList<>();
    private final List<UUID> createdQuestions = new ArrayList<>();
    private final List<UUID> createdCorrections = new ArrayList<>();
    private final List<UUID> createdDelegations = new ArrayList<>();

    @BeforeEach
    void clearSink() {
        signalSink.clear();
    }

    @AfterEach
    void cleanupFixtures() {
        for (UUID id : createdCorrections) {
            jdbcTemplate.update("DELETE FROM attempt.score_publication WHERE correction_id = ?", id);
            jdbcTemplate.update("DELETE FROM attempt.score_correction_target WHERE correction_id = ?", id);
            jdbcTemplate.update("DELETE FROM attempt.score_correction WHERE id = ?", id);
        }
        createdCorrections.clear();
        for (UUID id : createdDelegations) {
            jdbcTemplate.update("DELETE FROM identity.ops_delegation WHERE id = ?", id);
        }
        createdDelegations.clear();
        for (UUID id : createdAttempts) {
            jdbcTemplate.update("DELETE FROM attempt.official_grade_item WHERE attempt_id = ?", id);
            jdbcTemplate.update("DELETE FROM attempt.official_grade_revision WHERE attempt_id = ?", id);
            jdbcTemplate.update("DELETE FROM attempt.attempt_event WHERE attempt_id = ?", id);
            jdbcTemplate.update("DELETE FROM attempt.attempt_item WHERE attempt_id = ?", id);
            jdbcTemplate.update("DELETE FROM attempt.attempt_part WHERE attempt_id = ?", id);
            jdbcTemplate.update("DELETE FROM attempt.attempt WHERE id = ?", id);
        }
        createdAttempts.clear();
        for (UUID id : createdQuestions) {
            jdbcTemplate.update("DELETE FROM questionbank.question_version WHERE question_id = ?", id);
            jdbcTemplate.update("DELETE FROM questionbank.question WHERE id = ?", id);
        }
        createdQuestions.clear();
    }

    @Test
    void correctionPublishEmitsAfterCommitToOwner() throws Exception {
        LiveSession maker = provisionStaffAndLogin("rt.corr.maker", StaffPermissionCodes.GRADING_MODIFY);
        LiveSession reviewer = provisionStaffAndLogin("rt.corr.rev", StaffPermissionCodes.GRADING_MODIFY);
        LiveSession learner = provisionLearnerAndLogin("rt.corr.learner");

        UUID questionId = insertSingleChoiceQuestionTwoVersions();
        UUID attemptId = insertAndGradeSingleChoiceAttempt(learner.userId(), questionId, 1, "b");

        signalSink.clear();

        JsonNode created = postAdmin(
                maker,
                "/api/v1/admin/grading/corrections",
                Map.of(
                        "questionId", questionId,
                        "issuedVersion", 1,
                        "ruleVersion", 2,
                        "evidenceId", Ids.newId()));
        UUID correctionId = UUID.fromString(created.required("id").asText());
        createdCorrections.add(correctionId);

        postAdmin(maker, "/api/v1/admin/grading/corrections/" + correctionId + "/preview", Map.of("version", 0));

        UUID delegationId = Ids.newId();
        createdDelegations.add(delegationId);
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

    private List<Signal> drainWithBarrier() throws InterruptedException {
        Signal sentinel = new Signal(
                Topic.AUDIT_FEED,
                "barrier-" + UUID.randomUUID(),
                new Audience.Staff(java.util.Set.of(StaffPermissionCodes.AUDIT_VIEW), null));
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
        String payload = objectMapper.writeValueAsString(body);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + actor.accessToken())
                .header("Origin", securityProperties.adminOrigins().getFirst())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        HttpResponse<String> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("POST %s body=%s", path, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private UUID insertSingleChoiceQuestionTwoVersions() throws Exception {
        UUID questionId = Ids.newId();
        createdQuestions.add(questionId);
        String code = "QRT-" + questionId.toString().replace("-", "").substring(0, 10).toUpperCase();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                """
                INSERT INTO questionbank.question (
                    id, code, type, status, points, current_version_no,
                    content_text, search_text, has_solution, created_at, updated_at, revision
                ) VALUES (?, ?, 'SINGLE_CHOICE', 'READY', 1.00, 2, 'Correction fixture', ?, false, ?, ?, 0)
                """,
                questionId,
                code,
                code.toLowerCase(),
                now,
                now);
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

    private UUID insertAndGradeSingleChoiceAttempt(UUID ownerId, UUID questionId, int versionNo, String chosenOption) {
        UUID attemptId = Ids.newId();
        UUID partId = Ids.newId();
        createdAttempts.add(attemptId);
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt(
                    id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name,
                    exam_kind_code, scope, timing, navigation_mode, seed, generation_token, state,
                    started_at, finished_at, practice_scoring, max_score, raw_score, display_score, result, graded_at
                ) VALUES (
                    ?, ?, ?, 1, ?, ?, 'Realtime Correction Fixture',
                    'HSA', 'PART', 'SHARED', 'SEQUENTIAL', 1, ?, 'GRADING',
                    now(), now(), 'RAW', ?, null, null, null, null
                )
                """,
                attemptId,
                ownerId,
                Ids.newId(),
                Ids.newId(),
                Ids.newId(),
                Ids.newId(),
                BigDecimal.ONE);
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt_part(
                    id, attempt_id, part_code, part_name, ord, max_points, question_count_required, state, seed
                ) VALUES (?, ?, 'P1', 'Phần 1', 0, 1.00, 1, 'CLOSED', 1)
                """,
                partId,
                attemptId);
        jdbcTemplate.update(
                """
                INSERT INTO attempt.attempt_item(
                    id, attempt_id, part_id, section_id, block_id, ord, unit_count, question_id,
                    question_version_no, question_type, points_max, answer, earned_points, outcome
                ) VALUES (?, ?, ?, 's', 'b', 0, 1, ?, ?, 'SINGLE_CHOICE', 1.00, ?::jsonb, null, null)
                """,
                Ids.newId(),
                attemptId,
                partId,
                questionId,
                versionNo,
                "{\"type\":\"SINGLE_CHOICE\",\"optionId\":\"" + chosenOption + "\"}");
        attemptGradingService.gradeFinishedAttempt(attemptId);
        return attemptId;
    }
}
