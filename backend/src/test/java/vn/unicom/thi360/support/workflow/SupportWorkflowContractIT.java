package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

class SupportWorkflowContractIT extends SupportHttpFixture {
    private static final String DESK = "/api/v1/admin/support/tickets";

    @Test
    void queueSortsByActivityButFiltersAndFindsBacklogByIntake() throws Exception {
        var learner = login(false, ANDROID);
        UUID owner = account.getId();
        UUID older = create(learner, ANDROID), newer = create(learner, ANDROID);
        UUID elsewhere = create(learner, ANDROID);
        jdbc.update("UPDATE support.ticket SET queue_id=? WHERE id=?", UUID.randomUUID(), elsewhere);
        ageIntake(older, "2026-01-01T01:00:00Z");
        ageIntake(newer, "2026-01-02T01:00:00Z");
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var viewer = login(true, null);
        String path = DESK + "/search?filterVersion=1&size=1&accountId=" + owner;
        String before = firstOf(viewer, path, newer, 2);
        ok(send(viewer, null, DESK + "/" + older + "/investigations",
                Map.of("expectedVersion", 0, "basis", "Checked the submission")));
        String cursor = firstOf(viewer, path, older, 2);
        firstOf(viewer, path + "&cursor=" + cursor, newer, 2);
        firstOf(viewer, path + "&from=2026-01-01T00:00:00Z&until=2026-01-02T00:00:00Z", older, 1);
        String oldest = firstOf(viewer, path + "&oldestFirst=true", older, 2);
        firstOf(viewer, path + "&oldestFirst=true&cursor=" + oldest, newer, 2);
        read(viewer, path + "&cursor=" + oldest).andExpect(status().isBadRequest());
        ok(send(viewer, null, DESK + "/" + newer + "/notes",
                Map.of("expectedVersion", 0, "messageKey", key(), "text", "Checked again")));
        firstOf(viewer, path, newer, 2);
        read(viewer, path + "&cursor=" + before).andExpect(status().isBadRequest());
    }

    private String firstOf(Session viewer, String path, UUID ticket, int total) throws Exception {
        var page = ok(read(viewer, path));
        assertThat(page.required("total").asInt()).isEqualTo(total);
        assertThat(page.required("items").size()).isEqualTo(1);
        assertThat(page.required("items").get(0).required("ticketId").asText()).isEqualTo(ticket.toString());
        return page.path("nextCursor").asText();
    }

    private void ageIntake(UUID ticket, String when) {
        jdbc.update("UPDATE support.ticket SET received_at=?::timestamptz WHERE id=?", when, ticket);
        jdbc.update("UPDATE support.message SET received_at=?::timestamptz WHERE ticket_id=?", when, ticket);
    }

    @Test
    void filteredSearchAndAcceptedDeskListRemainSeparateLiveOperations() throws Exception {
        var learner = login(false, ANDROID);
        UUID ticket = create(learner, ANDROID), owner = account.getId();
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW");
        var viewer = login(true, null);
        var desk = ok(read(viewer, DESK));
        assertThat(desk.required("items").get(0).required("ticket").required("ticketId").asText())
                .isEqualTo(ticket.toString());
        var filtered =
                ok(
                        read(
                                viewer,
                                DESK
                                        + "/search?filterVersion=1&accountId="
                                        + owner
                                        + "&unassigned=true"));
        assertThat(filtered.required("total").asLong()).isEqualTo(1);
        assertThat(filtered.required("items").get(0).required("ticketId").asText())
                .isEqualTo(ticket.toString());
        read(viewer, DESK + "/search?filterVersion=9").andExpect(status().isBadRequest());
        var paths = ok(read(viewer, "/v3/api-docs")).required("paths");
        assertThat(paths.required(DESK).required("get").required("operationId").asText())
                .isEqualTo("listSupportQueue");
        assertThat(
                        paths.required(DESK + "/search")
                                .required("get")
                                .required("operationId")
                                .asText())
                .isEqualTo("searchSupportQueue");
        assertThat(paths.required(DESK + "/{id}").required("get").required("operationId").asText())
                .isEqualTo("getSupportDeskTicket");
    }
}
