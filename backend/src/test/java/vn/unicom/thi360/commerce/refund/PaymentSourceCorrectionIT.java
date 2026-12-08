package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
class PaymentSourceCorrectionIT extends AbstractIntegrationTest {
    @Autowired vn.unicom.thi360.commerce.spi.CashMovementDisplaySource displaySource;
    @Autowired vn.unicom.thi360.shared.outbox.OutboxRelay outboxRelay;
    @Autowired vn.unicom.thi360.commerce.refund.application.PendingRefundAuditCorrections auditCorrections;
    @Autowired vn.unicom.thi360.commerce.spi.RefundCreditSource creditSource;
    @Autowired org.springframework.transaction.PlatformTransactionManager txManager;
    @Autowired vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository retryOrders;
    @MockitoSpyBean vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService fulfillment;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired SecurityProperties security;
    @Autowired MutableClock clock;
    @MockitoSpyBean VnpayGateway gateway;

    private record Step(UUID id, String kind, long vnd, Instant at, UUID corrects) {}

    @Test
    void laterRejectionKeepsTheOriginalDayAndAmountAndClosesThePaymentToFurtherSettlement() throws Exception {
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
            String base = "/api/v1/admin/orders/" + order.code() + "/payments/" + payment.id();
            clock.setAt(firstDay);
            var approver = asUser(UUID.randomUUID(), "refund-a", Permissions.ORDER_REFUND);
            UUID decision = claims.first(order.code(), payment.id(), 50_000, approver);
            var response = mockMvc.perform(post(base + "/refunds").with(approver)
                            .header(HttpHeaders.ORIGIN, origin).header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(Map.of("decisionId", decision, "amountVnd", 50_000,
                                    "kind", "API", "reason", "Verified partial refund"))))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("SUCCEEDED"))
                    .andReturn().getResponse();
            UUID refund = UUID.fromString(json.readTree(response.getContentAsByteArray()).required("id").asText());
            var original = steps(refund).getFirst();
            var firstBinding = displaySource.forTransitions(java.util.Set.of(original.id())).get(original.id());
            assertThat(firstBinding.refundLookupCode()).matches("RF-[0-9A-F]{16}");
            assertThat(firstBinding.paymentLookupCode()).isEqualTo(db.queryForObject(
                    "SELECT code FROM commerce.payment_lookup_code WHERE payment_id=?", String.class, payment.id()));
            assertThat(firstBinding.refundId()).isEqualTo(refund);
            var tx = new org.springframework.transaction.support.TransactionTemplate(txManager);
            var facts = tx.execute(s -> creditSource.lockForCredit(order.id(),payment.id(),decision,refund).orElseThrow());
            assertThat(facts.recordedAt()).isEqualTo(original.at());
            assertThat(facts.approvedAt()).isEqualTo(db.queryForObject(
                    "SELECT approved_at FROM commerce.refund_decision WHERE id=?",java.sql.Timestamp.class,decision).toInstant());
            assertThat(facts.approvalRevision()).isEqualTo(1L);
            assertThat(facts.refundId()).isEqualTo(refund);
            assertThat(facts.amountVnd()).isEqualTo(50_000);
            assertThat(facts.maskedOriginalMethodRef()).isNull();
            assertThat(facts.requiresReconciliation()).isFalse();
            assertThat(tx.execute(s -> creditSource.lockForCredit(order.id(),payment.id(),UUID.randomUUID(),refund).isEmpty()).booleanValue()).isTrue();
            assertThat(original).isEqualTo(new Step(original.id(), "REFUND", 50_000, firstDay, null));
            clock.setAt(nextDay);
            var second = asUser(UUID.randomUUID(), "refund-b", Permissions.ORDER_REFUND);
            doReturn(new VnpayGateway.QueryDrResult(true, "query-id", "00", "Rejected refund", payment.txnRef(), 50_000L,
                    "NCB", DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(zone).format(nextDay),
                    "90000001", "03", "09", "Refund", "", "", Map.of()))
                    .when(gateway).queryDr(any());
            for (int i = 0; i < 2; i++) {
                mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", refund).with(second).header(HttpHeaders.ORIGIN, origin))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.requiresReconciliation").value(true))
                        .andExpect(jsonPath("$.reversal.originalRefundId").value(refund.toString()));
            }
            var corrected = steps(refund);
            var reversedFacts = tx.execute(s -> creditSource.lockForCredit(order.id(),payment.id(),decision,refund).orElseThrow());
            assertThat(reversedFacts.recordedAt()).isEqualTo(facts.recordedAt());
            assertThat(reversedFacts.approvedAt()).isEqualTo(facts.approvedAt());
            assertThat(reversedFacts.approvalRevision()).isEqualTo(facts.approvalRevision());
            assertThat(reversedFacts.reversalTransitionId()).isEqualTo(corrected.getLast().id());
            assertThat(reversedFacts.requiresReconciliation()).isTrue();
            assertThat(corrected).hasSize(2);
            assertThat(corrected.getFirst()).isEqualTo(original);
            assertThat(corrected.getLast()).isEqualTo(new Step(corrected.getLast().id(), "REVERSAL", 50_000, nextDay, original.id()));
            UUID collectionId = db.queryForObject("SELECT id FROM commerce.money_transition WHERE payment_id=? AND kind='COLLECTION'",
                    UUID.class, payment.id());
            UUID reversalId = corrected.getLast().id();
            var labels = displaySource.forTransitions(java.util.Set.of(original.id(), reversalId, collectionId, UUID.randomUUID()));
            assertThat(labels).containsOnlyKeys(original.id(), reversalId, collectionId);
            assertThat(labels.get(original.id())).isEqualTo(firstBinding);
            assertThat(labels.get(reversalId)).isEqualTo(new vn.unicom.thi360.commerce.spi.CashMovementDisplaySource.Binding(
                    reversalId, order.id(), payment.id(), refund, firstBinding.paymentLookupCode(), firstBinding.refundLookupCode()));
            assertThat(labels.get(collectionId).paymentLookupCode()).isEqualTo(firstBinding.paymentLookupCode());
            assertThat(labels.get(collectionId).refundLookupCode()).isNull();
            mockMvc.perform(get(base + "/refund-decisions").with(asUser(UUID.randomUUID(), "viewer", Permissions.ORDER_VIEW)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.availableAmountVnd").value(0))
                    .andExpect(jsonPath("$.heldAmountVnd").value(0)).andExpect(jsonPath("$.requiresReconciliation").value(true));
            UUID reversal = db.queryForObject("SELECT id FROM commerce.money_transition WHERE kind='REVERSAL' AND refund_id=?",
                    UUID.class, refund);
            assertThat(auditCorrections.capture(reversal).name()).isEqualTo("CAPTURED");
            assertThat(auditCorrections.capture(reversal).name()).isEqualTo("NOT_PENDING");
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM audit.operation_transition a JOIN audit.operation_transition b
                      ON a.corrects_event_id=b.event_id AND a.target_id=b.target_id
                    WHERE a.transition_key=? AND b.transition_key=? AND a.target_id=?
                    """, Integer.class, "REFUND_REVERSED:"+reversal, "REFUND_CONFIRMED:"+refund, refund)).isOne();
            while (outboxRelay.relayBatch() > 0) { /* deliver committed test events */ }
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM audit.operation_transition t JOIN audit.audit_event e ON e.id=t.event_id
                    JOIN shared.outbox_event o ON o.topic='audit' AND o.payload->>'id'=t.event_id::text
                        AND o.processed_at IS NOT NULL AND o.payload->'after'=e.after
                    WHERE t.target_id=? AND t.transition_key=? AND e.after->>'originalMoneyTransitionId'=?
                      AND e.after->>'sourceOccurredAt'=?
                    """, Integer.class, refund, "REFUND_REVERSED:"+reversal, original.id().toString(),
                    corrected.getLast().at().toString())).isOne();
            String receipt = "TEST-SETTLED-" + UUID.randomUUID();
            claims.settlement(decision, receipt, 50_000L);
            mockMvc.perform(post(base + "/refunds").with(second).header(HttpHeaders.ORIGIN, origin)
                    .header("Idempotency-Key", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("decisionId",decision,"kind","MANUAL","amountVnd",50_000,
                            "reason","Second operator checks the settled refund","confirmManualSettlement",true,"externalRef",receipt))))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REFUND_RECONCILIATION_REQUIRED"));
            // Make this paid order eligible for this worker scan at the test's advanced clock.
            db.update("UPDATE commerce.purchase_order SET paid_at=? WHERE id=?",java.sql.Timestamp.from(nextDay),order.id());
            new vn.unicom.thi360.commerce.fulfillment.application.FulfillmentRetryWorker(retryOrders, fulfillment, clock).retryPendingFulfillments();
            verify(fulfillment,org.mockito.Mockito.atLeastOnce()).fulfill(order.id());
            assertThat(db.queryForObject("SELECT count(*) FROM commerce.entitlement_grant WHERE order_id=?",Integer.class,order.id())).isZero();
            assertThat(db.queryForObject("SELECT count(*) FROM commerce.refund WHERE payment_id=?",Integer.class,payment.id())).isOne();
            assertThat(steps(refund)).isEqualTo(corrected);
            verify(gateway, times(1)).refund(any());
            verify(gateway, times(1)).queryDr(any());
        } finally {
            clock.reset();
            claims.cleanup();
            commerce.cleanup();
        }
    }

    private java.util.List<Step> steps(UUID refund) {
        return db.query("""
                SELECT id,kind,amount_vnd,occurred_at,corrects_id FROM commerce.money_transition
                WHERE refund_id=? ORDER BY source_seq
                """, (rs, i) -> new Step(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3),
                        rs.getTimestamp(4).toInstant(), rs.getObject(5, UUID.class)), refund);
    }
}
