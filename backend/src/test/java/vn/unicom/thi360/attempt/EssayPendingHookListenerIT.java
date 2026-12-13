package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.attempt.application.EssayPendingListener;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;

@Import(EssayPendingHookListenerIT.RecordingListenerConfig.class)
class EssayPendingHookListenerIT extends EssayPendingHookIT {

    @Autowired private RecordingListener recordingListener;

    @BeforeEach
    void resetListener() {
        recordingListener.reset();
    }

    @Test
    void listenerReceivesTwoItemsAndReplayWithDraftRowsSuppressesDuplicate() throws Exception {
        SubmittedEssays submitted = submitAttemptWithTwoNonBlankAndOneBlankEssay("essay-hook-listener");

        attemptGradingService.gradeFinishedAttempt(submitted.attemptId());

        assertThat(recordingListener.callsFor(submitted.attemptId())).hasSize(1);
        assertThat(recordingListener.callsFor(submitted.attemptId()).getFirst())
                .containsExactly(submitted.essay1Id(), submitted.essay2Id());

        Integer outboxCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = ? AND payload->>'attemptId' = ?",
                Integer.class,
                ESSAY_PENDING_TOPIC,
                submitted.attemptId().toString());
        assertThat(outboxCount).isEqualTo(1);

        jdbc.update("UPDATE attempt.attempt SET state = 'GRADING' WHERE id = ?", submitted.attemptId());
        attemptGradingService.gradeFinishedAttempt(submitted.attemptId());

        Integer afterReplay = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared.outbox_event WHERE topic = ? AND payload->>'attemptId' = ?",
                Integer.class,
                ESSAY_PENDING_TOPIC,
                submitted.attemptId().toString());
        assertThat(afterReplay).isEqualTo(1);
        assertThat(recordingListener.callsFor(submitted.attemptId())).hasSize(1);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordingListenerConfig {
        @Bean
        RecordingListener recordingEssayPendingListener(JdbcTemplate jdbc) {
            return new RecordingListener(jdbc);
        }
    }

    static class RecordingListener implements EssayPendingListener {

        private final JdbcTemplate jdbc;
        private final List<Call> calls = new CopyOnWriteArrayList<>();

        RecordingListener(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public void onPending(Attempt attempt, List<AttemptItem> pendingItems, Instant now) {
            List<UUID> ids = pendingItems.stream().map(AttemptItem::getId).toList();
            calls.add(new Call(attempt.getId(), ids));
            for (UUID itemId : ids) {
                jdbc.update("""
                        INSERT INTO attempt.essay_ai_draft (item_id, auto_decision, auto_decided_at, state, updated_at)
                        VALUES (?, 'REQUESTED', ?, 'NONE', ?)
                        ON CONFLICT (item_id) DO NOTHING
                        """, itemId, java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));
            }
        }

        void reset() {
            calls.clear();
        }

        List<List<UUID>> callsFor(UUID attemptId) {
            return calls.stream()
                    .filter(c -> c.attemptId().equals(attemptId))
                    .map(Call::itemIds)
                    .toList();
        }

        private record Call(UUID attemptId, List<UUID> itemIds) {}
    }
}
