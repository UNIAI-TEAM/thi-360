package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.audit.application.AuditArchiveJob;
import vn.unicom.thi360.audit.application.AuditRecorderImpl;
import vn.unicom.thi360.audit.infrastructure.AuditPartitionManager;
import vn.unicom.thi360.audit.infrastructure.AuditProperties;
import vn.unicom.thi360.audit.infrastructure.capture.OperationTransitions;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.commerce.spi.AdminOrderVisibility;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.commerce.payment.domain.Payment;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionCatalog;
import vn.unicom.thi360.shared.security.SecurityProperties;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.outbox.OutboxPublisher;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.web.TraceIdFilter;
import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph.Origin;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource.Action;

class DirectAuditLookupArchiveIT extends AbstractIntegrationTest {
    private static final String PATH = "/api/v1/admin/audit-events";
    private static final Instant OCCURRED = Instant.parse("2017-06-01T00:00:00Z");

    @Autowired JdbcTemplate jdbc;
    @Autowired AuditPartitionManager partitions;
    @Autowired AuditProperties properties;
    @Autowired AuditRecorder recorder;
    @Autowired PlatformTransactionManager transactions;
    @Autowired SessionStore sessions;
    @Autowired PaymentRepository payments;
    @Autowired ObjectMapper json;
    @Autowired OperationTransitions transitions;
    @Autowired OutboxPublisher outbox;
    @Autowired OutboxRelay relay;
    @Autowired PermissionCatalog permissions;
    @Autowired SecurityProperties security;
    @Autowired EventWorkflowBindingReader eventBindings;
    @Autowired WorkflowEvidenceReader workflow;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean DirectAuditStore auditStore;
    @Autowired MoneyTraceFeed money;
    @Autowired AdminOrderVisibility orderVisibility;
    @Autowired OperationsAccess operationsAccess;

    @Autowired SupportCaseChanges tickets;
    private final UUID viewer = UUID.randomUUID(), role = UUID.randomUUID();
    private final String username = "trace-" + viewer;

    @BeforeEach
    void bindCurrentTestPrincipal() {
        account(viewer, "Trace viewer");
        jdbc.update("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",
                role, username, username, username);
        jdbc.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)", viewer, role);
        jdbc.update("""
                INSERT INTO identity.role_permission(role_id,permission_id)
                SELECT ?,id FROM identity.permission WHERE code IN ('AUDIT.VIEW','ORDER.VIEW','SUPPORT.VIEW')
                """, role);
        sessions.createSession("test-sid", viewer, Realm.APP);
        drainOutbox();
    }

    private void account(UUID id, String name) {
        String code = "trace-" + id;
        jdbc.update("""
                INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status)
                VALUES (?,?,?,?,?,1,2)
                """, id, code, code, code, name);
    }

    private RequestPostProcessor viewer() {
        return asUser(viewer, username, "AUDIT.VIEW", "ORDER.VIEW", "SUPPORT.VIEW");
    }

    @AfterEach
    void releaseSession() {
        sessions.deleteSession("test-sid");
    }

    @Test
    void directKeyRemainsIndependentOfCorrelationActorNameAndStorageTier() throws Exception {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> partitions.ensureQuarterPartitionFor(OCCURRED));
        UUID actor = UUID.randomUUID();
        UUID reRegistered = UUID.randomUUID();
        UUID payment = insert("PAYMENT", "TT-2401", actor, "REQ-1");
        insert("ORDER", "DH-2401", actor, "REQ-1");
        UUID otherPayment = insert("PAYMENT", "TT-2501", reRegistered, "REQ-2");
        UUID orderId = UUID.randomUUID();
        String orderCode = "DH-" + orderId.toString().substring(0, 8);
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, orderId, actor, UUID.randomUUID(), orderCode);
        UUID orderEvent = insert("ORDER", orderId.toString(), actor, "REQ-1");

        assertOnly(period().param("targetType", "PAYMENT").param("targetId", "TT-2401"), payment);
        assertOnly(period().param("orderCode", orderCode), orderEvent);
        mockMvc.perform(period().param("orderCode", orderCode).param("targetType", "PAYMENT"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
        assertOnly(period().param("targetType", "PAYMENT").param("actorId", reRegistered.toString()), otherPayment);

        var job = new AuditArchiveJob(partitions, properties, recorder, transactions,
                Clock.fixed(Instant.parse("2020-01-01T00:00:00Z"), ZoneOffset.UTC));
        assertThat(job.run().archivedPartitions()).contains("audit_event_2017q2");
        mockMvc.perform(get(PATH).with(viewer()).param("targetType", "PAYMENT").param("targetId", "TT-2401"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
        assertOnly(period().param("targetType", "PAYMENT").param("targetId", "TT-2401"), payment);
        assertOnly(period().param("correlationId", "REQ-1").param("targetType", "PAYMENT"), payment);
        assertOnly(period().param("orderCode", orderCode), orderEvent);
        mockMvc.perform(period().param("targetId", "TT-2401").param("page", "1").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(get(PATH + "/{id}", payment).with(viewer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(payment.toString()))
                .andExpect(jsonPath("$.targetId").value("TT-2401"));
    }

    @Test
    void activeDomainPermissionFiltersRowsBeforeCountAndDetailWhileLegacyEventRemainsVisible() throws Exception {
        jdbc.update("""
                DELETE FROM identity.role_permission WHERE role_id=? AND permission_id IN
                  (SELECT id FROM identity.permission WHERE code='ORDER.VIEW')
                """, role);
        UUID actor = UUID.randomUUID(), legacy = UUID.randomUUID(), payment = UUID.randomUUID();
        Instant at = Instant.now();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> partitions.ensureQuarterPartitionFor(at));
        jdbc.update("""
                INSERT INTO audit.audit_event(id,occurred_at,actor_id,actor_type,module,action,target_type,target_id,
                                              outcome,after) VALUES
                  (?,?,?,1,'identity','USER_UPDATED','USER',?,1,'{"email":"legacy@example.invalid"}'),
                  (?,?,?,1,'commerce','PAYMENT_CONFIRMED','PAYMENT',?,1,'{"email":"hidden@example.invalid"}')
                """, legacy, Timestamp.from(at), actor, viewer.toString(), payment, Timestamp.from(at), actor,
                "fixture-" + payment);
        var caller = viewer();
        mockMvc.perform(get(PATH).with(caller).param("actorId", actor.toString()).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(legacy.toString()))
                .andExpect(jsonPath("$.items[0].after.email").value("legacy@example.invalid"));
        mockMvc.perform(get(PATH + "/{id}", payment).with(caller)).andExpect(status().isNotFound());
        mockMvc.perform(get(PATH).with(asUser(viewer, username, "USER.VIEW")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(PATH + "/{id}", legacy).with(asUser(viewer, username, "USER.VIEW")))
                .andExpect(status().isForbidden());
    }

    private MockHttpServletRequestBuilder period() {
        return get(PATH).with(viewer()).param("from", OCCURRED.toString()).param("to", OCCURRED.toString());
    }

    @Test
    void firstPageOnlyTransfersVisibilityGroupsAndAuthorizedPage() throws Exception {
        UUID actor = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> partitions.ensureQuarterPartitionFor(Instant.now()));
        jdbc.update("""
                INSERT INTO audit.audit_event(id,occurred_at,actor_id,actor_type,module,action,target_type,target_id,outcome)
                SELECT gen_random_uuid(),now()-(i * interval '1 second'),?,1,
                    CASE WHEN i<=6000 THEN 'reporting' ELSE 'identity' END,
                    CASE WHEN i<=6000 THEN 'EXPORT_DONE' ELSE 'USER_UPDATED' END,
                    CASE WHEN i<=6000 THEN 'EXPORT' ELSE 'USER' END,gen_random_uuid()::text,1
                FROM generate_series(1,18000) i
                """, actor);
        var f = new DirectAuditReader.Filters(new vn.unicom.thi360.audit.spi.AuditQueryCriteria(null,null,actor,null,null,null),
                null,null,null,null,null,null,null,null);
        long baseline = new TransactionTemplate(transactions).execute(tx -> {
            try (var rows = auditStore.candidates(f,false,org.springframework.data.domain.Sort.unsorted(),null)) {
                return rows.count();
            }
        });
        assertThat(baseline).isEqualTo(18000);
        org.mockito.Mockito.clearInvocations(auditStore);
        var groups = new java.util.concurrent.atomic.AtomicInteger();
        var returned = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            var stream = (java.util.stream.Stream<DirectAuditStore.ScopeCount>)inv.callRealMethod();
            return stream.peek(r -> groups.incrementAndGet());
        }).when(auditStore).scopeCounts(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.isNull());
        org.mockito.Mockito.doAnswer(inv -> {
            var page = (java.util.List<?>) inv.callRealMethod();
            returned.addAndGet(page.size());
            return page;
        }).when(auditStore).scopedPage(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(false),
                org.mockito.ArgumentMatchers.isNull(),org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyList(),org.mockito.ArgumentMatchers.anyBoolean());
        mockMvc.perform(get(PATH).with(viewer()).param("actorId",actor.toString()).param("size","20"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(12000))
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.items[0].module").value("identity"));
        assertThat(groups.get()).isEqualTo(2);
        assertThat(returned.get()).isEqualTo(20);
        org.mockito.Mockito.verify(auditStore,org.mockito.Mockito.never()).candidates(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyBoolean(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
    }

    @Test
    void ticketVisibilityFollowsTheCurrentQueueAndExactOwnerAcrossRequests() throws Exception {
        UUID queue = UUID.randomUUID(), outside = UUID.randomUUID();
        UUID oldOwner = UUID.randomUUID(), newOwner = UUID.randomUUID(), actor = UUID.randomUUID();
        account(oldOwner, "Same display name");
        account(newOwner, "Same display name");
        jdbc.update("INSERT INTO identity.ops_group_grant(realm,principal_id,group_key,kind) VALUES ('APP',?,?,'QUEUE')",
                viewer, queue.toString());
        UUID moved = ticket(oldOwner, queue), fresh = ticket(newOwner, queue);
        UUID oldEvent = ticketEvent(moved, actor), newEvent = ticketEvent(fresh, actor);
        ticketEvent(ticket(oldOwner, outside), actor);
        ticketEvent(UUID.randomUUID(), actor); // Missing source binding.

        assertOnly(byOwner(oldOwner, actor), oldEvent);
        assertOnly(byOwner(newOwner, actor), newEvent);
        mockMvc.perform(byOwner(oldOwner, actor).param("page", "1").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(get(PATH + "/{id}", oldEvent).with(viewer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.targetId").value(moved.toString()))
                .andExpect(jsonPath("$.after").doesNotExist());
        new TransactionTemplate(transactions).executeWithoutResult(tx -> tickets.startOrTransfer(moved, 0, outside));
        mockMvc.perform(byOwner(oldOwner, actor))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0))
                .andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(get(PATH + "/{id}", oldEvent).with(viewer())).andExpect(status().isNotFound());
        assertOnly(byOwner(newOwner, actor), newEvent);
    }

    private MockHttpServletRequestBuilder byOwner(UUID owner, UUID actor) {
        return get(PATH).with(viewer()).param("relatedAccountId", owner.toString()).param("actorId", actor.toString());
    }

    private UUID ticket(UUID owner, UUID queue) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO support.ticket(id,owner_id,queue_id,request_key,fingerprint,category,channel,received_at)
                VALUES (?,?,?,?,?,'OTHER','WEB',now())
                """, id, owner, queue, id.toString(), new byte[32]);
        return id;
    }

    private UUID ticketEvent(UUID ticket, UUID actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO audit.audit_event(id,occurred_at,actor_id,actor_type,module,action,target_type,target_id,outcome)
                VALUES (?,now(),?,1,'support','TICKET_RECEIVED','TICKET',?,1)
                """, id, actor, ticket.toString());
        return id;
    }

    private void assertOnly(MockHttpServletRequestBuilder request, UUID expected) throws Exception {
        mockMvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(expected.toString()));
    }

    @Test
    void operatorCodesFromOrderDetailSelectOnlyTheirOwnPaymentBeforeAndAfterArchive() throws Exception {
        UUID order = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
        String orderCode = "DH-" + order.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, order, viewer, UUID.randomUUID(), orderCode);
        Instant occurred = Instant.parse("2016-04-11T09:00:00Z");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> partitions.ensureQuarterPartitionFor(occurred));
        for (var attempt : Map.of(1, first, 2, second).entrySet()) {
            payments.saveAndFlush(new Payment(attempt.getValue(), order, attempt.getKey(),
                    "GATEWAY-" + attempt.getValue(), "20160411090000", "20160411091500", 1000, occurred));
        }
        String orderJson = mockMvc.perform(get("/api/v1/admin/orders/{code}", orderCode).with(viewer()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var codes = new HashMap<UUID, String>();
        for (var payment : json.readTree(orderJson).path("payments")) {
            codes.put(UUID.fromString(payment.path("id").asText()), payment.path("lookupCode").asText());
        }
        assertThat(codes).containsOnlyKeys(first, second);
        assertThat(codes.get(first)).matches("TT-[0-9A-F]{16}").isNotEqualTo(codes.get(second));
        assertThat(codes.get(second)).matches("TT-[0-9A-F]{16}");
        var capture = new AuditRecorderImpl(outbox, Clock.fixed(occurred, ZoneOffset.UTC), transitions);
        UUID firstEvent = capture(capture, AuditEvent.Operation.PAYMENT_CONFIRMED, first, orderCode);
        UUID secondEvent = capture(capture, AuditEvent.Operation.EXCESS_PAYMENT_CONFIRMED, second, orderCode);
        capture(capture, AuditEvent.Operation.ORDER_PAID, order, orderCode);
        assertThat(drainOutbox()).isGreaterThanOrEqualTo(3);
        assertOnly(get(PATH).with(viewer()).param("paymentCode", codes.get(first)), firstEvent);
        assertOnly(get(PATH).with(viewer()).param("targetType", "PAYMENT").param("targetId", codes.get(second)), secondEvent);
        assertThat(new AuditArchiveJob(partitions, properties, recorder, transactions,
                Clock.fixed(Instant.parse("2019-01-01T00:00:00Z"), ZoneOffset.UTC)).run().archivedPartitions())
                .contains("audit_event_2016q2");
        mockMvc.perform(get(PATH).with(viewer()).param("paymentCode", codes.get(first)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
        for (var pair : Map.of(first, firstEvent, second, secondEvent).entrySet()) {
            assertOnly(get(PATH).with(viewer()).param("targetType", "PAYMENT").param("targetId", codes.get(pair.getKey()))
                    .param("correlationId", orderCode).param("from", occurred.toString()), pair.getValue());
        }
        mockMvc.perform(get(PATH).with(viewer()).param("targetType", "PAYMENT").param("targetId", second.toString())
                        .param("paymentCode", codes.get(first)).param("from", occurred.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
        mockMvc.perform(get(PATH).with(viewer()).param("paymentCode", "GATEWAY-" + first).param("from", occurred.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void orderDestinationRequiresTheCurrentSessionAndExactPersistedOrder() throws Exception {
        UUID order = UUID.randomUUID(), buyer = UUID.randomUUID(), absent = UUID.randomUUID(), payment = UUID.randomUUID();
        String code = "DH-" + order.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        account(buyer, "Buyer");
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, order, buyer, UUID.randomUUID(), code);
        payments.saveAndFlush(new Payment(payment, order, 1, "TRACE-" + payment,
                "20261201120000", "20261201121500", 1000, Instant.parse("2026-12-01T12:00:00Z")));
        var detail = json.readTree(mockMvc.perform(get("/api/v1/admin/orders/{code}", code).with(viewer()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var actualPayment = detail.required("payments").get(0);
        assertThat(actualPayment.required("id").asText()).isEqualTo(payment.toString());
        var operatorCode = actualPayment.required("lookupCode").asText();
        assertThat(operatorCode).matches("TT-[0-9A-F]{16}");

        var original = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new CurrentUserAuthenticationToken(new CurrentUser(viewer, username, Realm.APP,
                Access.MANAGE, permissions.encodeCodes(Set.of("ORDER.VIEW", "AUDIT.VIEW"))), "test-sid"));
        SecurityContextHolder.setContext(context);
        try {
            var session = operationsAccess.currentSession();
            assertThat(orderVisibility.visibleOrderIds(session, Set.of(order, absent))).containsExactly(order);
            assertThat(money.paymentByExactCode(operatorCode))
                    .contains(new MoneyTraceFeed.PaymentKey(payment, order, operatorCode));
            assertThat(money.orderOfPayment(payment)).contains(order);
            assertThat(money.orderById(order)).contains(new MoneyTraceFeed.OrderKey(order, code));
            assertThat(money.orderById(absent)).isEmpty();
            jdbc.update("""
                    DELETE FROM identity.role_permission WHERE role_id=? AND permission_id IN
                      (SELECT id FROM identity.permission WHERE code='ORDER.VIEW')
                    """, role);
            assertThat(orderVisibility.visibleOrderIds(session, Set.of(order))).isEmpty();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> money.orderOfPayment(payment))
                    .isInstanceOf(vn.unicom.thi360.shared.api.ForbiddenException.class);
        } finally {
            SecurityContextHolder.setContext(original);
        }
    }

    @Test
    void grantIssuanceReadsOnlyItsClaimedTransitionAndStoredPaymentAcrossArchive() {
        Instant occurred = Instant.parse("2015-02-14T08:00:00Z");
        UUID grant = UUID.randomUUID(), principal = UUID.randomUUID(), excess = UUID.randomUUID(), order = UUID.randomUUID();
        UUID wrongTransition = UUID.randomUUID(), oldGrant = UUID.randomUUID();
        var fixed = new AuditRecorderImpl(outbox, Clock.fixed(occurred, ZoneOffset.UTC), transitions);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            partitions.ensureQuarterPartitionFor(occurred);
            var issuance = AuditEvent.Operation.GRANT_CREATED;
            fixed.record(issuance.on(grant, grant).after(Map.of("sourcePaymentId", principal, "orderId", order)).build());
            fixed.record(issuance.on(grant, grant).after(Map.of("sourcePaymentId", excess, "orderId", order)).build());
            fixed.record(issuance.on(grant, wrongTransition).after(Map.of("sourcePaymentId", excess, "orderId", order)).build());
            fixed.record(issuance.on(oldGrant, oldGrant).after(Map.of("orderId", order)).build());
        });
        assertThat(drainOutbox()).isGreaterThanOrEqualTo(3);
        UUID event = issuanceEvent(grant, grant), other = issuanceEvent(grant, wrongTransition), old = issuanceEvent(oldGrant, oldGrant);
        Runnable check = () -> {
            assertThat(auditStore.recordedIssuance(event, grant, occurred))
                    .contains(new DirectAuditStore.IssuanceKeys(principal, order));
            assertThat(auditStore.recordedIssuance(other, grant, occurred)).isEmpty();
            assertThat(auditStore.recordedIssuance(old, oldGrant, occurred)).isEmpty();
            assertThat(auditStore.recordedIssuance(event, oldGrant, occurred)).isEmpty();
        };
        check.run();
        assertThat(new AuditArchiveJob(partitions, properties, recorder, transactions,
                Clock.fixed(Instant.parse("2018-01-01T00:00:00Z"), ZoneOffset.UTC)).run().archivedPartitions())
                .contains("audit_event_2015q1");
        check.run();
    }

    private UUID issuanceEvent(UUID grant, UUID transition) {
        return jdbc.queryForObject("""
                SELECT event_id FROM audit.operation_transition WHERE module='commerce' AND target_type='GRANT'
                 AND target_id=? AND transition_key=?
                """, UUID.class, grant, "GRANT_CREATED:" + transition);
    }

    private UUID capture(AuditRecorder capture, AuditEvent.Operation operation, UUID target, String correlation) {
        UUID transition = UUID.randomUUID();
        try (var ignored = MDC.putCloseable(TraceIdFilter.MDC_TRACE_ID, correlation)) {
            new TransactionTemplate(transactions).executeWithoutResult(tx ->
                    capture.record(operation.on(target, transition).build()));
        }
        return jdbc.queryForObject("""
                SELECT event_id FROM audit.operation_transition WHERE module='commerce' AND target_id=? AND transition_key=?
                """, UUID.class, target, operation.name() + ":" + transition);
    }

    @Test
    void workflowAuditUsesCurrentIncidentMembershipInBothDirectionsAndRetainsTheUnlinkedTarget() throws Exception {
        UUID queue = UUID.randomUUID(), hidden = UUID.randomUUID();
        jdbc.update("INSERT INTO identity.ops_group_grant(realm,principal_id,group_key,kind) VALUES ('APP',?,?,'QUEUE')",
                viewer, queue.toString());
        jdbc.update("""
                INSERT INTO identity.role_permission(role_id,permission_id)
                SELECT ?,id FROM identity.permission WHERE code='SUPPORT.MODIFY'
                """, role);
        UUID a = ticket(viewer, queue), b = ticket(viewer, queue);
        UUID incident = command("/incidents", Map.of("queueId", queue, "title", "Trace fixture"), "incidentId");
        UUID linkA = incidentLink(a, incident, "LINK", 0);
        UUID linkB = incidentLink(b, incident, "LINK", 0);
        UUID unlinkB = incidentLink(b, incident, "UNLINK", 1);
        assertThat(drainOutbox()).isGreaterThanOrEqualTo(4);
        UUID createEvent = workflowEvent(incident, "INCIDENT_CREATED", incident);
        UUID unlinkEvent = workflowEvent(b, "TICKET_LINKED", unlinkB);
        assertThat(unlinkEvent).isNotEqualTo(unlinkB);
        assertOnly(get(PATH).with(viewer()).param("targetType", "INCIDENT").param("targetId", incident.toString()), createEvent);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new CurrentUserAuthenticationToken(new CurrentUser(viewer, username, Realm.APP,
                Access.MANAGE, permissions.encodeCodes(Set.of("AUDIT.VIEW", "SUPPORT.VIEW"))), "test-sid"));
        var previous = SecurityContextHolder.getContext();
        try {
            SecurityContextHolder.setContext(context);
            assertThat(eventBindings.byEvent(createEvent))
                    .contains(new EventWorkflowBindingReader.Binding.IncidentCreation(incident));
            assertThat(eventBindings.byEvent(unlinkEvent))
                    .contains(new EventWorkflowBindingReader.Binding.TicketChange(b, unlinkB));
            var unlinkedAt=jdbc.queryForObject("select occurred_at from support.workflow_change where id=?",
                    java.time.OffsetDateTime.class,unlinkB).toInstant();
            assertThat(workflow.incidentAtChange(b, unlinkB)).isEqualTo(new WorkflowEvidenceReader.Read.Present<>(
                    new WorkflowEvidenceReader.IncidentLink(unlinkB, 2, Action.UNLINK, incident,unlinkedAt)));
            var reverse = (WorkflowEvidenceReader.Read.Present<WorkflowEvidenceReader.Edges>)
                    workflow.edges(Origin.INCIDENT, incident, null, 2);
            assertThat(reverse.value().visible()).extracting("changeId").containsExactly(unlinkB, linkB);
            assertThat(reverse.value().nextAfterVisibleChangeId()).isEqualTo(linkB);
            var next = (WorkflowEvidenceReader.Read.Present<WorkflowEvidenceReader.Edges>)
                    workflow.edges(Origin.INCIDENT, incident, linkB, 2);
            assertThat(next.value().visible()).extracting("changeId").containsExactly(linkA);
            var forward = (WorkflowEvidenceReader.Read.Present<WorkflowEvidenceReader.Edges>)
                    workflow.edges(Origin.TICKET, b, null, 2);
            assertThat(forward.value().visible()).extracting("changeId").containsExactly(unlinkB, linkB);
            new TransactionTemplate(transactions).executeWithoutResult(tx -> tickets.startOrTransfer(a, 1, hidden));
            assertThat(workflow.incidentAtChange(b, unlinkB)).isEqualTo(new WorkflowEvidenceReader.Read.Restricted<>());
            assertThat(workflow.edges(Origin.INCIDENT, incident, null, 1)).isEqualTo(new WorkflowEvidenceReader.Read.Restricted<>());
            assertThat(workflow.edges(Origin.TICKET, b, null, 1)).isEqualTo(new WorkflowEvidenceReader.Read.Present<>(
                    new WorkflowEvidenceReader.Edges(java.util.List.of(), true, null)));
        } finally {
            SecurityContextHolder.setContext(previous);
        }
        mockMvc.perform(get(PATH).with(viewer()).param("targetType", "INCIDENT").param("targetId", incident.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0)).andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(get(PATH + "/{id}", createEvent).with(viewer())).andExpect(status().isNotFound());
    }

    private UUID incidentLink(UUID ticket, UUID incident, String action, int version) throws Exception {
        return command("/tickets/" + ticket + "/incident-links", Map.of("incidentId", incident, "action", action,
                "reason", "Fixture", "expectedVersion", version), "transitionId");
    }

    private UUID command(String path, Map<String, ?> body, String idField) throws Exception {
        String result = mockMvc.perform(post("/api/v1/admin/support" + path)
                        .with(asUser(viewer, username, "AUDIT.VIEW", "SUPPORT.VIEW", "SUPPORT.MODIFY"))
                        .header("Origin", security.adminOrigins().getFirst()).contentType("application/json")
                        .content(json.writeValueAsBytes(body))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(result).required(idField).asText());
    }

    private UUID workflowEvent(UUID target, String action, UUID transition) {
        return jdbc.queryForObject("SELECT event_id FROM audit.operation_transition WHERE module='support' AND target_id=? AND transition_key=?",
                UUID.class, target, action + ":" + transition);
    }

    private int drainOutbox() {
        int total = 0;
        for (int batch = 0; batch < 100; batch++) {
            int processed = relay.relayBatch(500);
            total += processed;
            if (processed == 0) {
                return total;
            }
        }
        throw new AssertionError("Audit outbox still has pending events after 50,000 rows");
    }

    private UUID insert(String kind, String id, UUID actor, String correlation) {
        UUID eventId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO audit.audit_event (id, occurred_at, actor_id, actor_username, actor_type, module,
                                               action, target_type, target_id, trace_id, outcome)
                VALUES (?, ?, ?, 'same-name', 1, 'commerce', ?, ?, ?, ?, 1)
                """, eventId, Timestamp.from(OCCURRED), actor, kind.equals("ORDER") ? "ORDER_PAID" : "PAYMENT_CONFIRMED",
                kind, id, correlation);
        return eventId;
    }
}
