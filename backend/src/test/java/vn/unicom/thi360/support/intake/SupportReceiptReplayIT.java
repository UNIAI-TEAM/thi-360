package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import vn.unicom.thi360.shared.config.VerifiedIntakeChannel;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

@org.springframework.test.context.TestPropertySource(
        properties = "thi360.operations.intake.queue-id=eb5ad7e8-80ba-4453-ad54-91dd3be84f66")
class SupportReceiptReplayIT extends IntakeSessionFixture {
    static final String ROOT = "/api/v1/me/support";

    @Test
    void secondSessionCanDiscoverAnEmptyReceiptListWithoutPosting() throws Exception {
        var session = login(false, ANDROID);
        mockMvc.perform(session.authorize(get(ROOT + "/receipts")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void simultaneousSubmissionsAndLostResponseProduceOneDurableTicket() throws Exception {
        var first = login(false, ANDROID);
        var second = login(false, IOS);
        String key = UUID.randomUUID().toString();
        var body =
                Map.of(
                        "requestKey",
                        key,
                        "description",
                        "Fixture description",
                        "category",
                        "OTHER");
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2);
                var gate = java.util.Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            gate.setAutoCommit(false);
            try (var statement = gate.createStatement()) {
                statement.execute("LOCK TABLE support.ticket IN SHARE MODE");
            }
            var futures =
                    java.util.stream.Stream.of(Map.entry(first, ANDROID), Map.entry(second, IOS))
                            .map(
                                    entry ->
                                            executor.submit(
                                                    () -> {
                                                        barrier.await(10, TimeUnit.SECONDS);
                                                        return submit(
                                                                        entry.getKey(),
                                                                        entry.getValue(),
                                                                        body)
                                                                .andExpect(status().isOk())
                                                                .andReturn()
                                                                .getResponse()
                                                                .getContentAsString();
                                                    }))
                            .toList();
            try {
                org.awaitility.Awaitility.await()
                        .atMost(20, TimeUnit.SECONDS)
                        .untilAsserted(
                                () ->
                                        assertThat(
                                                        jdbc.queryForObject(
                                                                """
SELECT count(DISTINCT pid) FROM pg_locks WHERE relation='support.ticket'::regclass
AND mode='RowExclusiveLock' AND NOT granted
""",
                                                                Long.class))
                                                .isEqualTo(2));
            } finally {
                gate.rollback();
            }
            String response = futures.getFirst().get(30, TimeUnit.SECONDS);
            assertThat(futures.getLast().get(30, TimeUnit.SECONDS)).isEqualTo(response);
            String id = mapper.readTree(response).required("ticketId").asText();
            mockMvc.perform(second.authorize(get(ROOT + "/receipts/" + key)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ticketId").value(id));
            mockMvc.perform(second.authorize(get(ROOT + "/receipts")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].ticketId").value(id));
            submit(second, IOS, body)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ticketId").value(id));
            submit(
                            second,
                            IOS,
                            Map.of(
                                    "requestKey",
                                    key,
                                    "description",
                                    "Different",
                                    "category",
                                    "OTHER"))
                    .andExpect(status().isConflict());
            assertThat(
                            jdbc.queryForObject(
                                    "select count(*) from support.message where ticket_id=?::uuid",
                                    Long.class,
                                    id))
                    .isOne();
            assertThat(
                            jdbc.queryForObject(
                                    "select count(*) from shared.outbox_event where"
                                            + " payload->>'targetId'=?",
                                    Long.class,
                                    id))
                    .isOne();
            submit(
                            second,
                            IOS,
                            Map.of(
                                    "requestKey",
                                    UUID.randomUUID().toString(),
                                    "description",
                                    "Fixture description",
                                    "category",
                                    "OTHER"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ticketId").value(org.hamcrest.Matchers.not(id)));
        }
    }

    private ResultActions submit(Session session, VerifiedIntakeChannel platform, Map<String, String> body)
            throws Exception {
        String path = ROOT + "/tickets";
        var request =
                session.authorize(post(path))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(body));
        attach(request, platform);
        return mockMvc.perform(request);
    }
}
