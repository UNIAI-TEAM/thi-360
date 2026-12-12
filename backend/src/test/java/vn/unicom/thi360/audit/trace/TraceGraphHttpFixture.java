package vn.unicom.thi360.audit.trace;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.payment.domain.Payment;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

abstract class TraceGraphHttpFixture extends AbstractIntegrationTest {
    static final String PATH = "/api/v1/admin/audit-events";
    static final String[] RIGHTS = {
        "AUDIT.VIEW",
        "ORDER.VIEW",
        "ATTEMPT.VIEW",
        "EXAM.VIEW",
        "QUESTION.VIEW",
        "GRADING.VIEW",
        "CATALOG.VIEW",
        "CLASS.VIEW"
    };
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PaymentRepository payments;
    @Autowired SessionStore sessions;
    @Autowired AuditRecorder recorder;
    @Autowired OutboxRelay outbox;
    @Autowired TransactionTemplate tx;
    final UUID viewer = id(),
            role = id(),
            order = id(),
            exam = id(),
            entitlement = id(),
            grant = id(),
            attempt = id(),
            debit = id(),
            part = id();
    final UUID principal = id(), excess = id();
    final String user = "trace-" + viewer, code = "DH-" + order.toString().substring(0, 8);
    UUID paymentEvent, excessEvent, grantEvent, attemptEvent;

    static UUID id() {
        return UUID.randomUUID();
    }

    @BeforeEach
    void graphFixture() {
        jdbc.update(
                """
INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status)
VALUES (?,?,?,?,'Trace graph',1,2)
""",
                viewer,
                user,
                user,
                user);
        jdbc.update(
                "INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",
                role,
                user,
                user,
                user);
        jdbc.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)", viewer, role);
        for (String right : RIGHTS)
            jdbc.update(
                    "INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM"
                        + " identity.permission WHERE code=?",
                    role,
                    right);
        sessions.createSession("test-sid", viewer, Realm.APP);
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, order, viewer, exam, code);
        var at = Instant.parse("2026-12-01T12:00:00Z");
        for (var pair : Map.of(1, principal, 2, excess).entrySet())
            payments.saveAndFlush(
                    new Payment(
                            pair.getValue(),
                            order,
                            pair.getKey(),
                            "PRIVATE-" + pair.getValue(),
                            "20261201120000",
                            "20261201121500",
                            1000,
                            at));
        jdbc.update(
                "UPDATE commerce.payment SET state='SUCCEEDED',is_duplicate=false WHERE id=?",
                principal);
        jdbc.update(
                "UPDATE commerce.payment SET"
                    + " state='SUCCEEDED',is_duplicate=true,excess_reason='AFTER_COUNTED' WHERE"
                    + " id=?",
                excess);
        jdbc.update(
                "INSERT INTO commerce.entitlement(id,user_id,exam_id,source,attempts_total) VALUES"
                    + " (?,?,?,'PURCHASE',2)",
                entitlement,
                viewer,
                exam);
        UUID orderLineId = jdbc.queryForObject(
                "SELECT id FROM commerce.purchase_order_line WHERE order_id = ? ORDER BY position ASC LIMIT 1",
                UUID.class,
                order);
        jdbc.update(
                """
INSERT INTO commerce.entitlement_grant(id,entitlement_id,kind,order_id,order_line_id,order_code,exam_id,attempts,
  exam_version_no,granted_at,granted_by) VALUES (?,?,'PURCHASE',?,?,?,?,2,3,now(),'SYSTEM')
""",
                grant,
                entitlement,
                order,
                orderLineId,
                code,
                exam);
        jdbc.update(
                "INSERT INTO commerce.entitlement_usage(id,grant_id,attempt_id,state) VALUES"
                    + " (?,?,?,'USED')",
                debit,
                grant,
                attempt);
        jdbc.update(
                """
INSERT INTO attempt.attempt(id,user_id,exam_id,exam_version_no,entitlement_id,grant_id,attempt_no,
  exam_name,exam_kind_code,scope,timing,navigation_mode,seed,generation_token,state)
VALUES (?,?,?,4,?,?,1,'Trace','HSA','FULL','PER_PART','SEQUENTIAL',1,?,'IN_PROGRESS')
""",
                attempt,
                viewer,
                exam,
                entitlement,
                grant,
                id());
        jdbc.update(
                """
INSERT INTO attempt.attempt_part(id,attempt_id,part_code,part_name,ord,duration_minutes,
  question_count_required,max_points,state,seed,choice_deadline_at)
VALUES (?,?,'P3','Fixture',2,60,1,1,'AWAITING_CHOICE',1,now())
""",
                part,
                attempt);
        paymentEvent = event(AuditEvent.Operation.PAYMENT_CONFIRMED, principal, id(), Map.of());
        excessEvent = event(AuditEvent.Operation.EXCESS_PAYMENT_CONFIRMED, excess, id(), Map.of());
        grantEvent =
                event(
                        AuditEvent.Operation.GRANT_CREATED,
                        grant,
                        grant,
                        Map.of("orderId", order, "sourcePaymentId", principal));
        attemptEvent = event(AuditEvent.Operation.ATTEMPT_FAULT_MARKED, attempt, id(), Map.of());
        drainOutbox();
    }

    void drainOutbox() {
        while (outbox.relayBatch(500) > 0) {
        }
    }

    @AfterEach
    void closeViewer() {
        sessions.deleteSession("test-sid");
    }

    UUID event(AuditEvent.Operation op, UUID target, UUID transition, Map<String, Object> fields) {
        tx.executeWithoutResult(
                txn -> recorder.record(op.on(target, transition).after(fields).build()));
        return jdbc.queryForObject(
                "SELECT event_id FROM audit.operation_transition WHERE target_id=? AND"
                    + " transition_key=?",
                UUID.class,
                target,
                op.name() + ":" + transition);
    }

    MockHttpServletRequestBuilder request(String path) {
        return get(path).with(asUser(viewer, user, RIGHTS));
    }

    JsonNode chain(UUID event, String dir, String kind, String... via) throws Exception {
        var req =
                request(PATH + "/" + event + "/chain")
                        .param("direction", dir)
                        .param("requestedKind", kind);
        if (via.length > 0) req.param("via", via);
        return read(req);
    }

    JsonNode read(MockHttpServletRequestBuilder req) throws Exception {
        return json.readTree(
                mockMvc.perform(req)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray());
    }

    String step(JsonNode branch) {
        var edge = branch.required("edges").get(0);
        var dest = edge.required("to");
        return dest.required("kind").asText()
                + ":"
                + edge.required("evidenceId").asText()
                + ":"
                + dest.required("id").asText();
    }

    void revoke(String right) {
        jdbc.update(
                "DELETE FROM identity.role_permission WHERE role_id=? AND permission_id IN (SELECT"
                    + " id FROM identity.permission WHERE code=?)",
                role,
                right);
    }
}
