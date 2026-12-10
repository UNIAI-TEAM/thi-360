package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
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

    @Test
    void queueAndDetailReturnReadableSummaryPeopleDeadlinesCountsAndSearch() throws Exception {
        var learner = login(false, ANDROID);
        UUID owner = account.getId();
        String ownerUsername = account.getUsername();
        jdbc.update(
                "UPDATE identity.user_account SET full_name=?, email=?, email_normalized=? WHERE id=?",
                "Nguyễn Văn An",
                "an.nguyen@example.com",
                "an.nguyen@example.com",
                owner);

        String longBody = "Mô tả lỗi rất dài khi nộp bài thi thử HSA " + "chi tiết ".repeat(20);
        UUID ticketA = UUID.fromString(
                ok(send(learner, ANDROID, TICKETS, Map.of(
                        "requestKey", key(),
                        "category", "OTHER",
                        "description", longBody)))
                        .required("ticketId")
                        .asText());
        UUID ticketB = UUID.fromString(
                ok(send(learner, ANDROID, TICKETS, Map.of(
                        "requestKey", key(),
                        "category", "OTHER",
                        "description", "Cần kiểm tra điểm")))
                        .required("ticketId")
                        .asText());
        UUID outOfScope = create(learner, ANDROID);
        jdbc.update("UPDATE support.ticket SET queue_id=? WHERE id=?", UUID.randomUUID(), outOfScope);

        newAccount();
        UUID staffId = account.getId();
        jdbc.update("UPDATE identity.user_account SET full_name=? WHERE id=?", "Trần Thị Hỗ Trợ", staffId);
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var viewer = login(true, null);

        // Assign ticketA to staff (moves to IN_PROGRESS) and record a technical channel receipt deadline
        ok(send(viewer, null, DESK + "/" + ticketA + "/assignments", Map.of("expectedVersion", 0)));
        ok(send(viewer, null, DESK + "/" + ticketA + "/channel-receipts", Map.of(
                "expectedVersion", 1,
                "channel", "EMAIL",
                "sourceReference", "mail-001",
                "receivedAt", "2026-12-01T02:00:00Z")));

        // Search by student full name using q (use MockMvc param to avoid double URL-encoding)
        var byName = ok(mockMvc.perform(viewer.authorize(
                get(DESK + "/search").param("filterVersion", "1").param("q", "Nguyễn Văn An"))));
        assertThat(byName.required("total").asLong()).isEqualTo(2);
        assertThat(byName.required("stateCounts").required("all").asLong()).isEqualTo(2);
        assertThat(byName.required("stateCounts").required("newTickets").asLong()).isEqualTo(1);
        assertThat(byName.required("stateCounts").required("inProgress").asLong()).isEqualTo(1);
        assertThat(byName.required("stateCounts").required("resolved").asLong()).isEqualTo(0);

        JsonNode rowA = null;
        for (JsonNode item : byName.required("items")) {
            if (ticketA.toString().equals(item.required("ticketId").asText())) {
                rowA = item;
            }
        }
        assertThat(rowA).isNotNull();
        assertThat(rowA.required("summary").asText()).hasSize(140).endsWith("…");
        assertThat(rowA.required("ownerName").asText()).isEqualTo("Nguyễn Văn An");
        assertThat(rowA.required("ownerUsername").asText()).isEqualTo(ownerUsername);
        assertThat(rowA.required("ownerEmailMasked").asText()).isEqualTo("an***@example.com");
        assertThat(rowA.required("assigneeName").asText()).isEqualTo("Trần Thị Hỗ Trợ");
        assertThat(rowA.required("lastActivityAt").asText()).isNotBlank();
        assertThat(rowA.required("responseDueAt").asText()).isNotBlank();

        // Filter state=NEW keeps stateCounts across all states while total reflects NEW only
        var onlyNew = ok(read(viewer, DESK + "/search?filterVersion=1&state=NEW&accountId=" + owner));
        assertThat(onlyNew.required("total").asLong()).isEqualTo(1);
        assertThat(onlyNew.required("stateCounts").required("all").asLong()).isEqualTo(2);
        assertThat(onlyNew.required("stateCounts").required("newTickets").asLong()).isEqualTo(1);
        assertThat(onlyNew.required("stateCounts").required("inProgress").asLong()).isEqualTo(1);
        assertThat(onlyNew.required("items").get(0).required("ticketId").asText()).isEqualTo(ticketB.toString());
        assertThat(onlyNew.required("items").get(0).path("responseDueAt").isMissingNode()).isTrue();

        // Search by ticket ID prefix via q (UUIDv7 shares timestamp in first 8 chars, use 18-char prefix)
        var byPrefix = ok(read(viewer, DESK + "/search?filterVersion=1&q=" + ticketB.toString().substring(0, 18)));
        assertThat(byPrefix.required("total").asLong()).isEqualTo(1);
        assertThat(byPrefix.required("items").get(0).required("ticketId").asText()).isEqualTo(ticketB.toString());

        // Search with no match returns empty 200 (not 400)
        var noMatch = ok(read(viewer, DESK + "/search?filterVersion=1&q=no-such-person-xyz"));
        assertThat(noMatch.required("total").asLong()).isEqualTo(0);

        // Hidden initial message must never leak in queue summary
        jdbc.update("UPDATE support.message SET hidden=true WHERE ticket_id=? AND kind='INITIAL'", ticketB);
        var afterHide = ok(read(viewer, DESK + "/search?filterVersion=1&code=" + ticketB));
        assertThat(afterHide.required("items").get(0).path("summary").isMissingNode()).isTrue();

        // Detail endpoint includes readable owner and assignee info
        var detail = ok(read(viewer, DESK + "/" + ticketA));
        assertThat(detail.required("ownerName").asText()).isEqualTo("Nguyễn Văn An");
        assertThat(detail.required("ownerUsername").asText()).isEqualTo(ownerUsername);
        assertThat(detail.required("ownerEmailMasked").asText()).isEqualTo("an***@example.com");
        assertThat(detail.required("assignee").required("displayName").asText()).isEqualTo("Trần Thị Hỗ Trợ");
        assertThat(detail.required("assignee").required("id").asText()).isEqualTo(staffId.toString());
    }
}
