package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;

import java.util.Map;
import java.util.UUID;

class SupportWorkflowContractIT extends SupportHttpFixture {
    private static final String DESK = "/api/v1/admin/support/tickets";

    @Autowired private SupportGroupAdministration supportGroupAdmin;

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
        assertThat(rowA.required("queueNameVi").asText()).isNotBlank();
        assertThat(rowA.required("queueNameEn").asText()).isNotBlank();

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

        // Detail endpoint includes readable owner, assignee, short code, summary and response deadline
        var detail = ok(read(viewer, DESK + "/" + ticketA));
        String ticketACode = detail.required("ticket").required("code").asText();
        assertThat(ticketACode).matches("^HT\\d{6}[A-Z0-9]{6}$");
        assertThat(detail.required("ownerName").asText()).isEqualTo("Nguyễn Văn An");
        assertThat(detail.required("ownerUsername").asText()).isEqualTo(ownerUsername);
        assertThat(detail.required("ownerEmailMasked").asText()).isEqualTo("an***@example.com");
        assertThat(detail.required("assignee").required("displayName").asText()).isEqualTo("Trần Thị Hỗ Trợ");
        assertThat(detail.required("assignee").required("id").asText()).isEqualTo(staffId.toString());
        assertThat(detail.required("summary").asText()).hasSize(140).endsWith("…");
        assertThat(detail.required("responseDueAt").asText()).isNotBlank();
        assertThat(detail.required("defaultIntakeQueue").asBoolean()).isTrue();
        assertThat(detail.required("queueNameVi").asText()).isNotBlank();
        assertThat(detail.required("queueNameEn").asText()).isNotBlank();

        // Search by HT short code via both code and q parameters
        var byShortCode = ok(read(viewer, DESK + "/search?filterVersion=1&code=" + ticketACode));
        assertThat(byShortCode.required("total").asLong()).isEqualTo(1);
        assertThat(byShortCode.required("items").get(0).required("code").asText()).isEqualTo(ticketACode);

        var byShortCodeQ = ok(read(viewer, DESK + "/search?filterVersion=1&q=" + ticketACode.toLowerCase(java.util.Locale.ROOT)));
        assertThat(byShortCodeQ.required("total").asLong()).isEqualTo(1);
        assertThat(byShortCodeQ.required("items").get(0).required("ticketId").asText()).isEqualTo(ticketA.toString());

        // Learner endpoints also expose the short HT code
        var learnerTicket = ok(read(learner, TICKETS + "/" + ticketA));
        assertThat(learnerTicket.required("code").asText()).isEqualTo(ticketACode);

        // Eligible assignees endpoint returns authorized staff (excludes view-only staff)
        newAccount();
        UUID viewOnlyId = account.getId();
        staff(QUEUE, "SUPPORT.VIEW");
        var viewOnly = login(true, null);
        read(viewOnly, DESK + "/" + ticketA + "/assignees").andExpect(status().isForbidden());

        var assignees = ok(read(viewer, DESK + "/" + ticketA + "/assignees"));
        assertThat(assignees.isArray()).isTrue();
        var assigneeIds = new java.util.ArrayList<String>();
        for (JsonNode option : assignees) {
            assigneeIds.add(option.required("id").asText());
        }
        assertThat(assigneeIds).contains(staffId.toString());
        assertThat(assigneeIds).doesNotContain(viewOnlyId.toString());

        // Transfer queues excludes the current queue and includes other authorized active queues
        String otherSuffix = UUID.randomUUID().toString().substring(0, 8);
        SupportGroupRecord otherGroup = supportGroupAdmin.create(
                "Nhóm chuyển " + otherSuffix, "Transfer team " + otherSuffix);
        UUID otherQueue = otherGroup.id();
        jdbc.update(
                "INSERT INTO identity.ops_group_grant(realm, principal_id, kind, group_key) VALUES ('APP', ?, 'QUEUE', ?)",
                staffId,
                otherQueue.toString());
        var transferQueues = ok(read(viewer, DESK + "/" + ticketA + "/transfer-queues"));
        assertThat(transferQueues.size()).isEqualTo(1);
        assertThat(transferQueues.get(0).required("queueId").asText()).isEqualTo(otherQueue.toString());
        assertThat(transferQueues.get(0).required("code").asText()).startsWith("NH-");
        assertThat(transferQueues.get(0).required("nameVi").asText()).isEqualTo(otherGroup.nameVi());
        assertThat(transferQueues.get(0).required("nameEn").asText()).isEqualTo(otherGroup.nameEn());

        // Incident gets SC short code and links cleanly into ticket detail & history
        UUID incidentId = UUID.fromString(
                ok(send(viewer, null, "/api/v1/admin/support/incidents", Map.of(
                        "queueId", QUEUE.toString(),
                        "title", "Sự cố cổng thanh toán VNPAY")))
                        .required("incidentId")
                        .asText());
        ok(send(viewer, null, DESK + "/" + ticketA + "/incident-links", Map.of(
                "expectedVersion", 2,
                "incidentId", incidentId.toString(),
                "reason", "Trùng thời điểm gián đoạn",
                "action", "LINK")));
        var linkedDetail = ok(read(viewer, DESK + "/" + ticketA));
        String incidentCode = linkedDetail.required("incident").required("code").asText();
        assertThat(incidentCode).matches("^SC\\d{6}[A-Z0-9]{6}$");
        assertThat(linkedDetail.required("incident").required("title").asText())
                .isEqualTo("Sự cố cổng thanh toán VNPAY");

        var incidentDetail = ok(read(viewer, "/api/v1/admin/support/incidents/" + incidentId));
        assertThat(incidentDetail.required("incident").required("code").asText()).isEqualTo(incidentCode);
        assertThat(incidentDetail.required("incident").required("queueCode").asText()).startsWith("NH-");
        assertThat(incidentDetail.required("incident").required("defaultIntakeQueue").asBoolean()).isTrue();
        assertThat(incidentDetail.required("incident").required("queueNameVi").asText()).isNotBlank();
        assertThat(incidentDetail.required("incident").required("queueNameEn").asText()).isNotBlank();
        assertThat(incidentDetail.required("incident").required("linkedTicketCount").asLong()).isEqualTo(1);
        assertThat(incidentDetail.required("incident").required("creatorName").asText()).isEqualTo("Trần Thị Hỗ Trợ");
        assertThat(incidentDetail.required("incident").required("creatorRealm").asText()).isEqualTo("APP");
        assertThat(incidentDetail.required("tickets").size()).isEqualTo(1);
        assertThat(incidentDetail.required("tickets").get(0).required("code").asText()).isEqualTo(ticketACode);
    }

    @Test
    void incidentListReturnsReadableMetadataAndPlatformAdminSeesAllQueues() throws Exception {
        var learner = login(false, ANDROID);
        UUID ticketA = create(learner, ANDROID);
        UUID ticketB = create(learner, ANDROID);
        String otherSuffix = UUID.randomUUID().toString().substring(0, 8);
        SupportGroupRecord otherGroup = supportGroupAdmin.create(
                "Hỗ trợ thanh toán " + otherSuffix, "Payment support " + otherSuffix);
        UUID otherQueue = otherGroup.id();
        jdbc.update("UPDATE support.ticket SET queue_id=? WHERE id=?", otherQueue, ticketB);

        newAccount();
        UUID staffAId = account.getId();
        String staffAUsername = account.getUsername();
        jdbc.update("UPDATE identity.user_account SET full_name=? WHERE id=?", "Phạm Minh Anh", staffAId);
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var staffA = login(true, null);

        newAccount();
        UUID staffBId = account.getId();
        jdbc.update("UPDATE identity.user_account SET full_name=? WHERE id=?", "Lê Quốc Bảo", staffBId);
        staff(otherQueue, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var staffB = login(true, null);

        String incidentsPath = "/api/v1/admin/support/incidents";
        UUID incidentA = UUID.fromString(
                ok(send(staffA, null, incidentsPath, Map.of(
                        "queueId", QUEUE.toString(),
                        "title", "Sự cố đăng nhập nhóm mặc định")))
                        .required("incidentId")
                        .asText());
        UUID incidentB = UUID.fromString(
                ok(send(staffB, null, incidentsPath, Map.of(
                        "queueId", otherQueue.toString(),
                        "title", "Sự cố thanh toán nhóm khác")))
                        .required("incidentId")
                        .asText());

        ok(send(staffA, null, DESK + "/" + ticketA + "/incident-links", Map.of(
                "expectedVersion", 0,
                "incidentId", incidentA.toString(),
                "reason", "Cùng nguyên nhân",
                "action", "LINK")));
        ok(send(staffB, null, DESK + "/" + ticketB + "/incident-links", Map.of(
                "expectedVersion", 0,
                "incidentId", incidentB.toString(),
                "reason", "Cùng nguyên nhân",
                "action", "LINK")));

        // Staff A only sees incidents within their queue scope, with readable metadata
        var listA = ok(read(staffA, incidentsPath + "?size=30"));
        JsonNode rowA = null;
        for (JsonNode item : listA.required("items")) {
            String itemId = item.required("incidentId").asText();
            assertThat(itemId).isNotEqualTo(incidentB.toString());
            if (incidentA.toString().equals(itemId)) {
                rowA = item;
            }
        }
        assertThat(rowA).isNotNull();
        assertThat(rowA.required("code").asText()).matches("^SC\\d{6}[A-Z0-9]{6}$");
        assertThat(rowA.required("title").asText()).isEqualTo("Sự cố đăng nhập nhóm mặc định");
        assertThat(rowA.required("queueCode").asText()).startsWith("NH-");
        assertThat(rowA.required("defaultIntakeQueue").asBoolean()).isTrue();
        assertThat(rowA.required("queueNameVi").asText()).isNotBlank();
        assertThat(rowA.required("queueNameEn").asText()).isNotBlank();
        assertThat(rowA.required("linkedTicketCount").asLong()).isEqualTo(1);
        assertThat(rowA.required("creatorName").asText()).isEqualTo("Phạm Minh Anh");
        assertThat(rowA.required("creatorUsername").asText()).isEqualTo(staffAUsername);
        assertThat(rowA.required("creatorRealm").asText()).isEqualTo("APP");
        assertThat(rowA.required("createdAt").asText()).isNotBlank();

        // Platform admin (MASTER) sees incidents across ALL queues
        Cookie platformCookie = platformAdminCookie();
        var platformRes = mockMvc.perform(get(incidentsPath + "?size=50").cookie(platformCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        var platformList = mapper.readTree(platformRes.getContentAsByteArray());
        JsonNode platformRowA = null;
        JsonNode platformRowB = null;
        for (JsonNode item : platformList.required("items")) {
            String itemId = item.required("incidentId").asText();
            if (incidentA.toString().equals(itemId)) {
                platformRowA = item;
            } else if (incidentB.toString().equals(itemId)) {
                platformRowB = item;
            }
        }
        assertThat(platformRowA).isNotNull();
        assertThat(platformRowA.required("defaultIntakeQueue").asBoolean()).isTrue();
        assertThat(platformRowA.required("linkedTicketCount").asLong()).isEqualTo(1);
        assertThat(platformRowA.required("creatorName").asText()).isEqualTo("Phạm Minh Anh");

        assertThat(platformRowB).isNotNull();
        assertThat(platformRowB.required("code").asText()).matches("^SC\\d{6}[A-Z0-9]{6}$");
        assertThat(platformRowB.required("title").asText()).isEqualTo("Sự cố thanh toán nhóm khác");
        assertThat(platformRowB.required("queueCode").asText()).startsWith("NH-");
        assertThat(platformRowB.required("defaultIntakeQueue").asBoolean()).isFalse();
        assertThat(platformRowB.required("queueNameVi").asText()).isEqualTo(otherGroup.nameVi());
        assertThat(platformRowB.required("queueNameEn").asText()).isEqualTo(otherGroup.nameEn());
        assertThat(platformRowB.required("linkedTicketCount").asLong()).isEqualTo(1);
        assertThat(platformRowB.required("creatorName").asText()).isEqualTo("Lê Quốc Bảo");
        assertThat(platformRowB.required("creatorRealm").asText()).isEqualTo("APP");

        // Platform admin can also read incident detail from any queue
        var platformDetailRes = mockMvc.perform(get(incidentsPath + "/" + incidentB).cookie(platformCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        var platformDetail = mapper.readTree(platformDetailRes.getContentAsByteArray());
        assertThat(platformDetail.required("incident").required("title").asText())
                .isEqualTo("Sự cố thanh toán nhóm khác");
        assertThat(platformDetail.required("incident").required("linkedTicketCount").asLong()).isEqualTo(1);
        assertThat(platformDetail.required("tickets")).hasSize(1);
    }

    private Cookie platformAdminCookie() throws Exception {
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        return response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
    }
}
