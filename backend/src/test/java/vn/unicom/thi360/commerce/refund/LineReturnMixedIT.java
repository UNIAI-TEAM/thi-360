package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.commerce.refund.application.RefundDecisions;
import vn.unicom.thi360.identity.spi.Permissions;

/** AC-7 (ĐT 48, 48b) và AC-8 (ĐT 48a, 48c, 48d). */
class LineReturnMixedIT extends LineReturnBaseIT {

    @Autowired private RefundDecisions refundDecisions;
    @Autowired private PlatformTransactionManager transactionManager;

    /** AC-7 (ĐT 48, 48b): chuỗi hỗn hợp 46k -> A2 72k -> A1 72k -> 25.4k, tổng 215.4k, không số dư âm. */
    @Test
    void mixedChain() throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        // Bước 1: hoàn lỗi hệ thống 46.000 -> phân A1 8.000, A2 8.000, B1 30.000.
        UUID faultDec1 = claims.first(dt11.order().code(), dt11.payment().id(), 46_000L, admin);
        String faultRef1Raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt11.order().code(), dt11.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "mix-46k-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 46_000L,
                                "kind", "API",
                                "reason", "Loi he thong 46k",
                                "decisionId", faultDec1))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"))
                .andReturn().getResponse().getContentAsString();
        UUID faultRef1Id = UUID.fromString(mapper.readTree(faultRef1Raw).path("id").asText());

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.unit_refund_allocation WHERE refund_id = ?",
                Integer.class, faultRef1Id)).isEqualTo(3);
        assertThat(unitBalance(dt11.lineAId(), 1)).isEqualTo(72_000L);
        assertThat(unitBalance(dt11.lineAId(), 2)).isEqualTo(72_000L);
        assertThat(unitBalance(dt11.lineBId(), 1)).isEqualTo(270_000L);

        // ĐT 48b: sau hoàn lỗi hệ thống, dòng A vẫn "đã trả 0/2" và trả được tối đa 2 đơn vị.
        assertThat(heldReturnedUnits(dt11.lineAId())).isZero();
        mockMvc.perform(get("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote?units=2",
                        dt11.order().code(), dt11.lineAId()).with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxUnits").value(2))
                .andExpect(jsonPath("$.amountVnd").value(144_000L));

        // Bước 2: trả A2 -> hoàn 72.000.
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "mix-a2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ordinals[0]").value(2))
                .andExpect(jsonPath("$.amountVnd").value(72_000L))
                .andExpect(jsonPath("$.state").value("COMPLETED"));

        // Bước 3: trả A1 -> hoàn 72.000.
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "mix-a1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ordinals[0]").value(1))
                .andExpect(jsonPath("$.amountVnd").value(72_000L))
                .andExpect(jsonPath("$.state").value("COMPLETED"));

        assertThat(unitBalance(dt11.lineAId(), 1)).isZero();
        assertThat(unitBalance(dt11.lineAId(), 2)).isZero();
        assertThat(unitBalance(dt11.lineBId(), 1)).isEqualTo(270_000L);

        // Bước 4: hoàn lỗi hệ thống 25.400 -> chỉ phân vào B1.
        UUID faultDec2 = claims.next(dt11.order().code(), dt11.payment().id(), 25_400L, admin);
        String faultRef2Raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt11.order().code(), dt11.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "mix-254-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 25_400L,
                                "kind", "API",
                                "reason", "Loi he thong 25.4k",
                                "decisionId", faultDec2))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"))
                .andReturn().getResponse().getContentAsString();
        UUID faultRef2Id = UUID.fromString(mapper.readTree(faultRef2Raw).path("id").asText());

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.unit_refund_allocation WHERE refund_id = ?",
                Integer.class, faultRef2Id)).isEqualTo(1);
        assertThat(unitBalance(dt11.lineAId(), 1)).isZero();
        assertThat(unitBalance(dt11.lineAId(), 2)).isZero();
        assertThat(unitBalance(dt11.lineBId(), 1)).isEqualTo(244_600L);

        Long totalRefunded = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM commerce.refund WHERE payment_id = ? AND state = 'SUCCEEDED'",
                Long.class, dt11.payment().id());
        assertThat(totalRefunded).isEqualTo(215_400L);
    }

    /** AC-8 (ĐT 48a, 48c, 48d): WAITING_MANUAL chặn duyệt và chặn lệnh hoàn (API/MANUAL) của decision khác; decision lỗi chưa đóng chặn tạo trả lại. */
    @Test
    void blockingRules() throws Exception {
        var adminId = UUID.randomUUID();
        var admin = asUser(adminId, "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        // --- ĐT 48a: X WAITING_MANUAL chặn duyệt decision khác -> hoàn tay X -> duyệt 46k chỉ phân về A1 và B1 ---
        Dt11Order dt48a = createFulfilledDt11Order();
        doReturn(refundResult(true, "91", "09", dt48a.payment().txnRef(), 80_000L, dt48a.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        String xRaw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt48a.order().code(), dt48a.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "b48a-x-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("WAITING_MANUAL"))
                .andReturn().getResponse().getContentAsString();
        JsonNode xNode = mapper.readTree(xRaw);
        UUID xDecId = UUID.fromString(xNode.path("decisionId").asText());

        UUID faultDocA = claims.finding(dt48a.payment().id(), UUID.randomUUID(), 46_000L);
        mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refund-decisions",
                        dt48a.order().code(), dt48a.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "sourceCaseId", faultDocA,
                                "amountVnd", 46_000L,
                                "previousDecisionId", xDecId,
                                "reason", "Bi chan boi WAITING_MANUAL"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_BLOCKED_BY_LINE_RETURN"));

        // Hoàn tay X -> COMPLETED -> duyệt và hoàn 46k chỉ phân về A1 và B1 (A2 đã 0).
        String extRefA = "VCB-48A-" + UUID.randomUUID();
        claims.settlement(xDecId, extRefA, 80_000L);
        mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt48a.order().code(), dt48a.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "b48a-man-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 80_000L,
                                "kind", "MANUAL",
                                "reason", "Hoan tay X",
                                "externalRef", extRefA,
                                "decisionId", xDecId,
                                "confirmManualSettlement", true))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"));

        UUID faultDecA = claims.approve(dt48a.order().code(), dt48a.payment().id(), faultDocA, 46_000L, xDecId, admin);
        doReturn(refundResult(true, "00", "05", dt48a.payment().txnRef(), 46_000L, dt48a.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        String faultRefARaw = mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt48a.order().code(), dt48a.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "b48a-46k-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 46_000L,
                                "kind", "API",
                                "reason", "Hoan 46k sau X",
                                "decisionId", faultDecA))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"))
                .andReturn().getResponse().getContentAsString();
        UUID faultRefAId = UUID.fromString(mapper.readTree(faultRefARaw).path("id").asText());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.unit_refund_allocation WHERE refund_id = ?",
                Integer.class, faultRefAId)).isEqualTo(2);
        assertThat(unitBalance(dt48a.lineAId(), 2)).isZero();
        assertThat(unitBalance(dt48a.lineAId(), 1) + unitBalance(dt48a.lineBId(), 1)).isEqualTo(334_000L);

        // --- ĐT 48c: Decision Y lỗi hệ thống 46k bị cổng từ chối đã xác minh, chưa đóng -> chặn tạo trả lại A2 ---
        Dt11Order dt48c = createFulfilledDt11Order();
        UUID yDecId = claims.first(dt48c.order().code(), dt48c.payment().id(), 46_000L, admin);
        doReturn(refundResult(true, "91", "09", dt48c.payment().txnRef(), 46_000L, dt48c.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt48c.order().code(), dt48c.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "b48c-y-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 46_000L,
                                "kind", "API",
                                "reason", "Y bi tu choi",
                                "decisionId", yDecId))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("FAILED"));

        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt48c.order().code(), dt48c.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "b48c-blocked-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Bi chan boi Y"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_PREVIOUS_DECISION_UNSETTLED"));

        // Đóng Y -> tạo trả lại A2 thành công (80.000).
        refundDecisions.close(yDecId, adminId, "Dong decision Y da tu choi");
        doReturn(refundResult(true, "00", "05", dt48c.payment().txnRef(), 80_000L, dt48c.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt48c.order().code(), dt48c.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "b48c-ok-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2 sau dong Y"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountVnd").value(80_000L))
                .andExpect(jsonPath("$.state").value("COMPLETED"));

        // --- ĐT 48d: X WAITING_MANUAL chặn lệnh hoàn (API và MANUAL) của decision khác có trước X ---
        Dt11Order dt48d = createFulfilledDt11Order();
        UUID zDecId = claims.first(dt48d.order().code(), dt48d.payment().id(), 46_000L, admin);
        doReturn(refundResult(true, "91", "09", dt48d.payment().txnRef(), 46_000L, dt48d.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt48d.order().code(), dt48d.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "b48d-z-api-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 46_000L,
                                "kind", "API",
                                "reason", "Z API bi 91",
                                "decisionId", zDecId))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("FAILED"));

        // Chèn X WAITING_MANUAL nối sau Z (mô phỏng decision Z có trước X) + một decision W chưa có lệnh API.
        UUID xReturnId = UUID.randomUUID();
        UUID xClaimId = UUID.randomUUID();
        UUID xDecIdD = UUID.randomUUID();
        UUID xFailedRefId = UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO commerce.verified_refund_claim
                        (id, payment_id, source_type, source_case_id, ceiling_vnd, verified_at)
                    VALUES (?, ?, 'LINE_RETURN', ?, 80000, now())
                    """, xClaimId, dt48d.payment().id(), xReturnId);
            jdbc.update("""
                    INSERT INTO commerce.refund_decision
                        (id, payment_id, verified_claim_id, amount_vnd, approved_by, approved_at, previous_id)
                    VALUES (?, ?, ?, 80000, ?, now(), ?)
                    """, xDecIdD, dt48d.payment().id(), xClaimId, adminId, zDecId);
            jdbc.update("""
                    INSERT INTO commerce.refund
                        (id, vnp_request_id, payment_id, order_id, amount_vnd, kind, state, reason,
                         decision_id, verified_decline, requested_by, requested_by_id, requested_at,
                         finished_at, idempotency_key, created_at, updated_at, version)
                    VALUES (?, ?, ?, ?, 80000, 'API', 'FAILED', 'X bi tu choi',
                            ?, true, 'ops-admin', ?, now(), now(), ?, now(), now(), 0)
                    """,
                    xFailedRefId, UUID.randomUUID().toString().replace("-", ""),
                    dt48d.payment().id(), dt48d.order().id(), xDecIdD, adminId, "rf-x-48d-" + UUID.randomUUID());
            jdbc.update("""
                    INSERT INTO commerce.order_line_return
                        (id, order_id, line_id, units, amount_vnd, state, reason, created_by,
                         created_at, idempotency_key, decision_id, version)
                    VALUES (?, ?, ?, 1, 80000, 'WAITING_MANUAL', 'X cho hoan tay', ?, now(), ?, ?, 0)
                    """, xReturnId, dt48d.order().id(), dt48d.lineAId(), adminId, "lr-x-48d-" + UUID.randomUUID(), xDecIdD);
            jdbc.update("INSERT INTO commerce.order_line_return_unit (return_id, line_id, ordinal) VALUES (?, ?, 2)",
                    xReturnId, dt48d.lineAId());
            jdbc.update("UPDATE commerce.entitlement_grant SET attempts_revoked = 2 WHERE order_line_id = ?",
                    dt48d.lineAId());
            jdbc.update("UPDATE commerce.entitlement SET attempts_revoked = 2 WHERE user_id = ? AND exam_id = ?",
                    dt48d.buyer().id(), dt48d.examA().examId());
        });

        String extRefZ = "VCB-48D-Z-" + UUID.randomUUID();
        claims.settlement(zDecId, extRefZ, 46_000L);
        // Ghi hoàn tay cho Z khi X đang WAITING_MANUAL -> 409 REFUND_BLOCKED_BY_LINE_RETURN.
        mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt48d.order().code(), dt48d.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "b48d-z-man-blk-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 46_000L,
                                "kind", "MANUAL",
                                "reason", "Hoan tay Z khi X dang cho",
                                "externalRef", extRefZ,
                                "decisionId", zDecId,
                                "confirmManualSettlement", true))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_BLOCKED_BY_LINE_RETURN"));

        // Kiểm tra thêm: API refund cho một decision khác chưa có lệnh cũng bị REFUND_BLOCKED_BY_LINE_RETURN.
        UUID wClaimId = UUID.randomUUID();
        UUID wDecId = UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO commerce.verified_refund_claim
                        (id, payment_id, source_type, source_case_id, ceiling_vnd, verified_at)
                    VALUES (?, ?, 'VERIFIED_SYSTEM_FAULT', ?, 20000, now())
                    """, wClaimId, dt48d.payment().id(), UUID.randomUUID());
            jdbc.update("""
                    INSERT INTO commerce.refund_decision
                        (id, payment_id, verified_claim_id, amount_vnd, approved_by, approved_at, previous_id)
                    VALUES (?, ?, ?, 20000, ?, now(), ?)
                    """, wDecId, dt48d.payment().id(), wClaimId, adminId, xDecIdD);
        });
        mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt48d.order().code(), dt48d.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "b48d-w-api-blk-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 20_000L,
                                "kind", "API",
                                "reason", "Hoan API W khi X dang cho",
                                "decisionId", wDecId))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_BLOCKED_BY_LINE_RETURN"));

        // Hủy X -> Z hoàn tay được và phân bổ tính trên đủ 3 đơn vị (số dư lúc đó là 80k/80k/300k).
        mockMvc.perform(post("/api/v1/admin/line-returns/{id}/cancel", xReturnId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Huy X"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CANCELLED"));

        String zManRaw = mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt48d.order().code(), dt48d.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "b48d-z-man-ok-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 46_000L,
                                "kind", "MANUAL",
                                "reason", "Hoan tay Z sau khi huy X",
                                "externalRef", extRefZ,
                                "decisionId", zDecId,
                                "confirmManualSettlement", true))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"))
                .andReturn().getResponse().getContentAsString();
        UUID zManRefId = UUID.fromString(mapper.readTree(zManRaw).path("id").asText());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.unit_refund_allocation WHERE refund_id = ?",
                Integer.class, zManRefId)).isEqualTo(3);
        assertThat(unitBalance(dt48d.lineAId(), 1)).isEqualTo(72_000L);
        assertThat(unitBalance(dt48d.lineAId(), 2)).isEqualTo(72_000L);
        assertThat(unitBalance(dt48d.lineBId(), 1)).isEqualTo(270_000L);
    }

    @Test
    void priorSucceededRefundReversed09WhileLineReturnInFlight() throws Exception {
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        // Kịch bản 1 (1 đơn vị A2 = 72k): khoản 46k cũ đảo 09 khi yêu cầu X đang PROCESSING -> A2 về 80k, khi X thành công chỉ phân đúng 72k vào A2 (số dư A2 còn 8k).
        Dt11Order dt1 = createFulfilledDt11Order();
        UUID faultDec1 = claims.first(dt1.order().code(), dt1.payment().id(), 46_000L, admin);
        String faultRef1Raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt1.order().code(), dt1.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "r13-46k-1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 46_000L,
                                "kind", "API",
                                "reason", "Hoan loi 46k truoc X",
                                "decisionId", faultDec1))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"))
                .andReturn().getResponse().getContentAsString();
        UUID faultRef1Id = UUID.fromString(mapper.readTree(faultRef1Raw).path("id").asText());

        doThrow(new RuntimeException("Socket timeout")).when(vnpayGateway).refund(any());
        String x1Raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt1.order().code(), dt1.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "r13-x1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2 luc timeout"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountVnd").value(72_000L))
                .andExpect(jsonPath("$.state").value("PROCESSING"))
                .andReturn().getResponse().getContentAsString();
        JsonNode x1Node = mapper.readTree(x1Raw);
        UUID x1ReturnId = UUID.fromString(x1Node.path("id").asText());
        UUID x1RefundId = UUID.fromString(x1Node.path("refundId").asText());

        doReturn(queryDrResult(true, "00", "09", dt1.payment().txnRef(), 46_000L, dt1.txnNo()))
                .when(vnpayGateway).queryDr(any());
        mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", faultRef1Id)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("FAILED"));
        assertThat(unitBalance(dt1.lineAId(), 2)).isEqualTo(80_000L);

        doReturn(queryDrResult(true, "00", "05", dt1.payment().txnRef(), 72_000L, dt1.txnNo()))
                .when(vnpayGateway).queryDr(any());
        mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", x1RefundId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"));

        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.order_line_return WHERE id = ?", String.class, x1ReturnId))
                .isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_vnd), 0) FROM commerce.unit_refund_allocation WHERE refund_id = ?",
                Long.class, x1RefundId)).isEqualTo(72_000L);
        assertThat(unitBalance(dt1.lineAId(), 1)).isEqualTo(80_000L);
        assertThat(unitBalance(dt1.lineAId(), 2)).isEqualTo(8_000L);
        assertThat(unitBalance(dt1.lineBId(), 1)).isEqualTo(300_000L);

        // Kịch bản 2 (2 đơn vị A2 + A1 = 144k): khoản 46k cũ đảo 09 -> khi thành công phân thứ tự giảm dần (A2 80k, A1 64k).
        Dt11Order dt2 = createFulfilledDt11Order();
        doReturn(refundResult(true, "00", "05", dt2.payment().txnRef(), 46_000L, dt2.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        UUID faultDec2 = claims.first(dt2.order().code(), dt2.payment().id(), 46_000L, admin);
        String faultRef2Raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt2.order().code(), dt2.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "r13-46k-2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 46_000L,
                                "kind", "API",
                                "reason", "Hoan loi 46k truoc X2",
                                "decisionId", faultDec2))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"))
                .andReturn().getResponse().getContentAsString();
        UUID faultRef2Id = UUID.fromString(mapper.readTree(faultRef2Raw).path("id").asText());

        doThrow(new RuntimeException("Socket timeout")).when(vnpayGateway).refund(any());
        String x2Raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt2.order().code(), dt2.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "r13-x2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 2, "reason", "Tra A2+A1 luc timeout"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountVnd").value(144_000L))
                .andExpect(jsonPath("$.state").value("PROCESSING"))
                .andReturn().getResponse().getContentAsString();
        JsonNode x2Node = mapper.readTree(x2Raw);
        UUID x2ReturnId = UUID.fromString(x2Node.path("id").asText());
        UUID x2RefundId = UUID.fromString(x2Node.path("refundId").asText());

        doReturn(queryDrResult(true, "00", "09", dt2.payment().txnRef(), 46_000L, dt2.txnNo()))
                .when(vnpayGateway).queryDr(any());
        mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", faultRef2Id)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("FAILED"));

        doReturn(queryDrResult(true, "00", "05", dt2.payment().txnRef(), 144_000L, dt2.txnNo()))
                .when(vnpayGateway).queryDr(any());
        mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", x2RefundId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"));

        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.order_line_return WHERE id = ?", String.class, x2ReturnId))
                .isEqualTo("COMPLETED");
        assertThat(unitBalance(dt2.lineAId(), 2)).isZero();
        assertThat(unitBalance(dt2.lineAId(), 1)).isEqualTo(16_000L);
        assertThat(unitBalance(dt2.lineBId(), 1)).isEqualTo(300_000L);
    }
}
