package vn.unicom.thi360.commerce.refund;

import vn.unicom.thi360.audit.TracePathHttp;
import org.junit.jupiter.api.extension.RegisterExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway;
import vn.unicom.thi360.commerce.payment.vnpay.VnpayTestClockConfig;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.SecurityProperties;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(VnpayTestClockConfig.class)
public class RefundReversalTraceIT extends AbstractIntegrationTest {
    @Autowired vn.unicom.thi360.shared.outbox.OutboxRelay outboxRelay;
    @Autowired vn.unicom.thi360.commerce.refund.application.PendingRefundAuditCorrections auditCorrections;
    @Autowired vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService fulfillment;
    @Autowired vn.unicom.thi360.commerce.spi.EntitlementPort entitlements;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired SecurityProperties security;
    @Autowired MutableClock clock;
    @MockitoSpyBean VnpayGateway gateway;

    @RegisterExtension final TracePathHttp trace = new TracePathHttp("AUDIT.VIEW","ORDER.VIEW","CLASS.VIEW","ATTEMPT.VIEW");
    @Test void rejectedRefundKeepsBothRecordedMovements() throws Exception {
        produce(trace,(confirm,reverse)->{});
    }
    @FunctionalInterface public interface PairReader { void read(UUID confirm,UUID reverse) throws Exception; }

    /** Keep the producer's domain rows alive while an ordinary browser reads its immutable receipts. */
    public static void withReversal(org.springframework.beans.factory.config.AutowireCapableBeanFactory factory,
            TracePathHttp caller, PairReader reader) throws Exception {
        var fixture=factory.createBean(RefundReversalTraceIT.class);
        fixture.gateway=factory.getBean(VnpayGateway.class);
        fixture.produce(caller,reader);
    }
    private void produce(TracePathHttp trace, PairReader reader) throws Exception {
        var commerce = new CommerceTestFixtures(db, json, catalog, promotions, testSecuritySupport);
        String origin = security.adminOrigins().getFirst();
        var claims = new VerifiedRefundClaimFixture(db, json, mockMvc, origin);
        var zone = ZoneId.of("Asia/Ho_Chi_Minh");
        Instant firstDay = LocalDate.now(clock.withZone(zone)).plusDays(1).atStartOfDay(zone).toInstant().minusSeconds(1);
        Instant nextDay = firstDay.plusSeconds(2);
        try {
            var buyer = commerce.createLearner(true, "vi");
            var exam = commerce.insertOnSaleProduct("HSA", 120_000, 2);
            var order = commerce.insertStubOrder(buyer, exam, OrderState.PAID, PaymentMethod.VNPAY, 120_000, null, clock.instant());
            var payment = commerce.insertStubPayment(order, 1, 120_000, PaymentState.SUCCEEDED);
            assertThat(fulfillment.fulfill(order.id())).isTrue();
            UUID entitlement = db.queryForObject("select entitlement_id from commerce.entitlement_grant where order_id=?",
                    UUID.class, order.id());
            UUID consumed = UUID.randomUUID(), reserved = UUID.randomUUID();
            entitlements.reserve(buyer.id(), entitlement, consumed);
            entitlements.confirmUse(consumed);
            entitlements.reserve(buyer.id(), entitlement, reserved);

            String base = "/api/v1/admin/orders/" + order.code() + "/payments/" + payment.id();
            clock.setAt(firstDay);
            var approver = asUser(UUID.randomUUID(), "refund-a", Permissions.ORDER_REFUND);
            UUID decision = claims.first(order.code(), payment.id(), 120_000, approver);
            var response = mockMvc.perform(post(base + "/refunds").with(approver)
                            .header(HttpHeaders.ORIGIN, origin).header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(Map.of("decisionId", decision, "amountVnd", 120_000,
                                    "kind", "API", "reason", "Verified full refund"))))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("SUCCEEDED"))
                    .andReturn().getResponse();
            UUID refund = UUID.fromString(json.readTree(response.getContentAsByteArray()).required("id").asText());
            while (outboxRelay.relayBatch() > 0) {}
            UUID originalReceipt = db.queryForObject(
                    "select event_id from audit.operation_transition where transition_key=?",
                    UUID.class, "REFUND_CONFIRMED:" + refund);
            assertThat(trace.chain(mockMvc, originalReceipt, "FORWARD", "AUDIT_EVENT", null))
                    .isEqualTo(json.readTree("{\"state\":\"MISSING_SOURCE\"}"));
            clock.setAt(nextDay);
            var second = asUser(UUID.randomUUID(), "refund-b", Permissions.ORDER_REFUND);
            doReturn(new VnpayGateway.QueryDrResult(true, "query-id", "00", "Rejected refund", payment.txnRef(), 120_000L,
                    "NCB", DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(zone).format(nextDay),
                    "90000001", "03", "09", "Refund", "", "", Map.of()))
                    .when(gateway).queryDr(any());
            for (int i = 0; i < 2; i++) {
                mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", refund).with(second).header(HttpHeaders.ORIGIN, origin))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.requiresReconciliation").value(true))
                        .andExpect(jsonPath("$.reversal.originalRefundId").value(refund.toString()));
            }
            UUID reversal = db.queryForObject("SELECT id FROM commerce.money_transition WHERE kind='REVERSAL' AND refund_id=?",
                    UUID.class, refund);
            assertThat(auditCorrections.capture(reversal).name()).isEqualTo("CAPTURED");
            while(outboxRelay.relayBatch()>0) {}
            UUID confirm=db.queryForObject("select event_id from audit.operation_transition where transition_key=?",UUID.class,"REFUND_CONFIRMED:"+refund);
            UUID reverse=db.queryForObject("select event_id from audit.operation_transition where transition_key=?",UUID.class,"REFUND_REVERSED:"+reversal);
            UUID original=db.queryForObject("select corrects_id from commerce.money_transition where id=?",UUID.class,reversal);
            UUID grant=db.queryForObject("select id from commerce.entitlement_grant where order_id=?",UUID.class,order.id());
            UUID revoked=db.queryForObject("select event_id from audit.operation_transition where target_id=? and transition_key=?",UUID.class,grant,"GRANT_REVOKED:"+refund);
            assertThat(db.queryForObject("select after->>'revokedAttempts' from audit.audit_event where id=?",
                    String.class, revoked)).isEqualTo("0");
            assertThat(db.queryForObject("select attempts_used=1 and attempts_reserved=1 and attempts_revoked=0 "
                    + "and revoked_at is not null from commerce.entitlement_grant where id=?", Boolean.class, grant)).isTrue();
            entitlements.release(reserved);
            assertThat(db.queryForObject("select attempts_used=1 and attempts_reserved=0 and attempts_revoked=1 "
                    + "from commerce.entitlement_grant where id=?", Boolean.class, grant)).isTrue();
            TracePathHttp.edge(trace.chain(mockMvc,confirm,"FORWARD","GRANT",null),grant);
            TracePathHttp.edge(trace.chain(mockMvc,revoked,"REVERSE","REFUND",null),refund);
            String movement=TracePathHttp.edge(trace.chain(mockMvc,confirm,"FORWARD","LEDGER_ENTRY",null),original);
            TracePathHttp.edge(trace.chain(mockMvc,confirm,"FORWARD","LEDGER_ENTRY",null,movement),reversal);
            String correction=TracePathHttp.edge(trace.chain(mockMvc,reverse,"REVERSE","LEDGER_ENTRY",null),reversal);
            TracePathHttp.edge(trace.chain(mockMvc,reverse,"REVERSE","LEDGER_ENTRY",null,correction),original);
            TracePathHttp.edge(trace.chain(mockMvc,reverse,"REVERSE","PAYMENT",null),payment.id());
            for (boolean backwards : new boolean[] {false, true}) {
                UUID from = backwards ? reverse : confirm;
                UUID to = backwards ? confirm : reverse;
                var link = trace.chain(mockMvc, from, backwards ? "REVERSE" : "FORWARD", "AUDIT_EVENT", null);
                TracePathHttp.edge(link, to);
                assertThat(link.required("edges")).hasSize(1);
                var edge = link.at("/edges/0");
                assertThat(edge.at("/from/kind").textValue()).isEqualTo("AUDIT_EVENT");
                assertThat(edge.at("/from/id").textValue()).isEqualTo(from.toString());
                assertThat(edge.at("/to/kind").textValue()).isEqualTo("AUDIT_EVENT");
                assertThat(edge.required("relation").textValue()).isEqualTo(backwards ? "CORRECTS" : "CORRECTED_BY");
                assertThat(edge.required("evidenceId").textValue()).isEqualTo(reverse.toString());
                var recordedAt=db.queryForObject("select occurred_at from audit.audit_event where id=?",
                        java.time.OffsetDateTime.class,reverse).toInstant();
                assertThat(Instant.parse(edge.required("evidenceOccurredAt").textValue())).isEqualTo(recordedAt);
            }
            assertThat(trace.chain(mockMvc, revoked, "REVERSE", "AUDIT_EVENT", null))
                    .isEqualTo(json.readTree("{\"state\":\"NOT_APPLICABLE\"}"));
            reader.read(confirm,reverse);

        } finally {
            clock.reset();
            claims.cleanup();
            commerce.cleanup();
        }
    }

}
