package vn.unicom.thi360.ai.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.support.intake.spi.AiSourceReader;
import vn.unicom.thi360.support.intake.spi.AiSourceReader.AiSource;
import vn.unicom.thi360.support.intake.spi.PublishedAiFeedback;

class AiOutputSupportIT extends AbstractIntegrationTest {

    @Autowired private PublishedAiFeedback publishedAiFeedback;
    @Autowired private AiSourceReader aiSourceReader;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;

    @BeforeEach
    @AfterEach
    void clean() {
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
    }

    @Test
    void lateUnpublishedOutputCannotBeOpenedOrSuggested_whilePreviouslyPublishedOutputRemainsOpenableForOwnerOnly()
            throws Exception {
        UUID owner = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        Instant t1 = Instant.parse("2026-12-09T09:00:00Z");
        Instant t2 = Instant.parse("2026-12-09T09:05:00Z");

        UUID lateTaskId = UUID.randomUUID();
        UUID lateOutputId = UUID.randomUUID();
        insertTask(lateTaskId, "EXPLANATION", "key-late", owner, "vi", "fp-late", t1);
        insertOutput(
                lateOutputId,
                lateTaskId,
                "EXPLANATION",
                "key-late",
                owner,
                "vi",
                "fp-late",
                Map.of("questionId", questionId.toString(), "versionNo", 2, "stem", "Late stem"),
                Map.of("whyCorrect", "Late unpublished text"),
                1,
                1,
                null,
                t1);
        jdbcTemplate.update(
                "INSERT INTO ai.output_view (owner_id, output_id, viewed_at) VALUES (?, ?, ?)",
                owner,
                lateOutputId,
                Timestamp.from(t1));

        assertThat(publishedAiFeedback.openForSupport(owner, lateOutputId)).isEmpty();
        assertThat(publishedAiFeedback.suggestedSnapshotIds(owner, 10)).doesNotContain(lateOutputId);
        assertThat(aiSourceReader.read(lateOutputId)).isEmpty();

        UUID oldTaskId = UUID.randomUUID();
        UUID oldPublishedOutputId = UUID.randomUUID();
        insertTask(oldTaskId, "EXPLANATION", "key-item-wrong", owner, "vi", "fp-wrong", t1);
        Map<String, Object> oldSubject = Map.of(
                "itemId", UUID.randomUUID().toString(),
                "question", Map.of(
                        "questionId", questionId.toString(),
                        "versionNo", 3,
                        "questionCode", "HSA-M-003",
                        "stem", "Find u5 when u1=2, d=3",
                        "options", List.of(
                                Map.of("label", "A", "text", "11", "correct", false, "chosen", false),
                                Map.of("label", "B", "text", "14", "correct", true, "chosen", false),
                                Map.of("label", "C", "text", "17", "correct", false, "chosen", true)),
                        "outcome", "WRONG",
                        "learnerAnswer", "C",
                        "correctAnswer", "B"));
        insertOutput(
                oldPublishedOutputId,
                oldTaskId,
                "EXPLANATION",
                "key-item-wrong",
                owner,
                "vi",
                "fp-wrong",
                oldSubject,
                Map.of("whyCorrect", "u5 = 2 + 4*3 = 14", "whyChosenWrong", "17 is u6"),
                1,
                2,
                t1,
                t1);

        UUID newTaskId = UUID.randomUUID();
        UUID newPublishedOutputId = UUID.randomUUID();
        insertTask(newTaskId, "EXPLANATION", "key-item-correct", owner, "vi", "fp-correct", t2);
        insertOutput(
                newPublishedOutputId,
                newTaskId,
                "EXPLANATION",
                "key-item-correct",
                owner,
                "vi",
                "fp-correct",
                Map.of("questionId", questionId.toString(), "versionNo", 3, "outcome", "CORRECT"),
                Map.of("basis", "Correct after regrade"),
                1,
                2,
                t2,
                t2);

        Optional<PublishedAiFeedback.Reference> ref =
                publishedAiFeedback.openForSupport(owner, oldPublishedOutputId);
        assertThat(ref).contains(new PublishedAiFeedback.Reference(owner, oldTaskId, oldPublishedOutputId));
        assertThat(publishedAiFeedback.openForSupport(otherOwner, oldPublishedOutputId)).isEmpty();

        Optional<AiSource> sourceOpt = aiSourceReader.read(oldPublishedOutputId);
        assertThat(sourceOpt).isPresent();
        AiSource source = sourceOpt.get();
        assertThat(source.outputId()).isEqualTo(oldPublishedOutputId);
        assertThat(source.feature()).isEqualTo("EXPLANATION");
        assertThat(source.locale()).isEqualTo("vi");
        assertThat(source.schemaVersion()).isEqualTo(1);
        assertThat(source.promptVersion()).isEqualTo(2);
        assertThat(source.content()).containsEntry("whyCorrect", "u5 = 2 + 4*3 = 14");
        assertThat(source.question()).isNotNull();
        assertThat(source.question().questionId()).isEqualTo(questionId);
        assertThat(source.question().versionNo()).isEqualTo(3);
        assertThat(source.question().questionCode()).isEqualTo("HSA-M-003");
        assertThat(source.question().stem()).isEqualTo("Find u5 when u1=2, d=3");
        assertThat(source.question().outcome()).isEqualTo("WRONG");
        assertThat(source.question().learnerAnswer()).isEqualTo("C");
        assertThat(source.question().correctAnswer()).isEqualTo("B");
        assertThat(source.question().options()).hasSize(3);

        UUID commentaryTaskId = UUID.randomUUID();
        UUID commentaryOutputId = UUID.randomUUID();
        insertTask(commentaryTaskId, "STRENGTH_WEAKNESS", "key-commentary", owner, "en", "fp-comm", t2);
        insertOutput(
                commentaryOutputId,
                commentaryTaskId,
                "STRENGTH_WEAKNESS",
                "key-commentary",
                owner,
                "en",
                "fp-comm",
                Map.of("examKind", "HSA", "range", "D90"),
                Map.of("summary", "Focus on sequences"),
                1,
                1,
                t2,
                t2);

        Optional<AiSource> commentarySource = aiSourceReader.read(commentaryOutputId);
        assertThat(commentarySource).isPresent();
        assertThat(commentarySource.get().feature()).isEqualTo("STRENGTH_WEAKNESS");
        assertThat(commentarySource.get().question()).isNull();
    }

    private void insertTask(
            UUID id, String feature, String resultKey, UUID ownerId, String locale, String fingerprint, Instant now) {
        jdbcTemplate.update(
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

    private void insertOutput(
            UUID id,
            UUID taskId,
            String feature,
            String resultKey,
            UUID ownerId,
            String locale,
            String fingerprint,
            Map<String, Object> subject,
            Map<String, Object> content,
            int schemaVersion,
            int promptVersion,
            Instant publishedAt,
            Instant createdAt) throws Exception {
        jdbcTemplate.update(
                """
                INSERT INTO ai.output (
                    id, task_id, feature, result_key, fingerprint, owner_id, locale,
                    subject, content, schema_version, prompt_version, published_at, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?)
                """,
                id,
                taskId,
                feature,
                resultKey,
                fingerprint,
                ownerId,
                locale,
                objectMapper.writeValueAsString(subject),
                objectMapper.writeValueAsString(content),
                schemaVersion,
                promptVersion,
                publishedAt == null ? null : Timestamp.from(publishedAt),
                Timestamp.from(createdAt));
    }
}
