package vn.unicom.thi360.reporting.query;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.PermissionCatalog;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SecurityProperties;
import vn.unicom.thi360.shared.security.SessionStore;

class AiAndSupportReportSourcesIT extends AbstractIntegrationTest {
    private static final String ROOT = "/api/v1/admin/reports";
    private static final ZoneId VN = ZoneId.of(ReportFilter.ZONE);

    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired SessionStore sessions;
    @Autowired SecurityProperties security;
    @Autowired PermissionCatalog permissionCatalog;

    private record Actor(UUID id, Realm realm, String sid, RequestPostProcessor auth) {}

    private RequestPostProcessor withSessionAuth(CurrentUser current, String sid) {
        RequestPostProcessor auth = authentication(new CurrentUserAuthenticationToken(current, sid, LoginChannel.WEB));
        String origin = security.adminOrigins().getFirst();
        return request -> {
            request.addHeader("Origin", origin);
            return auth.postProcessRequest(request);
        };
    }

    private Actor appStaff(List<String> groups, List<UUID> queues, String... permissions) {
        UUID userId = UUID.randomUUID();
        String username = "rep." + userId.toString().substring(0, 8);
        db.update("""
                INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status)
                VALUES (?,?,?,?,'Report Staff',1,2)
                """, userId, username, username, username);
        UUID roleId = UUID.randomUUID();
        db.update("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",
                roleId, username, username, username);
        db.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)", userId, roleId);
        for (String code : permissions) {
            db.update("""
                    INSERT INTO identity.role_permission(role_id,permission_id)
                    SELECT ?,id FROM identity.permission WHERE code=?
                    """, roleId, code);
        }
        for (String group : groups) {
            db.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'METRIC',?)",
                    userId, group);
        }
        for (UUID queue : queues) {
            db.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'QUEUE',?)",
                    userId, queue.toString());
        }
        String sid = "sid-" + UUID.randomUUID();
        sessions.createSession(sid, userId, Realm.APP, LoginChannel.WEB);
        var current = new CurrentUser(userId, username, Realm.APP, Access.MANAGE,
                permissionCatalog.encodeCodes(List.of(permissions)));
        return new Actor(userId, Realm.APP, sid, withSessionAuth(current, sid));
    }

    private Actor masterAdmin() {
        UUID id = UUID.randomUUID();
        String username = "master." + id.toString().substring(0, 8);
        db.update("INSERT INTO identity.platform_admin(id,username) VALUES (?,?)", id, username);
        String sid = "sid-" + UUID.randomUUID();
        sessions.createSession(sid, id, Realm.MASTER, LoginChannel.WEB);
        var current = new CurrentUser(id, username, Realm.MASTER, Access.MANAGE,
                PermissionSet.all(permissionCatalog.allCodes()));
        return new Actor(id, Realm.MASTER, sid, withSessionAuth(current, sid));
    }

    private JsonNode postSnapshot(Actor actor, Map<String, Object> filter) throws Exception {
        var bytes = mockMvc.perform(post(ROOT + "/snapshots")
                        .with(actor.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("filterVersion", 1, "filter", filter))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        return json.readTree(bytes);
    }

    private JsonNode getSnapshot(Actor actor, String snapshotId) throws Exception {
        var bytes = mockMvc.perform(get(ROOT + "/snapshots/" + snapshotId).with(actor.auth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        return json.readTree(bytes);
    }

    private UUID insertAiTask(String feature, UUID ownerId, String state, String failure, Instant createdAt) {
        UUID id = UUID.randomUUID();
        Timestamp leaseUntil = "RUNNING".equals(state) ? Timestamp.from(createdAt.plusSeconds(300)) : null;
        db.update("""
                INSERT INTO ai.task(id,feature,result_key,owner_id,subject,locale,fingerprint,state,failure,
                    created_at,lease_until)
                VALUES (?,?,?,?, '{}'::jsonb, 'vi', 'fp', ?, ?, ?, ?)
                """, id, feature, "rk-" + id, ownerId, state, failure, Timestamp.from(createdAt), leaseUntil);
        return id;
    }

    private void insertModelCall(UUID taskId, String usageFeature, int callNo, Long inputTokens, Long outputTokens, Instant sentAt) {
        db.update("""
                INSERT INTO ai.model_call(id,task_id,usage_feature,call_no,model_sent,input_tokens,output_tokens,outcome,sent_at,finished_at)
                VALUES (?,?,?,?,'gpt-4o-mini',?,?,'OK',?,?)
                """, UUID.randomUUID(), taskId, usageFeature, callNo, inputTokens, outputTokens,
                Timestamp.from(sentAt), Timestamp.from(sentAt.plusSeconds(1)));
    }

    private UUID insertTicket(UUID queueId, Instant receivedAt, Instant closedAt, UUID incidentId) {
        UUID id = UUID.randomUUID();
        String state = closedAt == null ? "NEW" : "RESOLVED";
        db.update("""
                INSERT INTO support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,state,received_at,closed_at,incident_id)
                VALUES (?,?,?,decode('00','hex'),?,'OTHER','WEB',?,?,?,?)
                """, id, UUID.randomUUID(), "rk-" + id, queueId, state, Timestamp.from(receivedAt),
                closedAt == null ? null : Timestamp.from(closedAt), incidentId);
        return id;
    }

    private UUID insertIncident(UUID queueId, UUID creatorId, Instant createdAt) {
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO support.incident(id,queue_id,created_by,creator_realm,created_at,title)
                VALUES (?,?,?,'APP',?,'Incident fixture')
                """, id, queueId, creatorId, Timestamp.from(createdAt));
        return id;
    }

    private UUID insertWorkflowChange(UUID ticketId, long ticketVersion, String action, UUID queueId, UUID actorId, Instant occurredAt) {
        UUID changeId = UUID.randomUUID();
        db.update("""
                INSERT INTO support.workflow_change(id,ticket_id,ticket_version,scope_version,action,occurred_at,actor_id,actor_realm,queue_id)
                VALUES (?,?,?,0,?,?,?,'APP',?)
                """, changeId, ticketId, ticketVersion, action, Timestamp.from(occurredAt), actorId, queueId);
        return changeId;
    }

    private void insertChannelReceipt(UUID ticketId, UUID queueId, UUID actorId, long version,
            Instant receivedAt, Instant dueAt, Instant respondedAt) {
        UUID receiptChange = insertWorkflowChange(ticketId, version, "CHANNEL_RECEIPT", queueId, actorId, receivedAt);
        UUID responseChange = respondedAt == null ? null
                : insertWorkflowChange(ticketId, version + 1, "TECHNICAL_RESPONSE", queueId, actorId, respondedAt);
        db.update("""
                INSERT INTO support.channel_receipt(id,ticket_id,channel,source_reference,received_at,due_at,rule_version,
                    response_change_id,response_reference,responded_at)
                VALUES (?,?,'EMAIL',?,?,?,'TECHNICAL_24_WEEKDAY_V1',?,?,?)
                """, receiptChange, ticketId, "ref-" + receiptChange, Timestamp.from(receivedAt), Timestamp.from(dueAt),
                responseChange, responseChange == null ? null : "resp-" + responseChange,
                respondedAt == null ? null : Timestamp.from(respondedAt));
    }

    private void insertRefundClock(UUID ticketId, UUID queueId, UUID actorId, long version,
            Instant emailAt, Instant dueAt, Instant humanResponseAt) {
        UUID emailChange = insertWorkflowChange(ticketId, version, "REFUND_CLOCK", queueId, actorId, emailAt);
        db.update("""
                INSERT INTO support.refund_clock_evidence(change_id,ticket_id,evidence_id,kind,effective_at,email_fields,
                    due_at,rule_version,calendar_refs)
                VALUES (?,?,?,'EMAIL',?,7,?,'VALID_EMAIL_3D_V1','{}'::jsonb)
                """, emailChange, ticketId, UUID.randomUUID(), Timestamp.from(emailAt), Timestamp.from(dueAt));
        if (humanResponseAt != null) {
            UUID respChange = insertWorkflowChange(ticketId, version + 1, "REFUND_CLOCK", queueId, actorId, humanResponseAt);
            db.update("""
                    INSERT INTO support.refund_clock_evidence(change_id,ticket_id,evidence_id,kind,effective_at,related_email)
                    VALUES (?,?,?,'HUMAN_RESPONSE',?,?)
                    """, respChange, ticketId, UUID.randomUUID(), Timestamp.from(humanResponseAt), emailChange);
        }
    }

    @Test
    void aiMetricsWithDataZeroFeatureFilterOngoingPeriodAndSavedReopen() throws Exception {
        var viewer = appStaff(List.of("AI"), List.of(), "REPORT.VIEW");
        var noAiViewer = appStaff(List.of("SUPPORT"), List.of(UUID.randomUUID()), "REPORT.VIEW");
        var master = masterAdmin();

        LocalDate day = LocalDate.of(2023, 5, 10);
        Instant t0 = day.atTime(9, 0).atZone(VN).toInstant();
        UUID user1 = UUID.randomUUID();
        UUID user2 = UUID.randomUUID();

        // EXPLANATION tasks: 1 REQUESTED, 1 RUNNING, 1 COMPLETED (2 model calls), 1 FAILED (timeout, null tokens)
        insertAiTask("EXPLANATION", user1, "REQUESTED", null, t0);
        UUID runningTask = insertAiTask("EXPLANATION", user1, "RUNNING", null, t0.plusSeconds(10));
        UUID expCompleted = insertAiTask("EXPLANATION", user2, "COMPLETED", null, t0.plusSeconds(20));
        UUID expFailed = insertAiTask("EXPLANATION", user2, "FAILED", "TIMEOUT", t0.plusSeconds(30));
        insertModelCall(expCompleted, "EXPLANATION", 1, 100L, 50L, t0.plusSeconds(21));
        insertModelCall(expCompleted, "EXPLANATION", 2, 200L, 100L, t0.plusSeconds(22));
        insertModelCall(expFailed, "EXPLANATION", 1, null, null, t0.plusSeconds(31));

        // STRENGTH_WEAKNESS task: 1 COMPLETED by user1
        UUID swCompleted = insertAiTask("STRENGTH_WEAKNESS", user1, "COMPLETED", null, t0.plusSeconds(40));
        insertModelCall(swCompleted, "ANALYSIS", 1, 300L, 150L, t0.plusSeconds(41));

        // Internal media step task (must NOT be counted as a user-facing main task)
        UUID mediaStep = insertAiTask("IMAGE_DESCRIPTION", null, "COMPLETED", null, t0.plusSeconds(50));
        insertModelCall(mediaStep, "IMAGE_DESCRIPTION", 1, 999L, 999L, t0.plusSeconds(51));
        // Connection test call (task_id IS NULL -> must NOT be counted)
        insertModelCall(null, "CONNECTION_TEST", 1, 500L, 500L, t0.plusSeconds(52));
        // Out-of-period task (previous day -> must NOT be counted)
        UUID outside = insertAiTask("EXPLANATION", UUID.randomUUID(), "COMPLETED", null, t0.minusSeconds(86400));
        insertModelCall(outside, "EXPLANATION", 1, 777L, 777L, t0.minusSeconds(86400));

        // 1) All features
        var all = postSnapshot(viewer, Map.of("group", "AI", "fromDate", day.toString(), "toDate", day.toString()));
        assertEquals("DATA", all.at("/totals/tasks/availability").asText());
        assertEquals(5L, all.at("/totals/tasks/value").longValue());
        assertEquals(2L, all.at("/totals/processing/value").longValue());
        assertEquals(2L, all.at("/totals/succeeded/value").longValue());
        assertEquals(1L, all.at("/totals/failed/value").longValue());
        assertEquals(2L, all.at("/totals/aiUsers/value").longValue());
        assertEquals(900L, all.at("/totals/chargedUnits/value").longValue());
        assertEquals(all.at("/asOf").asText(), all.at("/watermarks/AI_TASK/asOf").asText());

        // 2) Filter feature = EXPLANATION
        var expOnly = postSnapshot(viewer, Map.of(
                "group", "AI", "fromDate", day.toString(), "toDate", day.toString(), "feature", "EXPLANATION"));
        assertEquals(4L, expOnly.at("/totals/tasks/value").longValue());
        assertEquals(2L, expOnly.at("/totals/processing/value").longValue());
        assertEquals(1L, expOnly.at("/totals/succeeded/value").longValue());
        assertEquals(1L, expOnly.at("/totals/failed/value").longValue());
        assertEquals(2L, expOnly.at("/totals/aiUsers/value").longValue());
        assertEquals(450L, expOnly.at("/totals/chargedUnits/value").longValue());

        // 3) Filter feature = STRENGTH_WEAKNESS
        var swOnly = postSnapshot(viewer, Map.of(
                "group", "AI", "fromDate", day.toString(), "toDate", day.toString(), "feature", "STRENGTH_WEAKNESS"));
        assertEquals(1L, swOnly.at("/totals/tasks/value").longValue());
        assertEquals("CONFIRMED_ZERO", swOnly.at("/totals/processing/availability").asText());
        assertEquals(0L, swOnly.at("/totals/processing/value").longValue());
        assertEquals(1L, swOnly.at("/totals/succeeded/value").longValue());
        assertEquals("CONFIRMED_ZERO", swOnly.at("/totals/failed/availability").asText());
        assertEquals(1L, swOnly.at("/totals/aiUsers/value").longValue());
        assertEquals(450L, swOnly.at("/totals/chargedUnits/value").longValue());

        // 4) Empty period -> CONFIRMED_ZERO for all 6 AI metrics
        var emptyDay = LocalDate.of(2016, 1, 15).toString();
        var empty = postSnapshot(viewer, Map.of("group", "AI", "fromDate", emptyDay, "toDate", emptyDay));
        for (String key : List.of("tasks", "processing", "succeeded", "failed", "aiUsers", "chargedUnits")) {
            assertEquals("CONFIRMED_ZERO", empty.at("/totals/" + key + "/availability").asText(), key);
            assertEquals(0L, empty.at("/totals/" + key + "/value").longValue(), key);
        }

        // 5) Reopen saved snapshot stays immutable after live mutation
        db.update("UPDATE ai.task SET state='COMPLETED', lease_until=NULL, finished_at=now() WHERE id=?", runningTask);
        insertModelCall(runningTask, "EXPLANATION", 1, 1000L, 500L, t0.plusSeconds(60));
        var reopened = getSnapshot(viewer, all.required("snapshotId").asText());
        assertEquals(all, reopened);
        var updated = postSnapshot(viewer, Map.of("group", "AI", "fromDate", day.toString(), "toDate", day.toString()));
        assertEquals(1L, updated.at("/totals/processing/value").longValue());
        assertEquals(3L, updated.at("/totals/succeeded/value").longValue());
        assertEquals(2400L, updated.at("/totals/chargedUnits/value").longValue());

        // 6) Ongoing period (ending today) computes up to asOf and records asOf
        LocalDate today = LocalDate.now(VN);
        Instant recent = Instant.now().minusSeconds(60);
        UUID ongoingTask = insertAiTask("EXPLANATION", UUID.randomUUID(), "COMPLETED", null, recent);
        insertModelCall(ongoingTask, "EXPLANATION", 1, 40L, 60L, recent.plusSeconds(1));
        var ongoing = postSnapshot(master, Map.of(
                "group", "AI", "fromDate", today.minusDays(1).toString(), "toDate", today.toString()));
        assertTrue(ongoing.at("/totals/tasks/value").longValue() >= 1L);
        assertTrue(ongoing.at("/totals/chargedUnits/value").longValue() >= 100L);
        assertTrue(ongoing.at("/asOf").isTextual());

        // 7) Missing AI metric group -> 403
        mockMvc.perform(post(ROOT + "/snapshots")
                        .with(noAiViewer.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("filterVersion", 1,
                                "filter", Map.of("group", "AI", "fromDate", day.toString(), "toDate", day.toString())))))
                .andExpect(status().isForbidden());
    }

    @Test
    void supportMetricsWithDataZeroQueueScopeTeamFilterSlaOngoingAndReopen() throws Exception {
        UUID queueA = UUID.randomUUID();
        UUID queueB = UUID.randomUUID();
        var staffNoQueue = appStaff(List.of("SUPPORT"), List.of(), "REPORT.VIEW");
        var staffA = appStaff(List.of("SUPPORT"), List.of(queueA), "REPORT.VIEW", "SUPPORT.VIEW");
        var staffAB = appStaff(List.of("SUPPORT"), List.of(queueA, queueB), "REPORT.VIEW", "SUPPORT.VIEW");
        var master = masterAdmin();

        LocalDate day = LocalDate.of(2023, 6, 15);
        Instant t0 = day.atTime(10, 0).atZone(VN).toInstant();
        Instant beforePeriod = day.minusDays(2).atTime(10, 0).atZone(VN).toInstant();

        // Incidents created in period
        UUID incShared = insertIncident(queueA, staffAB.id(), t0);
        UUID incOnlyB = insertIncident(queueB, staffAB.id(), t0.plusSeconds(60));
        insertIncident(queueA, staffAB.id(), t0.plusSeconds(120)); // unlinked incident -> NOT counted

        // Queue A tickets:
        // t1: received in period, open, linked to incShared, unanswered channel_receipt overdue in period
        UUID t1 = insertTicket(queueA, t0, null, incShared);
        insertChannelReceipt(t1, queueA, staffA.id(), 1, t0, t0.plusSeconds(3600), null);

        // t2: received in period, resolved in period, on-time channel_receipt -> NOT overdue
        UUID t2 = insertTicket(queueA, t0.plusSeconds(10), t0.plusSeconds(1800), null);
        insertChannelReceipt(t2, queueA, staffA.id(), 1, t0.plusSeconds(10), t0.plusSeconds(3600), t0.plusSeconds(1200));

        // t3: received BEFORE period, resolved IN period, late channel_receipt (due in period, responded late) -> overdue
        UUID t3 = insertTicket(queueA, beforePeriod, t0.plusSeconds(7200), null);
        insertChannelReceipt(t3, queueA, staffA.id(), 1, beforePeriod, t0.plusSeconds(1800), t0.plusSeconds(5400));

        // t4: received in period, open, valid refund email due in period, NO human response -> overdue
        UUID t4 = insertTicket(queueA, t0.plusSeconds(20), null, null);
        insertRefundClock(t4, queueA, staffA.id(), 1, t0.plusSeconds(20), t0.plusSeconds(3600), null);

        // t5: received in period, open, valid refund email due in period, on-time human response -> NOT overdue
        UUID t5 = insertTicket(queueA, t0.plusSeconds(30), null, null);
        insertRefundClock(t5, queueA, staffA.id(), 1, t0.plusSeconds(30), t0.plusSeconds(3600), t0.plusSeconds(1800));

        // t6: received in period, open, NO SLA deadline -> NOT overdue
        insertTicket(queueA, t0.plusSeconds(40), null, null);

        // Queue B tickets:
        // t7: received in period, resolved in period, linked to incShared (deduplicated with t1 when viewing A+B)
        insertTicket(queueB, t0.plusSeconds(50), t0.plusSeconds(2400), incShared);
        // t8: received in period, open, linked to incOnlyB
        insertTicket(queueB, t0.plusSeconds(60), null, incOnlyB);

        // 1) Staff with NO queue grant -> 403
        mockMvc.perform(post(ROOT + "/snapshots")
                        .with(staffNoQueue.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("filterVersion", 1,
                                "filter", Map.of("group", "SUPPORT", "fromDate", day.toString(), "toDate", day.toString())))))
                .andExpect(status().isForbidden());

        // 2) Staff with queueA only
        var snapA = postSnapshot(staffA, Map.of("group", "SUPPORT", "fromDate", day.toString(), "toDate", day.toString()));
        assertEquals(5L, snapA.at("/totals/received/value").longValue());
        assertEquals(2L, snapA.at("/totals/resolved/value").longValue());
        assertEquals(1L, snapA.at("/totals/incidents/value").longValue());
        assertEquals(3L, snapA.at("/totals/firstResponseOverdue/value").longValue());
        assertEquals(snapA.at("/asOf").asText(), snapA.at("/watermarks/TICKET_RECEIVED/asOf").asText());
        assertEquals(snapA.at("/asOf").asText(), snapA.at("/watermarks/TICKET_RESOLVED/asOf").asText());

        // 3) Staff with queueA trying to filter teamId=queueB -> 403
        mockMvc.perform(post(ROOT + "/snapshots")
                        .with(staffA.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("filterVersion", 1,
                                "filter", Map.of("group", "SUPPORT", "fromDate", day.toString(), "toDate", day.toString(),
                                        "teamId", queueB.toString())))))
                .andExpect(status().isForbidden());

        // 4) Staff with {queueA, queueB}: union deduplicates incShared
        var snapAB = postSnapshot(staffAB, Map.of("group", "SUPPORT", "fromDate", day.toString(), "toDate", day.toString()));
        assertEquals(7L, snapAB.at("/totals/received/value").longValue());
        assertEquals(3L, snapAB.at("/totals/resolved/value").longValue());
        assertEquals(2L, snapAB.at("/totals/incidents/value").longValue());
        assertEquals(3L, snapAB.at("/totals/firstResponseOverdue/value").longValue());

        // 5) Staff with {queueA, queueB} filtering by teamId=queueB
        var snapOnlyB = postSnapshot(staffAB, Map.of(
                "group", "SUPPORT", "fromDate", day.toString(), "toDate", day.toString(), "teamId", queueB.toString()));
        assertEquals(2L, snapOnlyB.at("/totals/received/value").longValue());
        assertEquals(1L, snapOnlyB.at("/totals/resolved/value").longValue());
        assertEquals(2L, snapOnlyB.at("/totals/incidents/value").longValue());
        assertEquals("CONFIRMED_ZERO", snapOnlyB.at("/totals/firstResponseOverdue/availability").asText());
        assertEquals(0L, snapOnlyB.at("/totals/firstResponseOverdue/value").longValue());

        // 6) Super admin (MASTER) passes every scope gate (no ops_group_grant needed)
        var masterAll = postSnapshot(master, Map.of("group", "SUPPORT", "fromDate", day.toString(), "toDate", day.toString()));
        assertTrue(masterAll.at("/totals/received/value").longValue() >= 7L);
        var masterOnlyA = postSnapshot(master, Map.of(
                "group", "SUPPORT", "fromDate", day.toString(), "toDate", day.toString(), "teamId", queueA.toString()));
        assertEquals(5L, masterOnlyA.at("/totals/received/value").longValue());
        assertEquals(2L, masterOnlyA.at("/totals/resolved/value").longValue());
        assertEquals(1L, masterOnlyA.at("/totals/incidents/value").longValue());
        assertEquals(3L, masterOnlyA.at("/totals/firstResponseOverdue/value").longValue());

        // 7) Empty period -> CONFIRMED_ZERO for all 4 SUPPORT metrics
        String emptyDay = LocalDate.of(2016, 2, 10).toString();
        var empty = postSnapshot(staffA, Map.of("group", "SUPPORT", "fromDate", emptyDay, "toDate", emptyDay));
        for (String key : List.of("received", "resolved", "incidents", "firstResponseOverdue")) {
            assertEquals("CONFIRMED_ZERO", empty.at("/totals/" + key + "/availability").asText(), key);
            assertEquals(0L, empty.at("/totals/" + key + "/value").longValue(), key);
        }

        // 8) Ongoing period: ticket with future due_at (> asOf) is NOT yet overdue
        LocalDate today = LocalDate.now(VN);
        UUID ongoingQueue = UUID.randomUUID();
        var ongoingStaff = appStaff(List.of("SUPPORT"), List.of(ongoingQueue), "REPORT.VIEW");
        Instant recent = Instant.now().minusSeconds(120);
        UUID openNotYetDue = insertTicket(ongoingQueue, recent, null, null);
        insertChannelReceipt(openNotYetDue, ongoingQueue, ongoingStaff.id(), 1, recent, Instant.now().plusSeconds(3600), null);
        var ongoingSnap = postSnapshot(ongoingStaff, Map.of(
                "group", "SUPPORT", "fromDate", today.minusDays(1).toString(), "toDate", today.toString()));
        assertEquals(1L, ongoingSnap.at("/totals/received/value").longValue());
        assertEquals("CONFIRMED_ZERO", ongoingSnap.at("/totals/firstResponseOverdue/availability").asText());
        assertEquals(0L, ongoingSnap.at("/totals/firstResponseOverdue/value").longValue());

        // 9) Saved snapshot keeps exact totals after new tickets arrive; revoking queue returns 403
        insertTicket(queueA, t0.plusSeconds(100), t0.plusSeconds(200), null);
        assertEquals(snapA, getSnapshot(staffA, snapA.required("snapshotId").asText()));
        db.update("DELETE FROM identity.ops_group_grant WHERE realm='APP' AND principal_id=? AND kind='QUEUE' AND group_key=?",
                staffA.id(), queueA.toString());
        mockMvc.perform(get(ROOT + "/snapshots/" + snapA.required("snapshotId").asText()).with(staffA.auth()))
                .andExpect(status().isForbidden());
    }

    @Test
    void ticketDetailReportWorksForReceivedResolvedTeamFilterAndMaster() throws Exception {
        UUID queueA = UUID.randomUUID();
        UUID queueB = UUID.randomUUID();
        var staffAB = appStaff(List.of("SUPPORT"), List.of(queueA, queueB), "REPORT.VIEW", "SUPPORT.VIEW");
        var master = masterAdmin();

        LocalDate day = LocalDate.of(2023, 7, 20);
        Instant t0 = day.atTime(11, 0).atZone(VN).toInstant();
        insertTicket(queueA, t0, t0.plusSeconds(600), null);
        insertTicket(queueB, t0.plusSeconds(120), null, null);

        // Staff filtered by teamId=queueA -> 1 RECEIVED, 1 RESOLVED
        var recReq = Map.of("filterVersion", 1, "cell", "RECEIVED",
                "filter", Map.of("group", "SUPPORT", "fromDate", day.toString(), "toDate", day.toString(),
                        "teamId", queueA.toString()));
        var recSnap = json.readTree(mockMvc.perform(post(ROOT + "/snapshots/tickets")
                        .with(staffAB.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(recReq)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        var recPage = json.readTree(mockMvc.perform(get(ROOT + "/snapshots/" + recSnap.required("snapshotId").asText() + "/tickets")
                        .with(staffAB.auth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertEquals(1, recPage.required("total").intValue());
        assertEquals("RECEIVED", recPage.at("/items/0/metric").asText());
        assertEquals(day.toString(), recPage.at("/items/0/businessDate").asText());

        // Staff filtered by teamId=queueB -> 0 RESOLVED
        var resReq = Map.of("filterVersion", 1, "cell", "RESOLVED",
                "filter", Map.of("group", "SUPPORT", "fromDate", day.toString(), "toDate", day.toString(),
                        "teamId", queueB.toString()));
        var resSnap = json.readTree(mockMvc.perform(post(ROOT + "/snapshots/tickets")
                        .with(staffAB.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(resReq)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        var resPage = json.readTree(mockMvc.perform(get(ROOT + "/snapshots/" + resSnap.required("snapshotId").asText() + "/tickets")
                        .with(staffAB.auth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertEquals(0, resPage.required("total").intValue());

        // Master admin without teamId sees both tickets across queues
        var masterReq = Map.of("filterVersion", 1, "cell", "RECEIVED",
                "filter", Map.of("group", "SUPPORT", "fromDate", day.toString(), "toDate", day.toString()));
        var masterSnap = json.readTree(mockMvc.perform(post(ROOT + "/snapshots/tickets")
                        .with(master.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(masterReq)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        var masterPage = json.readTree(mockMvc.perform(get(ROOT + "/snapshots/" + masterSnap.required("snapshotId").asText() + "/tickets")
                        .with(master.auth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertTrue(masterPage.required("total").intValue() >= 2);
    }
}
