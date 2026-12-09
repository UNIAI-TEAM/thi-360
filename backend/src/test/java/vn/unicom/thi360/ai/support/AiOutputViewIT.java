package vn.unicom.thi360.ai.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.intake.spi.PublishedAiFeedback;

@Import(AiTaskTestSupport.TestRuntimeConfig.class)
class AiOutputViewIT extends AbstractIntegrationTest {

    @Autowired private PublishedAiFeedback publishedAiFeedback;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MutableClock mutableClock;

    @BeforeEach
    @AfterEach
    void reset() {
        mutableClock.reset();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
    }

    @Test
    void recordsViewForPublishedOwnerOnly_rejectsForeignOrUnpublished_andDrivesSuggestionsWithoutReadSideEffects()
            throws Exception {
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        Instant now = mutableClock.instant();

        UUID outputA = insertOutput(ownerA, "view-a", true, now);
        UUID outputB = insertOutput(ownerA, "view-b", true, now);
        UUID unpublished = insertOutput(ownerA, "view-late", false, now);

        mockMvc.perform(post("/api/v1/me/ai-outputs/{id}/view", outputB))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/me/ai-outputs/{id}/view", outputB)
                        .with(asUser(ownerB, "learner-b")))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/me/ai-outputs/{id}/view", unpublished)
                        .with(asUser(ownerA, "learner-a")))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/me/ai-outputs/{id}/view", UUID.randomUUID())
                        .with(asUser(ownerA, "learner-a")))
                .andExpect(status().isNotFound());

        assertThat(publishedAiFeedback.suggestedSnapshotIds(ownerA, 10)).isEmpty();

        mockMvc.perform(post("/api/v1/me/ai-outputs/{id}/view", outputB)
                        .with(asUser(ownerA, "learner-a")))
                .andExpect(status().isNoContent());

        Instant firstViewedAt = jdbcTemplate.queryForObject(
                "SELECT viewed_at FROM ai.output_view WHERE owner_id = ? AND output_id = ?",
                Timestamp.class,
                ownerA,
                outputB).toInstant();

        for (int i = 0; i < 3; i++) {
            assertThat(publishedAiFeedback.suggestedSnapshotIds(ownerA, 10)).containsExactly(outputB);
        }

        mutableClock.advance(Duration.ofSeconds(15));
        mockMvc.perform(post("/api/v1/me/ai-outputs/{id}/view", outputB)
                        .with(asUser(ownerA, "learner-a")))
                .andExpect(status().isNoContent());

        Instant updatedViewedAt = jdbcTemplate.queryForObject(
                "SELECT viewed_at FROM ai.output_view WHERE owner_id = ? AND output_id = ?",
                Timestamp.class,
                ownerA,
                outputB).toInstant();
        assertThat(updatedViewedAt).isAfter(firstViewedAt);

        mutableClock.advance(Duration.ofSeconds(15));
        mockMvc.perform(post("/api/v1/me/ai-outputs/{id}/view", outputA)
                        .with(asUser(ownerA, "learner-a")))
                .andExpect(status().isNoContent());

        assertThat(publishedAiFeedback.suggestedSnapshotIds(ownerA, 10)).containsExactly(outputA, outputB);
    }

    private UUID insertOutput(UUID ownerId, String key, boolean published, Instant now) {
        UUID taskId = UUID.randomUUID();
        UUID outputId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO ai.task (
                    id, feature, result_key, owner_id, subject, locale, fingerprint,
                    state, created_at, started_at, finished_at, calls_sent, lease_epoch
                ) VALUES (?, 'EXPLANATION', ?, ?, '{}'::jsonb, 'vi', ?, 'COMPLETED', ?, ?, ?, 1, 1)
                """,
                taskId,
                key,
                ownerId,
                "fp-" + key,
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now));
        jdbcTemplate.update(
                """
                INSERT INTO ai.output (
                    id, task_id, feature, result_key, fingerprint, owner_id, locale,
                    subject, content, schema_version, prompt_version, published_at, created_at
                ) VALUES (?, ?, 'EXPLANATION', ?, ?, ?, 'vi', '{}'::jsonb, '{"answer":"ok"}'::jsonb, 1, 1, ?, ?)
                """,
                outputId,
                taskId,
                key,
                "fp-" + key,
                ownerId,
                published ? Timestamp.from(now) : null,
                Timestamp.from(now));
        return outputId;
    }
}
