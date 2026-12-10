package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;

class InvalidateStaleImageExplanationsMigrationIT extends AbstractIntegrationTest {

    private static final String MIGRATION =
            "db/migration/ai/V202612101700__invalidate_stale_image_explanations.sql";

    @Autowired private JdbcTemplate jdbc;

    private UUID aiFeedbackTicketId;
    private UUID commentaryFeedbackTicketId;
    private UUID questionConflictTicketId;

    @AfterEach
    void cleanUp() {
        if (questionConflictTicketId != null) {
            jdbc.update("DELETE FROM support.question_conflict_report WHERE ticket_id = ?", questionConflictTicketId);
            jdbc.update("DELETE FROM support.question_conflict WHERE ticket_id = ?", questionConflictTicketId);
            jdbc.update("DELETE FROM support.ticket WHERE id = ?", questionConflictTicketId);
            questionConflictTicketId = null;
        }
        if (aiFeedbackTicketId != null) {
            jdbc.update("DELETE FROM support.ticket WHERE id = ?", aiFeedbackTicketId);
            aiFeedbackTicketId = null;
        }
        if (commentaryFeedbackTicketId != null) {
            jdbc.update("DELETE FROM support.ticket WHERE id = ?", commentaryFeedbackTicketId);
            commentaryFeedbackTicketId = null;
        }
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
    }

    @Test
    void migrationDeletesImageMediaTextsAndExplanationOutputsSafelyPreservingAudioCommentaryAndTasks()
            throws Exception {
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);

        UUID owner = UUID.randomUUID();
        UUID queueId = UUID.randomUUID();
        Instant now = Instant.now();

        UUID imgAssetId = UUID.randomUUID();
        UUID audioAssetId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO ai.media_text (id, asset_id, content_digest, kind, text, model, created_at)
                VALUES (?, ?, 'old-img-digest', 'IMAGE_DESCRIPTION', 'A solid black rectangle', 'gpt-test', ?)
                """,
                UUID.randomUUID(),
                imgAssetId,
                Timestamp.from(now));
        jdbc.update(
                """
                INSERT INTO ai.media_text (id, asset_id, content_digest, kind, text, model, created_at)
                VALUES (?, ?, 'old-audio-digest', 'AUDIO_TRANSCRIPT', 'Valid transcript', 'scribe_v2', ?)
                """,
                UUID.randomUUID(),
                audioAssetId,
                Timestamp.from(now));

        UUID expTaskId = UUID.randomUUID();
        UUID expOutputId = UUID.randomUUID();
        UUID commTaskId = UUID.randomUUID();
        UUID commOutputId = UUID.randomUUID();

        insertCompletedTask(expTaskId, "EXPLANATION", "exp-key-1", owner, "vi", "exp-fp-1", now);
        insertCompletedTask(commTaskId, "STRENGTH_WEAKNESS", "comm-key-1", owner, "vi", "comm-fp-1", now);
        insertModelCall(expTaskId, "EXPLANATION", now);
        insertModelCall(commTaskId, "ANALYSIS", now);
        insertOutput(expOutputId, expTaskId, "EXPLANATION", "exp-key-1", owner, "exp-fp-1", now);
        insertOutput(commOutputId, commTaskId, "STRENGTH_WEAKNESS", "comm-key-1", owner, "comm-fp-1", now);

        jdbc.update(
                "INSERT INTO ai.output_view (owner_id, output_id, viewed_at) VALUES (?, ?, ?)",
                owner,
                expOutputId,
                Timestamp.from(now));
        jdbc.update(
                "INSERT INTO ai.output_view (owner_id, output_id, viewed_at) VALUES (?, ?, ?)",
                owner,
                commOutputId,
                Timestamp.from(now));

        aiFeedbackTicketId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO support.ticket (
                    id, owner_id, request_key, fingerprint, queue_id, category, channel, source_id, received_at
                ) VALUES (?, ?, ?, ?, ?, 'AI', 'WEB', ?, ?)
                """,
                aiFeedbackTicketId,
                owner,
                "req-ai-" + aiFeedbackTicketId,
                new byte[] {1, 2, 3},
                queueId,
                expOutputId,
                Timestamp.from(now));

        commentaryFeedbackTicketId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO support.ticket (
                    id, owner_id, request_key, fingerprint, queue_id, category, channel, source_id, received_at
                ) VALUES (?, ?, ?, ?, ?, 'AI', 'WEB', ?, ?)
                """,
                commentaryFeedbackTicketId,
                owner,
                "req-comm-" + commentaryFeedbackTicketId,
                new byte[] {4, 5, 6},
                queueId,
                commOutputId,
                Timestamp.from(now));

        questionConflictTicketId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO support.ticket (
                    id, owner_id, request_key, fingerprint, queue_id, category, channel, source_id, received_at
                ) VALUES (?, NULL, ?, ?, ?, 'QUESTION', 'SYSTEM', ?, ?)
                """,
                questionConflictTicketId,
                "req-q-" + questionConflictTicketId,
                new byte[] {7, 8, 9},
                queueId,
                expOutputId,
                Timestamp.from(now));
        jdbc.update(
                """
                INSERT INTO support.question_conflict (
                    ticket_id, question_id, question_version_no, description, report_count, open
                ) VALUES (?, ?, 1, 'Equation not visible', 1, true)
                """,
                questionConflictTicketId,
                UUID.randomUUID());
        jdbc.update(
                """
                INSERT INTO support.question_conflict_report (output_id, ticket_id, reported_at)
                VALUES (?, ?, ?)
                """,
                expOutputId,
                questionConflictTicketId,
                Timestamp.from(now));

        executeMigration();
        executeMigration();

        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai.media_text WHERE kind = 'IMAGE_DESCRIPTION'", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai.media_text WHERE kind = 'AUDIO_TRANSCRIPT' AND asset_id = ?",
                        Integer.class,
                        audioAssetId))
                .isEqualTo(1);

        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai.output WHERE feature = 'EXPLANATION'", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai.output WHERE id = ?", Integer.class, commOutputId))
                .isEqualTo(1);

        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai.output_view WHERE output_id = ?", Integer.class, expOutputId))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai.output_view WHERE output_id = ?", Integer.class, commOutputId))
                .isEqualTo(1);

        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM support.question_conflict_report WHERE output_id = ?",
                        Integer.class,
                        expOutputId))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT source_id FROM support.ticket WHERE id = ?", UUID.class, aiFeedbackTicketId))
                .isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT source_id FROM support.ticket WHERE id = ?", UUID.class, commentaryFeedbackTicketId))
                .isEqualTo(commOutputId);
        assertThat(jdbc.queryForObject(
                        "SELECT source_id FROM support.ticket WHERE id = ?", UUID.class, questionConflictTicketId))
                .isEqualTo(expOutputId);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai.task WHERE id = ?", Integer.class, expTaskId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM ai.model_call WHERE task_id = ?", Integer.class, expTaskId))
                .isEqualTo(1);
    }

    private void executeMigration() throws Exception {
        try (var in = new ClassPathResource(MIGRATION).getInputStream()) {
            jdbc.execute(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private void insertCompletedTask(
            UUID id, String feature, String resultKey, UUID ownerId, String locale, String fingerprint, Instant now) {
        jdbc.update(
                """
                INSERT INTO ai.task (
                    id, feature, result_key, owner_id, subject, locale, fingerprint,
                    state, created_at, started_at, finished_at, calls_sent, lease_epoch
                ) VALUES (?, ?, ?, ?, '{}'::jsonb, ?, ?, 'COMPLETED', ?, ?, ?, 1, 1)
                """,
                id,
                feature,
                resultKey,
                ownerId,
                locale,
                fingerprint,
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now));
    }

    private void insertModelCall(UUID taskId, String usageFeature, Instant now) {
        jdbc.update(
                """
                INSERT INTO ai.model_call (
                    id, task_id, usage_feature, call_no, model_sent, model_returned,
                    input_tokens, output_tokens, outcome, sent_at, finished_at
                ) VALUES (?, ?, ?, 1, 'gpt-test', 'gpt-test', 10, 5, 'OK', ?, ?)
                """,
                UUID.randomUUID(),
                taskId,
                usageFeature,
                Timestamp.from(now),
                Timestamp.from(now));
    }

    private void insertOutput(
            UUID id, UUID taskId, String feature, String resultKey, UUID ownerId, String fingerprint, Instant now) {
        jdbc.update(
                """
                INSERT INTO ai.output (
                    id, task_id, feature, result_key, fingerprint, owner_id, locale,
                    subject, content, schema_version, prompt_version, published_at, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'vi', '{}'::jsonb, '{}'::jsonb, 1, 1, ?, ?)
                """,
                id,
                taskId,
                feature,
                resultKey,
                fingerprint,
                ownerId,
                Timestamp.from(now),
                Timestamp.from(now));
    }
}
