package vn.unicom.thi360.identity;

import vn.unicom.thi360.support.workflow.TicketFacts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;

import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;
import vn.unicom.thi360.support.workflow.spi.*;

import java.time.Instant;
import java.util.*;

@Import(SupportIncidentWorkflowIT.GraphProbe.class)
class SupportIncidentWorkflowIT extends SupportHttpFixture {
    static final String DESK = "/api/v1/admin/support",
            SEARCH = DESK + "/tickets/search?filterVersion=1&code=";
    @Autowired SupportWorkflowSource facts;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
    @Autowired SupportResponseClockSource externalClocks;

    @org.springframework.boot.test.context.TestComponent
    @io.swagger.v3.oas.annotations.Hidden
    @RestController
    static class GraphProbe {
        final SupportWorkflowGraph graph;

        GraphProbe(SupportWorkflowGraph graph) {
            this.graph = graph;
        }

        @GetMapping("/api/v1/admin/flow-test/graph/{id}")
        @RequirePermission(Permissions.SUPPORT_VIEW)
        public SupportWorkflowGraph.Page graph(
                @PathVariable UUID id, @RequestParam(required = false) UUID after) {
            return graph.page(SupportWorkflowGraph.Origin.INCIDENT, id, after, 1);
        }
    }

    @Test
    void transfersChangeOnlyTheCurrentTicketScopeAndKeepSeparateHistories() throws Exception {
        var learnerA = login(false, ANDROID);
        UUID ticketA = create(learnerA, ANDROID), ownerA = account.getId();
        newAccount();
        var learnerB = login(false, IOS);
        UUID ticketB = create(learnerB, IOS);
        var original = TicketFacts.of(jdbcTemplate,ticketA);
        var b = UUID.randomUUID();
        newAccount();
        var aid = account.getId();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var onlyA = login(true, null);
        newAccount();
        var bid = account.getId();
        staff(b, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var onlyB = login(true, null);
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        jdbc.update(
                "INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key)"
                        + " VALUES('APP',?,'QUEUE',?)",
                account.getId(),
                b.toString());
        var both = login(true, null);
        String pa = DESK + "/tickets/" + ticketA, pb = DESK + "/tickets/" + ticketB;
        String incident =
                ok(send(
                                onlyA,
                                null,
                                DESK + "/incidents",
                                Map.of("queueId", QUEUE, "title", "Fixture incident")))
                        .required("incidentId")
                        .asText();
        String detail = DESK + "/incidents/" + incident,
                graph = "/api/v1/admin/flow-test/graph/" + incident;
        read(both, detail).andExpect(status().isNotFound());
        var link =
                Map.of(
                        "incidentId",
                        incident,
                        "action",
                        "LINK",
                        "reason",
                        "Fixture evidence",
                        "expectedVersion",
                        0);
        UUID linkA =
                UUID.fromString(
                        ok(send(onlyA, null, pa + "/incident-links", link))
                                .required("transitionId")
                                .asText());
        ok(send(onlyA, null, pb + "/incident-links", link));
        assertThat(ok(read(onlyA, detail)).required("ticketIds")).hasSize(2);

        send(onlyA, null, pa + "/transfers", Map.of("expectedVersion", 1, "destinationQueueId", b))
                .andExpect(status().isBadRequest());
        UUID transfer =
                UUID.fromString(
                        ok(send(onlyA, null, pa + "/transfers", transfer(1, b, bid)))
                                .required("transitionId")
                                .asText());
        assertThat(TicketFacts.of(jdbcTemplate,ticketA).scopeVersion()).isEqualTo(1);
        read(onlyA, pa).andExpect(status().isNotFound());
        read(onlyA, pa + "/history").andExpect(status().isNotFound());
        send(
                        onlyA,
                        null,
                        pa + "/notes",
                        Map.of("expectedVersion", 2, "messageKey", key(), "text", "Fixture"))
                .andExpect(status().isNotFound());
        assertThat(ok(read(onlyA, SEARCH + ticketA)).required("total").asLong()).isZero();
        assertThat(ok(read(onlyA, detail)).required("ticketIds").toString())
                .contains(ticketB.toString())
                .doesNotContain(ticketA.toString());
        assertThat(ok(read(onlyB, detail)).required("ticketIds").toString())
                .contains(ticketA.toString())
                .doesNotContain(ticketB.toString());
        assertThat(ok(read(both, SEARCH + ticketA)).required("items")).hasSize(1);
        assertThat(ok(read(both, detail)).required("ticketIds")).hasSize(2);
        var page = ok(read(onlyB, graph));
        assertThat(page.required("items").get(0).required("changeId").asText())
                .isEqualTo(transfer.toString());
        var next = ok(read(onlyB, graph + "?after=" + page.required("nextAfterChangeId").asText()));
        assertThat(next.required("items").get(0).required("changeId").asText())
                .isEqualTo(linkA.toString());
        assertThat(next.required("nextAfterChangeId").isNull()).isTrue();
        var before = countChanges(ticketA);
        send(
                        onlyB,
                        null,
                        pa + "/closure",
                        Map.of(
                                "expectedVersion",
                                1,
                                "conclusion",
                                "Fixture",
                                "publicResponse",
                                "Reply"))
                .andExpect(status().isConflict());
        send(onlyB, null, pa + "/closure", Map.of("expectedVersion", 2, "conclusion", "Fixture"))
                .andExpect(status().isBadRequest());
        assertThat(countChanges(ticketA)).isEqualTo(before);
        ok(send(onlyB, null, pa + "/transfers", transfer(2, QUEUE, aid)));
        read(onlyB, detail).andExpect(status().isNotFound());
        var after = TicketFacts.of(jdbcTemplate,ticketA);
        assertThat(after.scopeVersion()).isEqualTo(2);
        assertThat(after.ownerId()).isEqualTo(ownerA);
        assertThat(after.receivedAt()).isEqualTo(original.receivedAt());
        var unlink =
                ok(send(
                                onlyA,
                                null,
                                pa + "/incident-links",
                                Map.of(
                                        "expectedVersion",
                                        3,
                                        "incidentId",
                                        incident,
                                        "reason",
                                        "Separate cause",
                                        "action",
                                        "UNLINK")))
                        .required("transitionId")
                        .asText();
        assertThat(
                        facts.changes(Set.of(UUID.fromString(unlink)))
                                .get(UUID.fromString(unlink))
                                .incidentId()
                                .toString())
                .isEqualTo(incident);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM audit.operation_transition WHERE"
                                        + " module='support' AND target_id=? AND transition_key=?",
                                Long.class,
                                ticketA,
                                "TICKET_LINKED:" + unlink))
                .isEqualTo(1);
        assertThat(ok(read(learnerA, TICKETS + "/" + ticketA)).toString())
                .doesNotContain(ticketB.toString(), incident);
        assertThat(ok(read(learnerB, TICKETS + "/" + ticketB)).toString())
                .doesNotContain(ticketA.toString(), incident);
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW");
        var view = login(true, null);
        send(view, null, pa + "/assignments", Map.of("expectedVersion", 4))
                .andExpect(status().isForbidden());
        newAccount();
        staff(UUID.randomUUID(), "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var neither = login(true, null);
        assertThat(ok(read(neither, SEARCH + ticketA)).required("items")).isEmpty();
        read(neither, pa + "/history").andExpect(status().isNotFound());
    }

    @Test
    void externalReceiptsRetainDistinctClocksAndRequireEvidenceOfAHumanResponse() throws Exception {
        UUID ticket = create(login(false, ANDROID), ANDROID);
        var before = TicketFacts.of(jdbcTemplate,ticket);
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var desk = login(true, null);
        String p = DESK + "/tickets/" + ticket;
        Instant received = Instant.parse("2026-11-27T09:30:00Z");
        var external =
                ok(
                        send(
                                desk,
                                null,
                                p + "/channel-receipts",
                                Map.of(
                                        "expectedVersion",
                                        0,
                                        "channel",
                                        "HOTLINE",
                                        "receivedAt",
                                        received.toString(),
                                        "sourceReference",
                                        "fixture-call-" + key())));
        ok(
                send(
                        desk,
                        null,
                        p + "/notes",
                        Map.of(
                                "expectedVersion",
                                1,
                                "text",
                                "Internal note",
                                "messageKey",
                                key())));
        var history = ok(read(desk, p + "/history")).required("items").get(0);
        assertThat(history.required("technicalDueAt").asText()).isEqualTo("2026-12-02T05:00:00Z");
        assertThat(history.required("humanResponseAt").isNull()).isTrue();
        assertThat(TicketFacts.of(jdbcTemplate,ticket).firstPublicResponseAt()).isNull();
        ok(
                send(
                        desk,
                        null,
                        p + "/technical-responses",
                        Map.of(
                                "expectedVersion",
                                2,
                                "receiptId",
                                external.required("transitionId").asText(),
                                "sourceReference",
                                "fixture-human-call",
                                "respondedAt",
                                received.plusSeconds(3600).toString())));
        var stopped = ok(read(desk, p + "/history")).required("items").get(0);
        UUID receiptId = UUID.fromString(external.required("transitionId").asText());
        UUID responseId = UUID.fromString(stopped.required("transitionId").asText());
        var clocks = externalClocks.externalClocks(Set.of(receiptId, responseId, ticket));
        assertThat(clocks).containsOnlyKeys(receiptId, responseId);
        assertThat(clocks.get(receiptId)).isEqualTo(clocks.get(responseId));
        assertThat(clocks.get(receiptId).receivedAt()).isEqualTo(received);
        assertThat(clocks.get(receiptId).responseRecordedAt())
                .isAfterOrEqualTo(clocks.get(receiptId).recordedAt());
        assertThat(stopped.required("humanResponseAt").asText())
                .isEqualTo(received.plusSeconds(3600).toString());
        var after = TicketFacts.of(jdbcTemplate,ticket);
        assertThat(after.receivedAt()).isEqualTo(before.receivedAt());
        assertThat(after.internalResponseDueAt()).isEqualTo(before.internalResponseDueAt());
        assertThat(after.firstPublicResponseAt()).isNull();
    }

    private long countChanges(UUID ticket) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM support.workflow_change WHERE ticket_id=?",
                Long.class,
                ticket);
    }

    @Test
    void changedQueueIncidentAndGraphAnchorsRequireReload() throws Exception {
        var learner = login(false, ANDROID);
        UUID owner = account.getId();
        create(learner, ANDROID);
        create(learner, ANDROID);
        create(learner, ANDROID);
        newAccount();
        UUID destination = UUID.randomUUID();
        staff(destination, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        UUID recipient = account.getId();
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var desk = login(true, null);
        String search =
                DESK
                        + "/tickets/search?filterVersion=1&unassigned=true&accountId="
                        + owner
                        + "&size=1";
        var first = ok(read(desk, search));
        String firstTicket = first.required("items").get(0).required("ticketId").asText();
        var cursor = first.required("nextCursor").asText();
        ok(
                send(
                        desk,
                        null,
                        DESK + "/tickets/" + firstTicket + "/assignments",
                        Map.of("expectedVersion", 0)));
        read(desk, search + "&cursor=" + cursor).andExpect(status().isBadRequest());
        assertThat(ok(read(desk, search)).required("total").asLong()).isEqualTo(2);
        String incidents = DESK + "/incidents";
        ok(send(desk, null, incidents, Map.of("queueId", QUEUE, "title", "Older fixture")));
        String incident =
                ok(send(desk, null, incidents, Map.of("queueId", QUEUE, "title", "Anchor fixture")))
                        .required("incidentId")
                        .asText();
        String ticket = DESK + "/tickets/" + firstTicket;
        ok(
                send(
                        desk,
                        null,
                        ticket + "/incident-links",
                        Map.of(
                                "expectedVersion",
                                1,
                                "incidentId",
                                incident,
                                "action",
                                "LINK",
                                "reason",
                                "Fixture")));
        ok(
                send(
                        desk,
                        null,
                        ticket + "/investigations",
                        Map.of("expectedVersion", 2, "basis", "Fixture")));
        var incidentPage = ok(read(desk, incidents + "?size=1"));
        assertThat(incidentPage.required("items").get(0).required("incidentId").asText())
                .isEqualTo(incident);
        String graph = "/api/v1/admin/flow-test/graph/" + incident;
        var graphCursor = ok(read(desk, graph)).required("nextAfterChangeId").asText();
        ok(send(desk, null, ticket + "/transfers", transfer(3, destination, recipient)));
        var stale =
                read(
                                desk,
                                incidents
                                        + "?size=1&cursor="
                                        + incidentPage.required("nextCursor").asText())
                        .andExpect(status().isBadRequest())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(stale).doesNotContain(firstTicket, incident);
        var staleGraph =
                read(desk, graph + "?after=" + graphCursor)
                        .andExpect(status().isBadRequest())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(staleGraph).doesNotContain(firstTicket, incident, graphCursor);
        assertThat(ok(read(desk, incidents + "?size=1")).required("total").asLong()).isPositive();
    }

    private Map<String, Object> transfer(long version, UUID destination, UUID assignee) {
        return Map.of(
                "expectedVersion",
                version,
                "destinationQueueId",
                destination,
                "recipient",
                Map.of("realm", "APP", "id", assignee),
                "reason",
                "Fixture routing evidence");
    }
}
