package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import vn.unicom.thi360.support.aireference.AiSupportReferences;
import vn.unicom.thi360.support.aireference.PublishedAiFeedback;

@Import(AiSupportSourceContractIT.LabelledSource.class)
class AiSupportSourceContractIT extends SupportHttpFixture {
    @TestConfiguration
    static class LabelledSource {
        @Bean FakePublishedFeedback syntheticPublishedFeedback() { return new FakePublishedFeedback(); }
    }

    static class FakePublishedFeedback implements PublishedAiFeedback {
        Reference reference;
        boolean visible;
        boolean unavailable;
        private void checkAvailability() {
            if (unavailable) throw new Unavailable(new java.net.SocketTimeoutException("synthetic AI outage"));
        }
        public Optional<Reference> openForSupport(UUID owner, UUID snapshot) {
            checkAvailability();
            if (!visible || reference == null || !owner.equals(reference.ownerId()) || !snapshot.equals(reference.snapshotId())) {
                return Optional.empty();
            }
            return Optional.of(reference);
        }

        public List<UUID> suggestedSnapshotIds(UUID owner, int limit) {
            checkAvailability();
            return reference == null ? List.of() : List.of(reference.snapshotId());
        }
    }

    @Autowired FakePublishedFeedback producer;
    @Autowired AiSupportReferences links;

    @Test
    void outageHidesOnlyTheAiLinkAndPreservesBothTicketsWhenFeedbackReturns() throws Exception {
        var learner = login(false, ANDROID);
        var owner = account.getId();
        var snapshot = UUID.randomUUID();
        var task = UUID.randomUUID();
        var source = Map.of("kind", "AI", "id", snapshot);
        producer.reference = new PublishedAiFeedback.Reference(owner, task, snapshot);
        producer.visible = true;
        var ticket = ok(send(learner, ANDROID, TICKETS, Map.of("requestKey", key(), "category", "AI",
                "description", "Published feedback question", "source", source))).required("ticketId").asText();
        var path = TICKETS + "/" + ticket;
        assertThat(ok(read(learner, path)).required("source")).isEqualTo(mapper.valueToTree(source));
        var otherResult = UUID.randomUUID();
        results.scoreOnlyOwners.put(otherResult, owner);
        String general;
        producer.unavailable = true;
        try {
            var detail = ok(read(learner, path));
            assertThat(detail.required("ticketId").asText()).isEqualTo(ticket);
            assertThat(detail.path("source").isObject()).isFalse();
            assertThat(detail.toString()).doesNotContain(snapshot.toString(), task.toString());
            assertThat(ok(read(learner, ROOT + "/sources?kind=AI"))).isEmpty();
            assertThat(ok(read(learner, ROOT + "/sources?kind=RESULT")).toString()).contains(otherResult.toString());
            var before = counts();
            send(learner, ANDROID, TICKETS, Map.of("requestKey", key(), "category", "AI",
                    "description", "Stale selection", "source", source)).andExpect(status().isNotFound());
            assertThat(counts()).isEqualTo(before);
            general = ok(send(learner, ANDROID, TICKETS, createBody(key()))).required("ticketId").asText();
            var list = ok(read(learner, TICKETS)).required("items");
            assertThat(list.toString()).contains(ticket, general).doesNotContain(snapshot.toString(), task.toString());
        } finally {
            producer.unavailable = false;
            results.scoreOnlyOwners.remove(otherResult);
        }
        assertThat(ok(read(learner, path)).required("source")).isEqualTo(mapper.valueToTree(source));
        assertThat(ok(read(learner, TICKETS + "/" + general)).path("source").isObject()).isFalse();
    }

    @Test
    void ticketCarriesOnlyThePublishedSnapshotAndRechecksSourceAccess() throws Exception {
        var learner = login(false, ANDROID);
        var learnerAccount = account;
        UUID owner = account.getId(), snapshot = UUID.randomUUID(), task = UUID.randomUUID();
        producer.reference = new PublishedAiFeedback.Reference(owner, task, snapshot);
        producer.visible = true;
        assertThat(links.open(owner, snapshot)).contains(producer.reference);
        assertThat(links.open(owner, task)).isEmpty();
        var reference = Map.of("kind", "AI", "id", snapshot);
        var response = ok(send(learner, ANDROID, TICKETS, Map.of("requestKey", key(), "category", "AI",
                "description", "Synthetic feedback issue", "source", reference)));
        var ticket = TICKETS + "/" + response.required("ticketId").asText();
        var view = ok(read(learner, ticket));
        assertThat(view.required("source")).isEqualTo(mapper.valueToTree(reference));
        assertThat(view.toString()).doesNotContain(task.toString());

        newAccount();
        var other = login(false, IOS);
        assertThat(ok(read(other, ROOT + "/sources?kind=AI"))).isEmpty();
        send(other, IOS, TICKETS, Map.of("requestKey", key(), "category", "AI", "description", "Other",
                "source", reference)).andExpect(status().isNotFound());
        producer.visible = false;
        assertThat(links.open(owner, snapshot)).isEmpty();
        assertThat(ok(read(learner, ticket)).path("source").isObject()).isFalse();
        var hidden = Map.of("requestKey", key(), "category", "AI", "description", "Hidden", "source", reference);
        // The fixture still signs for the other account, but the session belongs to the learner.
        send(learner, ANDROID, TICKETS, hidden).andExpect(status().isForbidden());
        account = learnerAccount;
        send(learner, ANDROID, TICKETS, hidden).andExpect(status().isNotFound());
        var general = ok(send(learner, ANDROID, TICKETS, createBody(key())));
        assertThat(ok(read(learner, TICKETS + "/" + general.required("ticketId").asText())).path("source").isObject()).isFalse();
    }
}
