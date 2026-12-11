package vn.unicom.thi360.identity;

import static java.time.Duration.ofHours;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.PolicyEvidence;
import vn.unicom.thi360.commerce.classassignment.application.AssignmentStartWindowSource.Window;
import vn.unicom.thi360.commerce.spi.PlatformOutageSource;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;

/**
 * End-to-end integration tests for centralized incident management, the real {@link PlatformOutageSource}
 * backed by support's SPI, and batch outage entitlement assessment.
 */
class SupportIncidentManagementIT extends SupportHttpFixture {

    private static final String INCIDENTS = "/api/v1/admin/support/incidents";
    private static final String TICKETS_ADMIN = "/api/v1/admin/support/tickets";

    @Autowired PlatformOutageSource platformOutageSource;
    @MockitoSpyBean AssignmentStartWindowSource policies;

    @Test
    void incidentLifecycleValidationsPermissionsRevisionHistoryAndMasterBypass() throws Exception {
        UUID classA = createClassRoom("INC-A-" + shortKey(), "Lớp luyện thi HSA K1");
        UUID classB = createClassRoom("INC-B-" + shortKey(), "Lớp luyện thi TSA K2");
        UUID otherQueue = UUID.randomUUID();

        newAccount();
        UUID staffId = account.getId();
        jdbc.update("UPDATE identity.user_account SET full_name=? WHERE id=?", "Nguyễn Quản Trị", staffId);
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var editor = login(true, null);

        newAccount();
        staff(QUEUE, "SUPPORT.VIEW");
        var viewer = login(true, null);

        newAccount();
        staff(otherQueue, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var otherQueueEditor = login(true, null);

        // Queue & scope options require SUPPORT.MODIFY
        read(viewer, INCIDENTS + "/queues").andExpect(status().isForbidden());
        read(viewer, INCIDENTS + "/scope-options").andExpect(status().isForbidden());

        var queues = ok(read(editor, INCIDENTS + "/queues"));
        assertThat(queues.isArray()).isTrue();
        assertThat(queues.get(0).required("queueId").asText()).isEqualTo(QUEUE.toString());
        assertThat(queues.get(0).required("defaultIntake").asBoolean()).isTrue();

        var scopeOptions = ok(mockMvc.perform(
                editor.authorize(get(INCIDENTS + "/scope-options").param("q", "HSA K1"))));
        assertThat(scopeOptions.toString()).contains(classA.toString(), "Lớp luyện thi HSA K1");

        // View-only staff cannot create
        send(viewer, null, INCIDENTS, Map.of("queueId", QUEUE, "title", "Blocked"))
                .andExpect(status().isForbidden());

        // Create incident directly from Incidents page
        UUID incidentId = UUID.fromString(
                ok(send(editor, null, INCIDENTS, Map.of(
                        "queueId", QUEUE,
                        "title", "Sự cố mất kết nối phòng thi")))
                        .required("incidentId")
                        .asText());

        String detailPath = INCIDENTS + "/" + incidentId;
        var created = ok(read(editor, detailPath));
        assertThat(created.required("incident").required("status").asText()).isEqualTo("OPEN");
        assertThat(created.required("incident").required("revision").asLong()).isEqualTo(0L);
        assertThat(created.required("incident").required("platformFaultConfirmed").asBoolean()).isFalse();
        assertThat(created.required("scopes")).isEmpty();
        assertThat(created.required("history")).hasSize(1);
        assertThat(created.required("history").get(0).required("action").asText()).isEqualTo("CREATED");
        assertThat(created.required("history").get(0).required("actorName").asText()).isEqualTo("Nguyễn Quản Trị");

        // Cannot confirm platform fault without window + scopes
        send(editor, null, detailPath + "/platform-fault", Map.of("expectedRevision", 0, "confirmed", true))
                .andExpect(status().isConflict());
        assertThat(platformOutageSource.find(incidentId, classA)).isEmpty();

        // Invalid window (lostAt > restoredAt) rejected with 400
        Instant restoredAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(600);
        Instant lostAt = restoredAt.minus(ofHours(50));
        sendPatch(editor, detailPath, Map.of(
                "expectedRevision", 0,
                "title", "Sự cố mất kết nối phòng thi",
                "lostAt", restoredAt.toString(),
                "restoredAt", lostAt.toString(),
                "scopeIds", List.of(classA)))
                .andExpect(status().isBadRequest());

        // Stale revision rejected with 409
        sendPatch(editor, detailPath, Map.of(
                "expectedRevision", 99,
                "title", "Updated",
                "lostAt", lostAt.toString(),
                "restoredAt", restoredAt.toString(),
                "scopeIds", List.of(classA)))
                .andExpect(status().isConflict());

        // Valid update sets title, window, and scopes
        var updated = ok(sendPatch(editor, detailPath, Map.of(
                "expectedRevision", 0,
                "title", "Sự cố gián đoạn phòng thi toàn hệ thống",
                "lostAt", lostAt.toString(),
                "restoredAt", restoredAt.toString(),
                "scopeIds", List.of(classA))));
        assertThat(updated.required("incident").required("revision").asLong()).isEqualTo(1L);
        assertThat(updated.required("incident").required("title").asText())
                .isEqualTo("Sự cố gián đoạn phòng thi toàn hệ thống");
        assertThat(updated.required("scopes")).hasSize(1);
        assertThat(updated.required("scopes").get(0).required("name").asText()).isEqualTo("Lớp luyện thi HSA K1");
        assertThat(updated.required("history").get(0).required("action").asText()).isEqualTo("UPDATED");
        // Still unconfirmed -> PlatformOutageSource must remain empty
        assertThat(platformOutageSource.find(incidentId, classA)).isEmpty();

        // Confirm platform fault
        var confirmed = ok(send(editor, null, detailPath + "/platform-fault", Map.of(
                "expectedRevision", 1,
                "confirmed", true,
                "note", "Xác nhận lỗi hạ tầng máy chủ thi")));
        assertThat(confirmed.required("incident").required("revision").asLong()).isEqualTo(2L);
        assertThat(confirmed.required("incident").required("platformFaultConfirmed").asBoolean()).isTrue();
        assertThat(confirmed.required("incident").required("platformFaultConfirmedByName").asText())
                .isEqualTo("Nguyễn Quản Trị");

        // Real PlatformOutageSource now returns stable Restoration for classA, empty for classB
        var restoration1 = platformOutageSource.find(incidentId, classA);
        var restoration2 = platformOutageSource.find(incidentId, classA);
        assertThat(restoration1).isPresent();
        assertThat(restoration2).isPresent();
        assertThat(restoration1.get().evidenceId()).isNotNull().isEqualTo(restoration2.get().evidenceId());
        assertThat(restoration1.get().confirmedPlatformFault()).isTrue();
        assertThat(restoration1.get().lostAt()).isEqualTo(lostAt);
        assertThat(restoration1.get().restoredAt()).isEqualTo(restoredAt);
        assertThat(platformOutageSource.find(incidentId, classB)).isEmpty();

        // Cannot strip all scopes while confirmed
        sendPatch(editor, detailPath, Map.of(
                "expectedRevision", 2,
                "title", "Sự cố gián đoạn phòng thi toàn hệ thống",
                "lostAt", lostAt.toString(),
                "restoredAt", restoredAt.toString(),
                "scopeIds", List.of()))
                .andExpect(status().isConflict());

        // Unconfirm platform fault -> PlatformOutageSource immediately returns empty
        var unconfirmed = ok(send(editor, null, detailPath + "/platform-fault", Map.of(
                "expectedRevision", 2,
                "confirmed", false)));
        assertThat(unconfirmed.required("incident").required("revision").asLong()).isEqualTo(3L);
        assertThat(unconfirmed.required("incident").required("platformFaultConfirmed").asBoolean()).isFalse();
        assertThat(platformOutageSource.find(incidentId, classA)).isEmpty();

        // Close incident -> appears in CLOSED filter, not OPEN; mutations rejected while CLOSED
        var closed = ok(send(editor, null, detailPath + "/status", Map.of(
                "expectedRevision", 3,
                "status", "CLOSED",
                "note", "Đã xử lý xong")));
        assertThat(closed.required("incident").required("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.required("incident").required("closedAt").asText()).isNotBlank();
        assertThat(closed.required("incident").required("revision").asLong()).isEqualTo(4L);

        assertThat(ok(read(editor, INCIDENTS + "?status=CLOSED")).toString()).contains(incidentId.toString());
        assertThat(ok(read(editor, INCIDENTS + "?status=OPEN")).toString()).doesNotContain(incidentId.toString());

        sendPatch(editor, detailPath, Map.of(
                "expectedRevision", 4,
                "title", "Cannot edit when closed",
                "scopeIds", List.of(classA)))
                .andExpect(status().isConflict());

        // Other queue editor gets 404; view-only gets 403 on write
        read(otherQueueEditor, detailPath).andExpect(status().isNotFound());
        send(viewer, null, detailPath + "/status", Map.of("expectedRevision", 4, "status", "OPEN"))
                .andExpect(status().isForbidden());

        // Platform admin (MASTER) bypasses queue & permission gates and can reopen + edit any incident
        MasterSession master = loginPlatformAdmin();
        var reopenedRes = mockMvc.perform(master.apply(post(detailPath + "/status"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("expectedRevision", 4, "status", "OPEN"))))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        var reopened = mapper.readTree(reopenedRes.getContentAsByteArray());
        assertThat(reopened.required("incident").required("status").asText()).isEqualTo("OPEN");
        assertThat(reopened.required("incident").required("revision").asLong()).isEqualTo(5L);
        assertThat(reopened.required("history").get(0).required("action").asText()).isEqualTo("REOPENED");
    }

    @Test
    void endToEndRealPlatformOutageSourceExtendsSingleTicketAndBatchIdempotently() throws Exception {
        UUID classId = createClassRoom("OUT-E2E-" + shortKey(), "Lớp ôn thi HSA 2026");

        // Student A
        var learnerA = login(false, ANDROID);
        UUID studentA = account.getId();
        UUID ticketA = create(learnerA, ANDROID);

        // Student B
        newAccount();
        var learnerB = login(false, IOS);
        UUID studentB = account.getId();
        UUID ticketB = create(learnerB, IOS);

        // Student C (resolved ticket -> must be skipped in batch)
        newAccount();
        var learnerC = login(false, ANDROID);
        UUID ticketC = create(learnerC, ANDROID);

        // Seed real class assignment + limited class grants for student A and B
        Instant grantedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(ofHours(100));
        Instant lostAt = grantedAt.plus(ofHours(2));
        Instant restoredAt = lostAt.plus(ofHours(50)); // >= 48h threshold, and <= now
        Instant originalDeadline = lostAt.plus(ofHours(72));
        UUID examId = UUID.randomUUID();
        UUID assignmentId = insertClassAssignment(classId, examId, "HSA-OUT-01", "Đề thi thử HSA 01");
        UUID grantA = insertClassGrant(studentA, classId, examId, assignmentId, grantedAt);
        UUID grantB = insertClassGrant(studentB, classId, examId, assignmentId, grantedAt);

        var policyEvidence = new PolicyEvidence(classId, 1, UUID.randomUUID(), grantedAt);
        doReturn(new Window.Until(originalDeadline, policyEvidence))
                .when(policies).resolve(assignmentId, classId, examId);

        // Support staff
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var operator = login(true, null);

        // Create incident and link tickets A, B, C
        UUID incidentId = UUID.fromString(
                ok(send(operator, null, INCIDENTS, Map.of(
                        "queueId", QUEUE,
                        "title", "Gián đoạn dịch vụ làm bài 50 giờ")))
                        .required("incidentId")
                        .asText());
        for (UUID t : List.of(ticketA, ticketB, ticketC)) {
            ok(send(operator, null, TICKETS_ADMIN + "/" + t + "/incident-links", Map.of(
                    "expectedVersion", 0,
                    "incidentId", incidentId,
                    "action", "LINK",
                    "reason", "Liên quan sự cố gián đoạn")));
        }
        // Assign & close ticketC so batch must skip it
        ok(send(operator, null, TICKETS_ADMIN + "/" + ticketC + "/assignments", Map.of("expectedVersion", 1)));
        ok(send(operator, null, TICKETS_ADMIN + "/" + ticketC + "/closure", Map.of(
                "expectedVersion", 2,
                "conclusion", "Đã đóng",
                "publicResponse", "Phiếu đã đóng")));

        // Before confirmation: listGrants shows unconfirmed status, and assessment returns INSUFFICIENT_EVIDENCE
        var grantsBefore = ok(read(operator, TICKETS_ADMIN + "/" + ticketA + "/outage-assessment/grants"));
        assertThat(grantsBefore.required("incidentPlatformFaultConfirmed").asBoolean()).isFalse();
        assertThat(grantsBefore.required("incidentScopeCount").asInt()).isZero();

        String assessAPath = TICKETS_ADMIN + "/" + ticketA + "/incidents/" + incidentId + "/grants/" + grantA + "/outage-assessment";
        var unconfirmedAttempt = ok(send(operator, null, assessAPath, Map.of("expectedVersion", 1)));
        assertThat(unconfirmedAttempt.at("/decision/status").asText()).isEqualTo("UNCHANGED");
        assertThat(unconfirmedAttempt.at("/decision/reason").asText()).isEqualTo("INSUFFICIENT_EVIDENCE");

        // Configure outage window + scope and confirm platform fault on the incident
        long currentRev = ok(read(operator, INCIDENTS + "/" + incidentId))
                .required("incident").required("revision").asLong();
        var configured = ok(sendPatch(operator, INCIDENTS + "/" + incidentId, Map.of(
                "expectedRevision", currentRev,
                "title", "Gián đoạn dịch vụ làm bài 50 giờ",
                "lostAt", lostAt.toString(),
                "restoredAt", restoredAt.toString(),
                "scopeIds", List.of(classId))));
        long revAfterConfig = configured.required("incident").required("revision").asLong();
        var confirmed = ok(send(operator, null, INCIDENTS + "/" + incidentId + "/platform-fault", Map.of(
                "expectedRevision", revAfterConfig,
                "confirmed", true)));
        assertThat(confirmed.required("incident").required("platformFaultConfirmed").asBoolean()).isTrue();

        // After confirmation: listGrants reflects confirmed status & window
        var grantsAfter = ok(read(operator, TICKETS_ADMIN + "/" + ticketA + "/outage-assessment/grants"));
        assertThat(grantsAfter.required("incidentPlatformFaultConfirmed").asBoolean()).isTrue();
        assertThat(grantsAfter.required("incidentScopeCount").asInt()).isEqualTo(1);
        assertThat(Instant.parse(grantsAfter.required("incidentLostAt").asText())).isEqualTo(lostAt);
        assertThat(Instant.parse(grantsAfter.required("incidentRestoredAt").asText())).isEqualTo(restoredAt);

        // Single-ticket assessment for ticketA now succeeds -> APPLIED (+50h) via REAL PlatformOutageSource!
        var appliedA = ok(send(operator, null, assessAPath, Map.of("expectedVersion", 2)));
        assertThat(appliedA.at("/decision/status").asText()).isEqualTo("APPLIED");
        assertThat(appliedA.at("/decision/reason").asText()).isEqualTo("PLATFORM_OUTAGE");
        assertThat(Instant.parse(appliedA.at("/decision/effectiveDeadline").asText()))
                .isEqualTo(originalDeadline.plus(ofHours(50)));

        // Batch assessment across all linked tickets: ticketA -> ALREADY_APPLIED, ticketB -> APPLIED, ticketC -> skipped
        long revBeforeBatch = ok(read(operator, INCIDENTS + "/" + incidentId))
                .required("incident").required("revision").asLong();
        var batch1 = ok(send(operator, null, INCIDENTS + "/" + incidentId + "/outage-assessments", Map.of(
                "expectedRevision", revBeforeBatch)));
        assertThat(batch1.required("totalLinkedTickets").asInt()).isEqualTo(3);
        assertThat(batch1.required("ticketsEvaluated").asInt()).isEqualTo(2);
        assertThat(batch1.required("ticketsSkippedResolved").asInt()).isEqualTo(1);
        assertThat(batch1.required("appliedCount").asInt()).isEqualTo(1);
        assertThat(batch1.required("alreadyAppliedCount").asInt()).isEqualTo(1);
        assertThat(batch1.required("unchangedCount").asInt()).isEqualTo(0);

        // Second batch run is idempotent: 0 newly applied, 2 alreadyApplied
        long revAfterBatch1 = batch1.required("incidentRevision").asLong();
        var batch2 = ok(send(operator, null, INCIDENTS + "/" + incidentId + "/outage-assessments", Map.of(
                "expectedRevision", revAfterBatch1)));
        assertThat(batch2.required("appliedCount").asInt()).isEqualTo(0);
        assertThat(batch2.required("alreadyAppliedCount").asInt()).isEqualTo(2);
        assertThat(batch2.required("unchangedCount").asInt()).isEqualTo(0);

        // Exactly 2 adjustment rows in commerce.outage_window_adjustment
        Integer adjustmentCount = jdbc.queryForObject(
                "SELECT count(*) FROM commerce.outage_window_adjustment WHERE incident_id = ?",
                Integer.class,
                incidentId);
        assertThat(adjustmentCount).isEqualTo(2);

        // Incident history records BATCH_ASSESSED
        var finalDetail = ok(read(operator, INCIDENTS + "/" + incidentId));
        assertThat(finalDetail.required("history").get(0).required("action").asText()).isEqualTo("BATCH_ASSESSED");
    }

    private ResultActions sendPatch(Session session, String path, Object body) throws Exception {
        var req = session.authorize(patch(path))
                .contentType(MediaType.APPLICATION_JSON)
                .header("Origin", adminOrigin)
                .content(mapper.writeValueAsBytes(body));
        return mockMvc.perform(req);
    }

    private UUID createClassRoom(String code, String name) throws Exception {
        MasterSession master = loginPlatformAdmin();
        var res = mockMvc.perform(master.apply(post("/api/v1/admin/classes"))
                        .header("Origin", adminOrigin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("code", code, "name", name))))
                .andExpect(status().isCreated())
                .andReturn().getResponse();
        JsonNode body = mapper.readTree(res.getContentAsByteArray());
        return UUID.fromString(body.required("id").asText());
    }

    private UUID insertClassAssignment(UUID classId, UUID examId, String examCode, String examName) {
        UUID assignmentId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.class_exam_assignment(
                    id, class_id, exam_id, exam_version_no, exam_code, exam_name,
                    attempts_granted, assigned_by)
                VALUES (?, ?, ?, 1, ?, ?, 2, ?)
                """, assignmentId, classId, examId, examCode, examName, UUID.randomUUID());
        return assignmentId;
    }

    private UUID insertClassGrant(
            UUID userId, UUID classId, UUID examId, UUID assignmentId, Instant grantedAt) {
        UUID entitlementId = UUID.randomUUID();
        UUID grantId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.entitlement(
                    id, user_id, exam_id, source, source_ref, attempts_total)
                VALUES (?, ?, ?, 'CLASS', ?, 2)
                """, entitlementId, userId, examId, classId);
        jdbc.update("""
                INSERT INTO commerce.entitlement_grant(
                    id, entitlement_id, kind, class_assignment_id, exam_id,
                    attempts, exam_version_no, granted_at, granted_by)
                VALUES (?, ?, 'CLASS', ?, ?, 2, 1, ?, 'IT')
                """, grantId, entitlementId, assignmentId, examId, Timestamp.from(grantedAt));
        return grantId;
    }

    private record MasterSession(Cookie accessCookie, Cookie xsrfCookie) {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder apply(
                org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req) {
            req.cookie(accessCookie, xsrfCookie);
            req.header(AuthCookieService.XSRF_HEADER, xsrfCookie.getValue());
            return req;
        }
    }

    private MasterSession loginPlatformAdmin() throws Exception {
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        return new MasterSession(
                response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE),
                response.getCookie(AuthCookieService.XSRF_COOKIE));
    }

    private static String shortKey() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }
}
