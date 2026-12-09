package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake.QuestionConflict;

class QuestionConflictIT extends SupportHttpFixture {
    private static final String DESK = "/api/v1/admin/support/tickets";

    @Autowired QuestionConflictIntake conflicts;

    @Test
    void concurrentReportsForSameQuestionVersionMergeIntoOneInternalTicketHiddenFromLearners() throws Exception {
        var learner = login(false, WEB);
        UUID learnerId = account.getId();
        UUID questionId = UUID.randomUUID();
        UUID outputA1 = UUID.randomUUID();
        UUID outputA2 = UUID.randomUUID();

        var barrier = new CyclicBarrier(2);
        List<UUID> returned;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = pool.invokeAll(
                    List.of(
                            reportTask(barrier, new QuestionConflict(questionId, 3, "Stem says 4 terms, note says 5", outputA1)),
                            reportTask(barrier, new QuestionConflict(questionId, 3, "Stem says 4 terms, note says 5", outputA2))),
                    30,
                    TimeUnit.SECONDS);
            returned = List.of(futures.get(0).get(), futures.get(1).get());
        }

        assertThat(returned.get(0)).isEqualTo(returned.get(1));
        UUID ticketId = returned.get(0);

        var row = jdbc.queryForMap(
                "SELECT owner_id, queue_id, category, channel, state, source_id FROM support.ticket WHERE id = ?",
                ticketId);
        assertThat(row.get("owner_id")).isNull();
        assertThat(row.get("queue_id")).isEqualTo(QUEUE);
        assertThat(row.get("category")).isEqualTo("QUESTION");
        assertThat(row.get("channel")).isEqualTo("SYSTEM");
        assertThat(row.get("state")).isEqualTo("NEW");
        assertThat((UUID) row.get("source_id")).isIn(outputA1, outputA2);

        var conflict = jdbc.queryForMap(
                "SELECT question_id, question_version_no, description, report_count, open FROM support.question_conflict WHERE ticket_id = ?",
                ticketId);
        assertThat(conflict.get("question_id")).isEqualTo(questionId);
        assertThat(conflict.get("question_version_no")).isEqualTo(3);
        assertThat(conflict.get("description")).isEqualTo("Stem says 4 terms, note says 5");
        assertThat(conflict.get("report_count")).isEqualTo(2);
        assertThat(conflict.get("open")).isEqualTo(true);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM support.question_conflict_report WHERE ticket_id = ?",
                Long.class, ticketId)).isEqualTo(2L);

        assertThat(ok(read(learner, TICKETS)).required("items")).isEmpty();
        read(learner, TICKETS + "/" + ticketId).andExpect(status().isNotFound());

        var outboxPayloads = jdbc.queryForList(
                "SELECT payload::text FROM shared.outbox_event WHERE payload->>'targetId' = ?",
                String.class, ticketId.toString());
        assertThat(outboxPayloads).hasSize(1);
        var outboxEvent = mapper.readTree(outboxPayloads.getFirst());
        assertThat(outboxEvent.required("actorType").asText()).isEqualTo("SYSTEM");
        assertThat(outboxEvent.path("actorId").isNull()).isTrue();
        assertThat(outboxPayloads.getFirst()).doesNotContain(learnerId.toString());

        newAccount();
        staff(QUEUE, "SUPPORT.VIEW");
        var staffSession = login(true, null);

        var search = ok(read(staffSession, DESK + "/search?filterVersion=1&category=QUESTION"));
        assertThat(search.required("items")).anySatisfy(item -> {
            assertThat(item.required("ticketId").asText()).isEqualTo(ticketId.toString());
            assertThat(item.required("category").asText()).isEqualTo("QUESTION");
            assertThat(item.required("channel").asText()).isEqualTo("SYSTEM");
            assertThat(item.path("accountId").isNull()).isTrue();
        });

        var detail = ok(read(staffSession, DESK + "/" + ticketId));
        assertThat(detail.required("channel").asText()).isEqualTo("SYSTEM");
        assertThat(detail.path("ownerId").isNull()).isTrue();
        assertThat(detail.at("/ticket/category").asText()).isEqualTo("QUESTION");
        assertThat(detail.at("/questionConflict/questionId").asText()).isEqualTo(questionId.toString());
        assertThat(detail.at("/questionConflict/versionNo").asInt()).isEqualTo(3);
        assertThat(detail.at("/questionConflict/reportCount").asInt()).isEqualTo(2);
        assertThat(detail.at("/destination/kind").asText()).isEqualTo("AI_OUTPUT");
        assertThat(detail.at("/destination/key").asText()).isEqualTo(row.get("source_id").toString());
    }

    @Test
    void closedTicketDeduplicatesPriorOutputGloballyWhileNewOutputAndNewVersionOpenSeparateTickets() throws Exception {
        UUID questionId = UUID.randomUUID();
        UUID outputA = UUID.randomUUID();
        UUID outputB = UUID.randomUUID();
        UUID outputV4 = UUID.randomUUID();

        UUID ticketA = conflicts.report(new QuestionConflict(questionId, 3, "Conflict on v3 from A", outputA));

        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var staffSession = login(true, null);
        ok(send(staffSession, null, DESK + "/" + ticketA + "/assignments", Map.of("expectedVersion", 0)));
        ok(send(staffSession, null, DESK + "/" + ticketA + "/closure", Map.of(
                "expectedVersion", 1,
                "conclusion", "Verified question bank fix",
                "publicResponse", "Closed internal question review.")));

        assertThat(jdbc.queryForObject(
                "SELECT open FROM support.question_conflict WHERE ticket_id = ?",
                Boolean.class, ticketA)).isFalse();

        UUID replayedA = conflicts.report(new QuestionConflict(questionId, 3, "Conflict on v3 from A", outputA));
        assertThat(replayedA).isEqualTo(ticketA);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM support.question_conflict WHERE question_id = ? AND question_version_no = 3",
                Long.class, questionId)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT report_count FROM support.question_conflict WHERE ticket_id = ?",
                Integer.class, ticketA)).isEqualTo(1);

        var barrier = new CyclicBarrier(2);
        List<UUID> concurrentB;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = pool.invokeAll(
                    List.of(
                            reportTask(barrier, new QuestionConflict(questionId, 3, "Conflict on v3 from B", outputB)),
                            reportTask(barrier, new QuestionConflict(questionId, 3, "Conflict on v3 from B", outputB))),
                    30,
                    TimeUnit.SECONDS);
            concurrentB = List.of(futures.get(0).get(), futures.get(1).get());
        }

        assertThat(concurrentB.get(0)).isEqualTo(concurrentB.get(1));
        UUID ticketB = concurrentB.get(0);
        assertThat(ticketB).isNotEqualTo(ticketA);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM support.question_conflict WHERE question_id = ? AND question_version_no = 3",
                Long.class, questionId)).isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                "SELECT report_count FROM support.question_conflict WHERE ticket_id = ?",
                Integer.class, ticketB)).isEqualTo(1);

        UUID ticketV4 = conflicts.report(new QuestionConflict(questionId, 4, "Conflict on v4", outputV4));
        assertThat(ticketV4).isNotEqualTo(ticketA).isNotEqualTo(ticketB);
        assertThat(jdbc.queryForObject(
                "SELECT question_version_no FROM support.question_conflict WHERE ticket_id = ?",
                Integer.class, ticketV4)).isEqualTo(4);
        assertThat(jdbc.queryForObject(
                "SELECT report_count FROM support.question_conflict WHERE ticket_id = ?",
                Integer.class, ticketV4)).isEqualTo(1);
    }

    private Callable<UUID> reportTask(CyclicBarrier barrier, QuestionConflict conflict) {
        return () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return conflicts.report(conflict);
        };
    }
}
