package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway.RefundRequest;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.Promotion;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.BundleExamSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderUnitSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.VoucherSnapshot;
import vn.unicom.thi360.identity.spi.Permissions;

class LineReturnIT extends LineReturnBaseIT {

    @Autowired private EntitlementPort entitlementPort;

    /** AC-1 (ĐT 39, 40): trả A2 (80k, lệnh 03), attempts_revoked +2 lúc tạo; trả tiếp A1 (80k, lệnh 03). */
    @Test
    void returnTwoUnitsSequentially() throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        AtomicInteger revokedDuringGateway = new AtomicInteger(-1);
        doAnswer(inv -> {
            revokedDuringGateway.set(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId()));
            return inv.callRealMethod();
        }).when(vnpayGateway).refund(any());

        mockMvc.perform(get("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote?units=1",
                        dt11.order().code(), dt11.lineAId()).with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxUnits").value(2))
                .andExpect(jsonPath("$.ordinals[0]").value(2))
                .andExpect(jsonPath("$.amountVnd").value(80_000L))
                .andExpect(jsonPath("$.blockedBy").doesNotExist());

        String raw1 = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "ac1-a2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ordinals[0]").value(2))
                .andExpect(jsonPath("$.amountVnd").value(80_000L))
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andExpect(jsonPath("$.decisionId").isNotEmpty())
                .andExpect(jsonPath("$.refundId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();

        assertThat(revokedDuringGateway.get()).isEqualTo(2);
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isEqualTo(2);
        assertThat(heldReturnedUnits(dt11.lineAId())).isEqualTo(1);
        assertThat(unitBalance(dt11.lineAId(), 2)).isZero();
        assertThat(unitBalance(dt11.lineAId(), 1)).isEqualTo(80_000L);
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, dt11.order().id()))
                .isEqualTo("FULFILLED");

        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "ac1-a1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ordinals[0]").value(1))
                .andExpect(jsonPath("$.amountVnd").value(80_000L))
                .andExpect(jsonPath("$.state").value("COMPLETED"));

        ArgumentCaptor<RefundRequest> captor = ArgumentCaptor.forClass(RefundRequest.class);
        verify(vnpayGateway, times(2)).refund(captor.capture());
        assertThat(captor.getAllValues()).extracting(RefundRequest::transactionType).containsExactly("03", "03");
        assertThat(captor.getAllValues()).extracting(RefundRequest::amountVnd).containsExactly(80_000L, 80_000L);
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isEqualTo(4);
        assertThat(heldReturnedUnits(dt11.lineAId())).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, dt11.order().id()))
                .isEqualTo("FULFILLED");

        relayAllOutbox();
        UUID firstReturnId = UUID.fromString(mapper.readTree(raw1).path("id").asText());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = 'commerce' AND action = 'LINE_RETURN_CREATED' AND target_id = ?",
                Integer.class, firstReturnId.toString())).isEqualTo(1);
    }

    /** AC-2 (ĐT 41, 42, 43): cổng lượt rảnh trên từng đề của dòng và trên dòng bộ đề. */
    @Test
    void unusedAttemptsGate() throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        UUID entA = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement WHERE user_id = ? AND exam_id = ?",
                UUID.class, dt11.buyer().id(), dt11.examA().examId());

        // ĐT 42: dùng 1/4 lượt -> rảnh 3 -> trả được 1, không trả được 2.
        UUID usedAttempt = UUID.randomUUID();
        entitlementPort.reserve(dt11.buyer().id(), entA, usedAttempt);
        entitlementPort.confirmUse(usedAttempt);

        mockMvc.perform(get("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote?units=2",
                        dt11.order().code(), dt11.lineAId()).with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxUnits").value(1));

        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "ac2-over-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 2, "reason", "Vuot luot ranh"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_UNITS_EXCEED_UNUSED"));
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isZero();

        // ĐT 41: thêm 2 lượt đang giữ -> rảnh 1 < 2 -> return-quote maxUnits=0, trả 1 bị từ chối không đổi gì.
        UUID res1 = UUID.randomUUID();
        UUID res2 = UUID.randomUUID();
        entitlementPort.reserve(dt11.buyer().id(), entA, res1);
        entitlementPort.reserve(dt11.buyer().id(), entA, res2);

        mockMvc.perform(get("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote?units=1",
                        dt11.order().code(), dt11.lineAId()).with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxUnits").value(0))
                .andExpect(jsonPath("$.ordinals").isEmpty())
                .andExpect(jsonPath("$.amountVnd").value(0L));

        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "ac2-zero-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Khong du luot"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_UNITS_EXCEED_UNUSED"));
        assertThat(heldReturnedUnits(dt11.lineAId())).isZero();

        // Giải phóng 2 lượt giữ -> rảnh 3 -> trả 1 đơn vị thành công.
        entitlementPort.release(res1);
        entitlementPort.release(res2);
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "ac2-ok-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra 1 don vi"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("COMPLETED"));

        // ĐT 43: bộ đề B có 2 đề (examB1, examB2); examB2 đã dùng 1/2 lượt (rảnh 1 < 2) -> từ chối trả B.
        UUID entB2 = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement WHERE user_id = ? AND exam_id = ?",
                UUID.class, dt11.buyer().id(), dt11.examB2().examId());
        UUID b2Attempt = UUID.randomUUID();
        entitlementPort.reserve(dt11.buyer().id(), entB2, b2Attempt);
        entitlementPort.confirmUse(b2Attempt);

        mockMvc.perform(get("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote?units=1",
                        dt11.order().code(), dt11.lineBId()).with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxUnits").value(0));

        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineBId())
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "ac2-bundle-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra bo de"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_UNITS_EXCEED_UNUSED"));
        assertThat(grantAttemptsRevoked(dt11.lineBId(), dt11.examB1().examId())).isZero();
        assertThat(grantAttemptsRevoked(dt11.lineBId(), dt11.examB2().examId())).isZero();
    }

    /** AC-4 (ĐT 45): replay cùng Idempotency-Key trả yêu cầu cũ; khóa khác khi đầu chưa kết thúc bị chặn. */
    @Test
    void idempotentAndBlocked() throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        // Cổng trả 94 (PROCESSING) để yêu cầu đầu chưa kết thúc.
        doAnswer(inv -> refundResult(true, "94", "", dt11.payment().txnRef(), 80_000L, dt11.txnNo(), "03"))
                .when(vnpayGateway).refund(any());

        String idemKey = "ac4-same-" + UUID.randomUUID();
        byte[] body = mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2 idempotent"));

        String firstRaw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("PROCESSING"))
                .andReturn().getResponse().getContentAsString();
        String firstId = mapper.readTree(firstRaw).path("id").asText();

        // Gửi lại cùng Idempotency-Key -> trả cùng yêu cầu, không thu hồi hay gọi VNPAY lần hai.
        String replayRaw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(firstId))
                .andExpect(jsonPath("$.state").value("PROCESSING"))
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(replayRaw).path("id").asText()).isEqualTo(firstId);
        verify(vnpayGateway, times(1)).refund(any());
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isEqualTo(2);

        // Khóa khác khi yêu cầu đầu chưa kết thúc -> 409 REFUND_PREVIOUS_DECISION_UNSETTLED.
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin)
                        .header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "ac4-other-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A1 luc dau dang xu ly"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_PREVIOUS_DECISION_UNSETTLED"));
        verify(vnpayGateway, times(1)).refund(any());
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isEqualTo(2);
    }

    /** AC-9 (ĐT 49): trả lần lượt cả 3 đơn vị -> tổng hoàn 460.000, đơn thành REFUNDED. */
    @Test
    void fullReturnRefunds() throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "ac9-1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountVnd").value(80_000L));

        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "ac9-2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountVnd").value(80_000L));

        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, dt11.order().id()))
                .isEqualTo("FULFILLED");

        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineBId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "ac9-3-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra B1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountVnd").value(300_000L))
                .andExpect(jsonPath("$.state").value("COMPLETED"));

        Long totalRefunded = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM commerce.refund WHERE payment_id = ? AND state = 'SUCCEEDED'",
                Long.class, dt11.payment().id());
        assertThat(totalRefunded).isEqualTo(460_000L);
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, dt11.order().id()))
                .isEqualTo("REFUNDED");
    }

    /** AC-9 (ĐT 50): đơn FREE trả 1 đơn vị chỉ thu hồi lượt, không claim/VNPAY, COMPLETED ngay; trả hết -> REFUNDED. */
    @Test
    void freeOrderReturn() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("QDA", 120_000L, 1);
        Instant now = Instant.now();
        Promotion voucher100 = fixtures.createVoucher(
                "FREE", DiscountType.PERCENT, 100L, null, null, null, true,
                PromotionScope.ALL, PromotionAudienceType.ALL);

        OrderLineSnapshot lineA = OrderLineSnapshot.exam(
                examA, 2, 2, null, 0L, 100_000L,
                List.of("OPT-A"), Map.of("aiExplanation", true));
        OrderLineSnapshot lineB = OrderLineSnapshot.exam(
                examB, 1, 1, null, 0L, 120_000L,
                List.of("OPT-A"), Map.of("aiExplanation", true));
        var order = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.FREE, now, List.of(lineA, lineB),
                new VoucherSnapshot(voucher100.getId(), voucher100.getCode(), 320_000L));
        assertThat(fulfillmentService.fulfill(order.id())).isTrue();

        List<UUID> lines = fixtures.lineIdsOf(order.id());
        UUID lineAId = lines.get(0);
        UUID lineBId = lines.get(1);
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        // Trả 1 đơn vị dòng A: COMPLETED ngay, không claim, không refund, đơn vẫn FULFILLED.
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns", order.code(), lineAId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "free-1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra 1 don vi FREE"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountVnd").value(0L))
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andExpect(jsonPath("$.decisionId").doesNotExist())
                .andExpect(jsonPath("$.refundId").doesNotExist())
                .andExpect(jsonPath("$.ordinals[0]").value(2));

        verify(vnpayGateway, never()).refund(any());
        assertThat(grantAttemptsRevoked(lineAId, examA.examId())).isEqualTo(2);
        assertThat(heldReturnedUnits(lineAId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, order.id()))
                .isEqualTo("FULFILLED");

        // Trả tiếp A1 và B1 -> mọi đơn vị đã trả -> đơn thành REFUNDED.
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns", order.code(), lineAId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "free-2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A1 FREE"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("COMPLETED"));

        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, order.id()))
                .isEqualTo("FULFILLED");

        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns", order.code(), lineBId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "free-3-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra B1 FREE"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("COMPLETED"));

        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, order.id()))
                .isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.refund WHERE order_id = ?", Integer.class, order.id()))
                .isZero();
        verify(vnpayGateway, never()).refund(any());
    }

    /** AC-11 (ĐT 52): đơn ĐT 30 (A1 74.782, A2 74.783, B1 280.435): trả A2 74.783, trả A1 74.782, tổng 149.565. */
    @Test
    void allocatedVoucherBalances() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var examA = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var examB = fixtures.insertOnSaleProduct("HSA", 300_000L, 2);
        Instant now = Instant.now();
        Promotion promoA = fixtures.createAutoPromotion(
                "Promo A 20%", DiscountType.PERCENT, 20L, null,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS),
                null, PromotionScope.ALL);
        Promotion voucher = fixtures.createVoucher(
                "DT30", DiscountType.PERCENT, 10L, 30_000L, null, null, true,
                PromotionScope.ALL, PromotionAudienceType.ALL);
        UUID bundleId = insertPublishedBundle(examA.examKindItemId(), 300_000L, 2);
        String bundleCode = jdbc.queryForObject("SELECT code FROM commerce.bundle WHERE id = ?", String.class, bundleId);

        OrderLineSnapshot lineA = OrderLineSnapshot.examUnits(
                examA, 2,
                List.of(
                        new OrderUnitSnapshot(100_000L, promoA.getId(), 20_000L, 5_218L),
                        new OrderUnitSnapshot(100_000L, promoA.getId(), 20_000L, 5_217L)),
                List.of("OPT-A"), Map.of("aiExplanation", true));
        OrderLineSnapshot lineB = OrderLineSnapshot.bundle(
                bundleId, 1, bundleCode, "Bundle " + bundleCode, 1, 2,
                List.of(new OrderUnitSnapshot(300_000L, null, 0L, 19_565L)),
                List.of(BundleExamSnapshot.from(examB)),
                Map.of("aiExplanation", true));

        var order = fixtures.insertCartOrder(
                buyer, OrderState.PAID, PaymentMethod.VNPAY, now, List.of(lineA, lineB),
                new VoucherSnapshot(voucher.getId(), voucher.getCode(), 30_000L));
        var payment = insertSucceededPayment(order, 1, 430_000L, "90081052");
        assertThat(fulfillmentService.fulfill(order.id())).isTrue();

        UUID lineAId = fixtures.lineIdsOf(order.id()).get(0);
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        String r1 = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns", order.code(), lineAId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "dt52-1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ordinals[0]").value(2))
                .andExpect(jsonPath("$.amountVnd").value(74_783L))
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andReturn().getResponse().getContentAsString();

        String r2 = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns", order.code(), lineAId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "dt52-2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ordinals[0]").value(1))
                .andExpect(jsonPath("$.amountVnd").value(74_782L))
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andReturn().getResponse().getContentAsString();

        JsonNode n1 = mapper.readTree(r1);
        JsonNode n2 = mapper.readTree(r2);
        assertThat(n1.path("amountVnd").asLong() + n2.path("amountVnd").asLong()).isEqualTo(149_565L);
        assertThat(jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM commerce.refund WHERE payment_id = ? AND state = 'SUCCEEDED'",
                Long.class, payment.id())).isEqualTo(149_565L);
    }
}
