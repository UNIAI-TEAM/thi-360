package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

class SupportWorkflowEventIT extends SupportHttpFixture {
    @Autowired SupportWorkflowSource facts;
    @Autowired OutboxRelay relay;

    @Test
    void permanentAuditRetainsOnlyTheCommittedSourceChange() throws Exception {
        var ticket = create(login(false, ANDROID), ANDROID);
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY", "AUDIT.VIEW");
        var desk = login(true, null);
        String path = "/api/v1/admin/support/tickets/" + ticket;
        String marker = "private-fixture-" + key();
        var incidentTime = Instant.parse("2020-01-02T03:00:00Z");
        UUID investigation =
                UUID.fromString(
                        ok(send(
                                        desk,
                                        null,
                                        path + "/investigations",
                                        Map.of("expectedVersion", 0, "basis", marker)))
                                .required("transitionId")
                                .asText());
        UUID receipt =
                UUID.fromString(
                        ok(send(
                                        desk,
                                        null,
                                        path + "/channel-receipts",
                                        Map.of(
                                                "expectedVersion",
                                                1,
                                                "channel",
                                                "EMAIL",
                                                "sourceReference",
                                                marker,
                                                "receivedAt",
                                                incidentTime.toString())))
                                .required("transitionId")
                                .asText());
        UUID response =
                UUID.fromString(
                        ok(send(
                                        desk,
                                        null,
                                        path + "/technical-responses",
                                        Map.of(
                                                "expectedVersion",
                                                2,
                                                "receiptId",
                                                receipt,
                                                "sourceReference",
                                                marker,
                                                "respondedAt",
                                                incidentTime.plusSeconds(60).toString())))
                                .required("transitionId")
                                .asText());
        var before = counts();
        send(desk, null, path + "/investigations", Map.of("expectedVersion", 2, "basis", marker))
                .andExpect(status().isConflict());
        assertThat(counts()).isEqualTo(before);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM support.workflow_change WHERE ticket_id=?",
                                Long.class,
                                ticket))
                .isEqualTo(3);
        var expected =
                Map.of(
                        "TICKET_INVESTIGATED",
                        investigation,
                        "TICKET_CHANNEL_RECORDED",
                        receipt,
                        "TICKET_TECHNICAL_RESPONSE",
                        response);
        var factsById = facts.changes(Set.copyOf(expected.values()));
        assertThat(factsById.get(investigation).ticketVersion()).isEqualTo(1);
        assertThat(factsById.get(receipt).ticketVersion()).isEqualTo(2);
        assertThat(factsById.get(response).ticketVersion()).isEqualTo(3);
        assertThat(factsById.values())
                .allMatch(f -> ticket.equals(f.ticketId()) && f.scopeVersion() == 0);
        for (var entry : expected.entrySet()) {
            var payload =
                    mapper.readTree(
                            jdbc.queryForObject(
                                    "SELECT payload::text FROM shared.outbox_event WHERE"
                                        + " payload->>'action'=? AND payload->>'targetId'=?",
                                    String.class,
                                    entry.getKey(),
                                    ticket.toString()));
            assertThat(payload.required("after"))
                    .isEqualTo(
                            mapper.valueToTree(
                                    Map.of("sourceResultId", entry.getValue().toString())));
            assertThat(payload.toString()).doesNotContain(marker);
        }
        while (relay.relayBatch(500) > 0) {}
        String query = "/api/v1/admin/audit-events?targetType=TICKET&targetId=" + ticket;
        for (var entry : expected.entrySet()) {
            var items = ok(read(desk, query + "&action=" + entry.getKey())).required("items");
            assertThat(items).hasSize(1);
            assertThat(items.get(0).required("after"))
                    .isEqualTo(
                            mapper.valueToTree(
                                    Map.of("sourceResultId", entry.getValue().toString())));
            assertThat(items.toString()).doesNotContain(marker);
        }
        var intakeGroup = supportGroups.byIds(Set.of(QUEUE)).get(QUEUE);
        assertThat(intakeGroup).isNotNull();
        assertThat(
                        ok(read(desk, query + "&action=TICKET_RECEIVED"))
                                .required("items")
                                .get(0)
                                .required("after"))
                .isEqualTo(
                        mapper.valueToTree(
                                Map.of(
                                        "ticketId",
                                        ticket.toString(),
                                        "teamId",
                                        QUEUE.toString(),
                                        "queueNameVi",
                                        intakeGroup.nameVi(),
                                        "queueNameEn",
                                        intakeGroup.nameEn())));
        // The new team can see the ticket's history, but not pointers issued in the original queue.
        UUID destination = UUID.randomUUID();
        newAccount();
        UUID recipient = account.getId();
        staff(destination, "SUPPORT.VIEW", "SUPPORT.MODIFY", "AUDIT.VIEW");
        var newDesk = login(true, null);
        ok(send(desk, null, path + "/transfers", Map.of("expectedVersion", 3, "destinationQueueId", destination,
                "recipient", Map.of("realm", "APP", "id", recipient), "reason", "Fixture queue transfer")));
        assertThat(ok(read(desk, query)).required("totalItems").asLong()).isZero();
        for (String action : java.util.List.of("TICKET_RECEIVED", "TICKET_INVESTIGATED")) {
            var items = ok(read(newDesk, query + "&action=" + action)).required("items");
            assertThat(items).hasSize(1);
            assertThat(items.get(0).path("after").isObject()).isFalse();
        }
    }
}
