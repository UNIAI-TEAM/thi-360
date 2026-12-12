package vn.unicom.thi360.commerce.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.commerce.refund.VerifiedRefundClaimFixture;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.BundleExamSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.VoucherSnapshot;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.security.SecurityProperties;

/**
 * Kiểm thử chi tiết đơn hàng quản trị {@code GET /api/v1/admin/orders/{code}} (TM 9.2, AC-5).
 */
class AdminOrderDetailIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private FulfillmentService fulfillmentService;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private SecurityProperties securityProperties;
    @Autowired private PlatformTransactionManager transactionManager;

    private CommerceTestFixtures fixtures;
    private VerifiedRefundClaimFixture claims;
    private final List<UUID> createdBundleIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        claims = new VerifiedRefundClaimFixture(jdbc, mapper, mockMvc, securityProperties.adminOrigins().getFirst());
        fixtures = new CommerceTestFixtures(jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport);
    }

    @AfterEach
    void tearDown() {
        claims.cleanup();
        fixtures.cleanup();
        for (UUID bundleId : createdBundleIds) {
            jdbc.update("DELETE FROM commerce.bundle WHERE id = ?", bundleId);
        }
        createdBundleIds.clear();
    }

    @Test
    void showsOnlyTheSelectedOrdersAttemptCodesToOrderView() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var exam = fixtures.insertOnSaleProduct("HSA", 200_000L, 2);
        var order = fixtures.insertStubOrder(buyer, exam, OrderState.PAID, PaymentMethod.VNPAY, 200_000L, null, Instant.now());
        var other = fixtures.insertStubOrder(buyer, exam, OrderState.PAID, PaymentMethod.VNPAY, 200_000L, null, Instant.now());
        var first = fixtures.insertStubPayment(order, 1, 200_000L, PaymentState.FAILED);
        var second = fixtures.insertStubPayment(order, 2, 200_000L, PaymentState.SUCCEEDED);
        var unrelated = fixtures.insertStubPayment(other, 1, 200_000L, PaymentState.CREATED);
        String sql = "SELECT code FROM commerce.payment_lookup_code WHERE payment_id=?";
        String firstCode = jdbc.queryForObject(sql, String.class, first.id());
        String secondCode = jdbc.queryForObject(sql, String.class, second.id());
        String otherCode = jdbc.queryForObject(sql, String.class, unrelated.id());
        assertThat(firstCode).matches("TT-[0-9A-F]{16}").isNotEqualTo(secondCode);
        var url = "/api/v1/admin/orders/" + order.code();
        String detail = mockMvc.perform(get(url).with(asUser(UUID.randomUUID(), "viewer", Permissions.ORDER_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payments.length()").value(2))
                .andExpect(jsonPath("$.payments[0].id").value(first.id().toString()))
                .andExpect(jsonPath("$.payments[0].lookupCode").value(firstCode))
                .andExpect(jsonPath("$.payments[1].id").value(second.id().toString()))
                .andExpect(jsonPath("$.payments[1].lookupCode").value(secondCode))
                .andReturn().getResponse().getContentAsString();
        assertThat(detail).doesNotContain(otherCode);
        String denied = mockMvc.perform(get(url).with(asUser(UUID.randomUUID(), "support", Permissions.SUPPORT_MODIFY)))
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();
        assertThat(denied).doesNotContain(firstCode, secondCode, otherCode);
    }

    @Test
    void returnsCompleteSnapshotPaymentsRefundsGrantsHistoryAndAuditEventsAnd404OnUnknownCode() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var exam = fixtures.insertOnSaleProduct("HSA", 200_000L, 3);
        var order = fixtures.insertStubOrder(
                buyer, exam, OrderState.PAID, PaymentMethod.VNPAY, 200_000L, null, Instant.now());
        var p1 = fixtures.insertStubPayment(order, 1, 200_000L, PaymentState.FAILED);
        var p2 = fixtures.insertStubPayment(order, 2, 200_000L, PaymentState.SUCCEEDED);
        jdbc.update("""
                UPDATE commerce.payment
                SET vnp_transaction_no = '90088002', bank_code = 'NCB', card_type = 'ATM',
                    pay_date = '20261121100500', response_code = '00', transaction_status = '00'
                WHERE id = ?
                """, p2.id());

        assertThat(fulfillmentService.fulfill(order.id())).isTrue();

        // Tạo 1 lần hoàn một phần 60_000 VND (SUCCEEDED) và 1 lần hoàn đang PROCESSING 40_000 VND trên p2.
        UUID adminId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/admin/orders/" + order.code() + "/payments/" + p2.id() + "/refunds")
                        .with(asUser(adminId, "ops-admin", Permissions.ORDER_REFUND))
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .header("Idempotency-Key", "dtl-ref-1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "amountVnd", 60_000L,
                                "kind", "API",
                                "reason", "Hoan mot phan chi tiet",
                                "decisionId", claims.first(order.code(), p2.id(), 60_000L, asUser(adminId, "ops-admin", Permissions.ORDER_REFUND))))))
                .andExpect(status().isCreated());

        jdbc.update("""
                INSERT INTO commerce.refund
                    (id, vnp_request_id, idempotency_key, payment_id, order_id, amount_vnd, kind, state,
                     reason, requested_by, requested_by_id, requested_at,
                     created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, 40000, 'API', 'PROCESSING', 'Dang cho 94', 'ops-admin', ?,
                        now(), now(), now(), 0)
                """,
                UUID.randomUUID(),
                UUID.randomUUID().toString().replace("-", ""),
                "dtl-ref-proc-" + UUID.randomUUID(),
                p2.id(),
                order.id(),
                adminId);

        while (outboxRelay.relayBatch() > 0) {
            // Đẩy sự kiện ENTITLEMENT_GRANTED vào audit.audit_event.
        }

        String url = "/api/v1/admin/orders/" + order.code().toLowerCase();
        mockMvc.perform(get(url).with(asUser(UUID.randomUUID(), "order-viewer", Permissions.ORDER_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(order.id().toString()))
                .andExpect(jsonPath("$.orderHistory.length()").value(1))
                .andExpect(jsonPath("$.auditEvents").isArray())
                .andExpect(jsonPath("$.auditEvents.length()").value(0));
        mockMvc.perform(get(url).with(asUser(UUID.randomUUID(), "auditor", Permissions.AUDIT_VIEW)))
                .andExpect(status().isForbidden());
        String raw = mockMvc.perform(get(url)
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW, Permissions.AUDIT_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(order.id().toString()))
                .andExpect(jsonPath("$.code").value(order.code()))
                .andExpect(jsonPath("$.buyer.userId").value(buyer.id().toString()))
                .andExpect(jsonPath("$.buyer.username").value(buyer.username()))
                .andExpect(jsonPath("$.buyer.fullName").value(buyer.fullName()))
                .andExpect(jsonPath("$.productType").value("EXAM"))
                .andExpect(jsonPath("$.examId").value(exam.examId().toString()))
                .andExpect(jsonPath("$.productCode").value(exam.code()))
                .andExpect(jsonPath("$.productName").value(exam.name()))
                .andExpect(jsonPath("$.listPriceVnd").value(200_000L))
                .andExpect(jsonPath("$.amountDueVnd").value(200_000L))
                .andExpect(jsonPath("$.attemptsGranted").value(3))
                .andExpect(jsonPath("$.paymentMethod").value("VNPAY"))
                .andExpect(jsonPath("$.state").value("FULFILLED"))
                .andExpect(jsonPath("$.paymentStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.refundStatus").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.payments.length()").value(2))
                .andExpect(jsonPath("$.payments[0].id").value(p1.id().toString()))
                .andExpect(jsonPath("$.payments[0].attemptSeq").value(1))
                .andExpect(jsonPath("$.payments[0].refundableAmountVnd").value(0L))
                .andExpect(jsonPath("$.payments[1].id").value(p2.id().toString()))
                .andExpect(jsonPath("$.payments[1].attemptSeq").value(2))
                .andExpect(jsonPath("$.payments[1].vnpTransactionNo").value("90088002"))
                .andExpect(jsonPath("$.payments[1].refundedAmountVnd").value(60_000L))
                .andExpect(jsonPath("$.payments[1].inProgressRefundAmountVnd").value(40_000L))
                .andExpect(jsonPath("$.payments[1].refundableAmountVnd").value(100_000L))
                .andExpect(jsonPath("$.payments[1].refunds.length()").value(2))
                .andExpect(jsonPath("$.grants.length()").value(1))
                .andExpect(jsonPath("$.grants[0].attempts").value(3))
                .andExpect(jsonPath("$.grants[0].attemptsLeft").value(3))
                .andExpect(jsonPath("$.grants[0].grantedBy").value("SYSTEM"))
                .andExpect(jsonPath("$.orderHistory.length()").value(1))
                .andExpect(jsonPath("$.orderHistory[0].toState").value("FULFILLED"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode root = mapper.readTree(raw);
        JsonNode auditEvents = root.path("auditEvents");
        List<String> actions = new ArrayList<>();
        Instant prevAt = Instant.MIN;
        for (JsonNode ev : auditEvents) {
            actions.add(ev.path("action").asText());
            Instant occurredAt = Instant.parse(ev.path("occurredAt").asText());
            assertThat(occurredAt).isAfterOrEqualTo(prevAt);
            prevAt = occurredAt;
        }
        assertThat(actions).containsExactly("ENTITLEMENT_GRANTED", "REFUND_REQUESTED", "REFUND_SUCCEEDED", "REFUND_CONFIRMED");

        // Mã đơn không tồn tại -> 404 ORDER_NOT_FOUND.
        mockMvc.perform(get("/api/v1/admin/orders/DHUNKNOWN999999")
                        .with(asUser(adminId, "viewer", Permissions.ORDER_VIEW)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
    }

    @Test
    void linesView() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var bundleExam1 = fixtures.insertOnSaleProduct("HSA", 150_000L, 1);
        var bundleExam2 = fixtures.insertOnSaleProduct("HSA", 150_000L, 1);
        var autoPromo = fixtures.createAutoPromotion(
                "Auto Deal 20k", DiscountType.AMOUNT, 20_000L, null,
                Instant.now().minusSeconds(600), Instant.now().plusSeconds(3600), null, PromotionScope.ALL);
        var voucher = fixtures.createVoucher(
                "V30K", DiscountType.AMOUNT, 30_000L, null, 10, 2, true,
                PromotionScope.ALL, PromotionAudienceType.ALL);

        UUID bundleId = UUID.randomUUID();
        String bundleCode = "BND" + CommerceTestFixtures.shortToken();
        UUID examKindItemId = catalogLookup.findActiveItem("EXAM", "HSA").orElseThrow().id();
        jdbc.update("""
                INSERT INTO commerce.bundle(id, code, code_normalized, name, exam_kind_item_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, now(), now())
                """, bundleId, bundleCode, bundleCode.toLowerCase(), "Bundle B", examKindItemId);
        createdBundleIds.add(bundleId);

        var lineA = new OrderLineSnapshot(
                vn.unicom.thi360.commerce.order.domain.ProductType.EXAM,
                examA.examId(), examA.versionNo(), null, null,
                examA.code(), examA.name(), List.of("OPT-A"),
                Map.of("aiExplanation", true), 2, 2,
                List.of(
                        new OrderUnitSnapshot(100_000L, autoPromo.getId(), 20_000L, 5_218L),
                        new OrderUnitSnapshot(100_000L, autoPromo.getId(), 20_000L, 5_217L)),
                List.of());
        var lineB = OrderLineSnapshot.bundle(
                bundleId, 1, bundleCode, "Bundle B", 1, 1,
                List.of(new OrderUnitSnapshot(300_000L, null, 0L, 19_565L)),
                List.of(BundleExamSnapshot.from(bundleExam1), BundleExamSnapshot.from(bundleExam2)),
                Map.of("aiExplanation", false));

        Instant paidAt = Instant.now();
        var order = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, paidAt,
                List.of(lineA, lineB), new VoucherSnapshot(voucher.getId(), voucher.getCode(), 30_000L));
        var payment = fixtures.insertStubPayment(order, 1, 430_000L, PaymentState.SUCCEEDED);
        assertThat(fulfillmentService.fulfill(order.id())).isTrue();

        List<UUID> lineIds = fixtures.lineIdsOf(order.id());
        UUID lineAId = lineIds.get(0);
        UUID lineBId = lineIds.get(1);

        // 1 attempt used on line A (4 - 1 = 3 free -> revocable 1 unit)
        jdbc.update("""
                UPDATE commerce.entitlement_grant
                SET attempts_used = 1
                WHERE order_line_id = ? AND exam_id = ?
                """, lineAId, examA.examId());

        // Insert a WAITING_MANUAL line return holding ordinal 2 of line A (atomic tx for deferred trigger)
        UUID returnId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO commerce.order_line_return
                        (id, order_id, line_id, units, amount_vnd, state, reason, created_by, idempotency_key)
                    VALUES (?, ?, ?, 1, 74783, 'WAITING_MANUAL', 'Khach doi y', ?, ?)
                    """, returnId, order.id(), lineAId, actorId, "lr-it-" + returnId);
            jdbc.update("""
                    INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal)
                    VALUES (?, ?, 2)
                    """, returnId, lineAId);
        });

        // Insert a succeeded refund + 10_000 allocation on line B unit 1 to verify balanceVnd
        UUID refundId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.refund
                    (id, vnp_request_id, idempotency_key, payment_id, order_id, amount_vnd, kind, state,
                     reason, requested_by, requested_by_id, requested_at, finished_at, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, 10000, 'API', 'SUCCEEDED', 'Loi he thong', 'ops', ?, now(), now(), now(), now(), 0)
                """,
                refundId, UUID.randomUUID().toString().replace("-", ""),
                "alloc-ref-" + refundId, payment.id(), order.id(), actorId);
        UUID unitB1Id = jdbc.queryForObject(
                "SELECT id FROM commerce.purchase_order_unit WHERE line_id = ? AND ordinal = 1",
                UUID.class, lineBId);
        jdbc.update("""
                INSERT INTO commerce.unit_refund_allocation (id, unit_id, refund_id, amount_vnd)
                VALUES (?, ?, ?, 10000)
                """, UUID.randomUUID(), unitB1Id, refundId);

        String url = "/api/v1/admin/orders/" + order.code();
        mockMvc.perform(get(url).with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productName").value(examA.name() + " +1"))
                .andExpect(jsonPath("$.listPriceVnd").value(500_000L))
                .andExpect(jsonPath("$.promotionDiscountVnd").value(40_000L))
                .andExpect(jsonPath("$.voucherDiscountVnd").value(30_000L))
                .andExpect(jsonPath("$.amountDueVnd").value(430_000L))
                .andExpect(jsonPath("$.benefits.aiExplanation").value(false))
                .andExpect(jsonPath("$.benefits.note").value("Quyền lợi khác nhau theo sản phẩm, xem chi tiết trên web"))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].id").value(lineAId.toString()))
                .andExpect(jsonPath("$.lines[0].productCode").value(examA.code()))
                .andExpect(jsonPath("$.lines[0].quantity").value(2))
                .andExpect(jsonPath("$.lines[0].returnedUnits").value(1))
                .andExpect(jsonPath("$.lines[0].lineTotalVnd").value(149_565L))
                .andExpect(jsonPath("$.lines[0].maxReturnableUnits").value(1))
                .andExpect(jsonPath("$.lines[0].unitGroups.length()").value(2))
                .andExpect(jsonPath("$.lines[0].units.length()").value(2))
                .andExpect(jsonPath("$.lines[0].units[0].promotionName").value("Auto Deal 20k"))
                .andExpect(jsonPath("$.lines[0].units[0].balanceVnd").value(74_782L))
                .andExpect(jsonPath("$.lines[0].units[0].returnState").isEmpty())
                .andExpect(jsonPath("$.lines[0].units[1].returnState").value("WAITING_MANUAL"))
                .andExpect(jsonPath("$.lines[0].returns.length()").value(1))
                .andExpect(jsonPath("$.lines[0].returns[0].id").value(returnId.toString()))
                .andExpect(jsonPath("$.lines[0].returns[0].ordinals[0]").value(2))
                .andExpect(jsonPath("$.lines[0].returns[0].state").value("WAITING_MANUAL"))
                .andExpect(jsonPath("$.lines[1].id").value(lineBId.toString()))
                .andExpect(jsonPath("$.lines[1].productType").value("BUNDLE"))
                .andExpect(jsonPath("$.lines[1].items.length()").value(2))
                .andExpect(jsonPath("$.lines[1].returnedUnits").value(0))
                .andExpect(jsonPath("$.lines[1].units[0].balanceVnd").value(270_435L))
                .andExpect(jsonPath("$.lines[1].maxReturnableUnits").value(1));

        // ĐT 41: free attempts = 4 - 1 - 2 = 1 < attemptsPerUnit (2) -> maxReturnableUnits = 0
        jdbc.update("""
                UPDATE commerce.entitlement_grant
                SET attempts_reserved = 2
                WHERE order_line_id = ? AND exam_id = ?
                """, lineAId, examA.examId());
        mockMvc.perform(get(url).with(asUser(UUID.randomUUID(), "viewer", Permissions.ORDER_VIEW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].maxReturnableUnits").value(0));
    }

    @Test
    void lineReturnCreatedAppearsInOrderDetailAuditEvents() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var line = OrderLineSnapshot.exam(exam, 2, 2, null, 0L, 0L, List.of(), Map.of());
        var order = fixtures.insertCartOrder(buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(), List.of(line));
        var payment = fixtures.insertStubPayment(order, 1, 200_000L, PaymentState.SUCCEEDED);
        jdbc.update("""
                UPDATE commerce.payment
                SET vnp_transaction_no = '90088101', bank_code = 'NCB', card_type = 'ATM',
                    pay_date = '20261121101500', response_code = '00', transaction_status = '00'
                WHERE id = ?
                """, payment.id());
        assertThat(fulfillmentService.fulfill(order.id())).isTrue();

        UUID lineId = fixtures.lineIdsOf(order.id()).getFirst();
        UUID adminId = UUID.randomUUID();
        var admin = asUser(adminId, "ops-admin", Permissions.ORDER_VIEW, Permissions.ORDER_REFUND, Permissions.AUDIT_VIEW);

        String createdRaw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns", order.code(), lineId)
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, securityProperties.adminOrigins().getFirst())
                        .header("Idempotency-Key", "dtl-lr-audit-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra 1 don vi kiem audit"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andReturn().getResponse().getContentAsString();
        String returnId = mapper.readTree(createdRaw).path("id").asText();

        while (outboxRelay.relayBatch() > 0) {
        }

        String detailRaw = mockMvc.perform(get("/api/v1/admin/orders/{code}", order.code()).with(admin))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode auditEvents = mapper.readTree(detailRaw).path("auditEvents");
        boolean foundLineReturnCreated = false;
        for (JsonNode ev : auditEvents) {
            if ("LINE_RETURN_CREATED".equals(ev.path("action").asText())
                    && "LINE_RETURN".equals(ev.path("targetType").asText())
                    && returnId.equals(ev.path("targetId").asText())) {
                foundLineReturnCreated = true;
                break;
            }
        }
        assertThat(foundLineReturnCreated).isTrue();
    }

    @Test
    void maxReturnableUnitsMatchesReturnQuoteEvenWhenReconciliationRequired() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var line = OrderLineSnapshot.exam(exam, 2, 2, null, 0L, 0L, List.of(), Map.of());
        var order = fixtures.insertCartOrder(buyer, OrderState.PAID, PaymentMethod.VNPAY, Instant.now(), List.of(line));
        var payment = fixtures.insertStubPayment(order, 1, 200_000L, PaymentState.SUCCEEDED);
        jdbc.update("""
                UPDATE commerce.payment
                SET vnp_transaction_no = '90088102', bank_code = 'NCB', card_type = 'ATM',
                    pay_date = '20261121102000', response_code = '00', transaction_status = '00'
                WHERE id = ?
                """, payment.id());
        assertThat(fulfillmentService.fulfill(order.id())).isTrue();

        UUID lineId = fixtures.lineIdsOf(order.id()).getFirst();
        var viewer = asUser(UUID.randomUUID(), "order-viewer", Permissions.ORDER_VIEW);

        UUID refundId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.refund
                    (id, vnp_request_id, idempotency_key, payment_id, order_id, amount_vnd, kind, state,
                     reason, requested_by, requested_by_id, requested_at, finished_at, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, 10000, 'API', 'FAILED', 'Reversal reconciliation', 'ops', ?, now(), now(), now(), now(), 0)
                """,
                refundId, UUID.randomUUID().toString().replace("-", ""),
                "recon-ref-" + refundId, payment.id(), order.id(), actorId);
        UUID origTransitionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO commerce.money_transition
                    (id, kind, payment_class, payment_id, order_id, refund_id, amount_vnd, occurred_at)
                VALUES (?, 'REFUND', 'PRINCIPAL', ?, ?, ?, 10000, now() - interval '1 minute')
                """, origTransitionId, payment.id(), order.id(), refundId);
        jdbc.update("""
                INSERT INTO commerce.money_transition
                    (id, kind, payment_class, payment_id, order_id, refund_id, amount_vnd, occurred_at, corrects_id)
                VALUES (?, 'REVERSAL', 'PRINCIPAL', ?, ?, ?, 10000, now(), ?)
                """, UUID.randomUUID(), payment.id(), order.id(), refundId, origTransitionId);

        String quoteRaw = mockMvc.perform(get("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote", order.code(), lineId)
                        .with(viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.blockedBy").value("REFUND_RECONCILIATION_REQUIRED"))
                .andExpect(jsonPath("$.maxUnits").value(2))
                .andReturn().getResponse().getContentAsString();
        int quoteMaxUnits = mapper.readTree(quoteRaw).path("maxUnits").asInt();

        String detailRaw = mockMvc.perform(get("/api/v1/admin/orders/{code}", order.code()).with(viewer))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        int detailMaxReturnableUnits = mapper.readTree(detailRaw).path("lines").get(0).path("maxReturnableUnits").asInt();
        assertThat(detailMaxReturnableUnits).isEqualTo(quoteMaxUnits).isEqualTo(2);

        jdbc.update("""
                UPDATE commerce.entitlement_grant
                SET attempts_used = 1
                WHERE order_line_id = ? AND exam_id = ?
                """, lineId, exam.examId());
        int quoteAfterUse = mapper.readTree(mockMvc.perform(
                        get("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote", order.code(), lineId).with(viewer))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("maxUnits").asInt();
        int detailAfterUse = mapper.readTree(mockMvc.perform(
                        get("/api/v1/admin/orders/{code}", order.code()).with(viewer))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("lines").get(0).path("maxReturnableUnits").asInt();
        assertThat(detailAfterUse).isEqualTo(quoteAfterUse).isEqualTo(1);
    }
}
