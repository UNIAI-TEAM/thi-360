package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import vn.unicom.thi360.support.intake.spi.PublishedAiFeedback;

@Import(SupportCategoryGuardIT.AiFeedbackPort.class)
class SupportCategoryGuardIT extends SupportHttpFixture {

    @TestConfiguration
    static class AiFeedbackPort {
        @Bean
        GuardFeedback guardFeedback() {
            return new GuardFeedback();
        }
    }

    static class GuardFeedback implements PublishedAiFeedback {
        final Map<UUID, Reference> refs = new ConcurrentHashMap<>();

        @Override
        public Optional<Reference> openForSupport(UUID owner, UUID snapshotId) {
            return Optional.ofNullable(refs.get(snapshotId)).filter(r -> r.ownerId().equals(owner));
        }

        @Override
        public List<UUID> suggestedSnapshotIds(UUID owner, int limit) {
            return List.of();
        }
    }

    @Autowired GuardFeedback feedback;

    @Test
    void learnerRejectsQuestionCategoryDbEnforcesSystemInvariantsAndExistingCategoriesKeepWorking() throws Exception {
        var learner = login(true, WEB);
        UUID owner = account.getId();

        var before = counts();
        send(learner, WEB, TICKETS, Map.of(
                "requestKey", key(),
                "category", "QUESTION",
                "description", "Learner attempting internal category"))
                .andExpect(status().isBadRequest());
        assertThat(counts()).isEqualTo(before);

        byte[] digest = new byte[32];
        Timestamp now = Timestamp.from(Instant.now());
        String insert = """
                INSERT INTO support.ticket(id, owner_id, request_key, fingerprint, queue_id,
                    category, channel, received_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;

        assertThatThrownBy(() -> jdbc.update(
                insert, UUID.randomUUID(), null, key(), digest, QUEUE, "QUESTION", "WEB", now))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                insert, UUID.randomUUID(), owner, key(), digest, QUEUE, "QUESTION", "WEB", now))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                insert, UUID.randomUUID(), owner, key(), digest, QUEUE, "QUESTION", "SYSTEM", now))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                insert, UUID.randomUUID(), null, key(), digest, QUEUE, "OTHER", "SYSTEM", now))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                insert, UUID.randomUUID(), null, key(), digest, QUEUE, "OTHER", "WEB", now))
                .isInstanceOf(DataIntegrityViolationException.class);

        for (String category : List.of("ORDER", "ATTEMPT", "RESULT", "OTHER")) {
            var res = ok(send(learner, WEB, TICKETS, Map.of(
                    "requestKey", key(),
                    "category", category,
                    "description", "Valid learner category " + category)));
            assertThat(res.required("result").asText()).isEqualTo("RECORDED");
        }

        UUID outputId = UUID.randomUUID();
        feedback.refs.put(outputId, new PublishedAiFeedback.Reference(owner, UUID.randomUUID(), outputId));
        var aiRes = ok(send(learner, WEB, TICKETS, Map.of(
                "requestKey", key(),
                "category", "AI",
                "description", "Valid learner AI ticket",
                "source", Map.of("kind", "AI", "id", outputId))));
        assertThat(aiRes.required("result").asText()).isEqualTo("RECORDED");
    }
}
