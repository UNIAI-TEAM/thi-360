package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class SupportQueueTransferIT extends SupportHttpFixture {
    static final String DESK = "/api/v1/admin/support/tickets/";

    @Test
    void concurrentClaimAndClosureEachCommitExactlyOneTransition() throws Exception {
        var learner = login(false, ANDROID);
        UUID ticket = create(learner, ANDROID);
        var received = ok(read(learner, TICKETS + "/" + ticket)).required("receivedAt");
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var first = login(true, null);
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var second = login(true, null);
        String path = DESK + ticket;
        race(first, second, path + "/assignments", Map.of("expectedVersion", 0));
        assertThat(ok(read(first, path)).required("version").asLong()).isEqualTo(1);
        race(first, second, path + "/closure", Map.of("expectedVersion", 1,
                "conclusion", "Investigation complete", "publicResponse", "Your request is resolved."));
        assertThat(ok(read(second, path)).required("version").asLong()).isEqualTo(2);
        var conversation = ok(read(learner, TICKETS + "/" + ticket + "/messages"));
        assertThat(conversation.toString()).contains("Your request is resolved.").doesNotContain("Investigation complete");
        assertThat(ok(read(learner, TICKETS + "/" + ticket)).required("receivedAt")).isEqualTo(received);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support.message WHERE ticket_id=? AND kind='CONCLUSION'",
                Long.class, ticket)).isEqualTo(1L);
    }

    private void race(Session first, Session second, String url, Map<String, ?> body) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var results = threads.invokeAll(List.of(contender(first, url, body, barrier),
                    contender(second, url, body, barrier)), 45, TimeUnit.SECONDS);
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(200, 409);
        }
    }

    private Callable<Integer> contender(Session session, String url, Map<String, ?> body, CyclicBarrier barrier) {
        return () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return send(session, null, url, body).andReturn().getResponse().getStatus();
        };
    }
}
