package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.identity.spi.Permissions;

/** AC-6 (ĐT 47): đảo 09 sau COMPLETED, khôi phục lượt có nhật ký + idempotent, chặn trả lại bởi cổng đối soát. */
class LineReturnReversalIT extends LineReturnBaseIT {

    @Test
    void reversal09AndRestoreAttemptsFlow() throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        String raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "rev-a2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andReturn().getResponse().getContentAsString();
        JsonNode created = mapper.readTree(raw);
        UUID returnId = UUID.fromString(created.path("id").asText());
        UUID refundId = UUID.fromString(created.path("refundId").asText());

        // Khi chưa REVERSED -> restore-attempts bị 409 LINE_RETURN_NOT_RESTORABLE.
        mockMvc.perform(post("/api/v1/admin/line-returns/{id}/restore-attempts", returnId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Chua dao"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LINE_RETURN_NOT_RESTORABLE"));

        // Tra cứu trả 00/09 -> đúng một REVERSAL, REVERSED, có cờ, lượt vẫn thu hồi, số dư A2 về 80.000.
        doReturn(queryDrResult(true, "00", "09", dt11.payment().txnRef(), 80_000L, dt11.txnNo()))
                .when(vnpayGateway).queryDr(any());
        mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", refundId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("FAILED"));

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.money_transition WHERE refund_id = ? AND kind = 'REVERSAL'",
                Integer.class, refundId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.order_line_return WHERE id = ?", String.class, returnId))
                .isEqualTo("REVERSED");
        assertThat(jdbc.queryForObject(
                "SELECT needs_review FROM commerce.purchase_order WHERE id = ?", Boolean.class, dt11.order().id()))
                .isTrue();
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isEqualTo(2);
        assertThat(unitBalance(dt11.lineAId(), 2)).isEqualTo(80_000L);
        assertThat(heldReturnedUnits(dt11.lineAId())).isEqualTo(1);

        // Học viên chưa từng thi đề A -> khôi phục lượt +2 thành công, không dùng COMPENSATION.
        UUID grantAId = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement_grant WHERE order_line_id = ? AND exam_id = ?",
                UUID.class, dt11.lineAId(), dt11.examA().examId());

        String restored1 = mockMvc.perform(post("/api/v1/admin/line-returns/{id}/restore-attempts", returnId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Ngan hang tu choi hoan 09, khoi phuc luot"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("REVERSED"))
                .andExpect(jsonPath("$.attemptsRestoredAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String firstRestoredAt = mapper.readTree(restored1).path("attemptsRestoredAt").asText();

        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.entitlement_grant WHERE kind = 'COMPENSATION' AND exam_id = ?",
                Integer.class, dt11.examA().examId())).isZero();
        assertThat(heldReturnedUnits(dt11.lineAId())).isZero();

        // Gọi lần hai -> idempotent, không đổi gì.
        mockMvc.perform(post("/api/v1/admin/line-returns/{id}/restore-attempts", returnId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Bam lai lan 2"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptsRestoredAt").value(firstRestoredAt));
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isZero();

        relayAllOutbox();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = 'commerce' AND action = 'GRANT_RESTORED' AND target_id = ?",
                Integer.class, grantAId.toString())).isEqualTo(1);

        // Sau khôi phục, tạo yêu cầu trả lại A2 bị REFUND_RECONCILIATION_REQUIRED.
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "rev-retry-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Thu tra lai sau 09"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_RECONCILIATION_REQUIRED"));
    }

    @Test
    void restoreAttemptsRejectedWhenOrderAlreadyRefunded() throws Exception {
        var buyer = fixtures.createLearner(true, "vi");
        var exam = fixtures.insertOnSaleProduct("HSA", 100_000L, 2);
        var order = fixtures.insertStubOrder(
                buyer, exam, OrderState.PAID, PaymentMethod.VNPAY, 100_000L, null, java.time.Instant.now());
        var payment = insertSucceededPayment(order, 1, 100_000L, "90081099");
        assertThat(fulfillmentService.fulfill(order.id())).isTrue();

        UUID lineId = fixtures.lineIdsOf(order.id()).get(0);
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        // Trả toàn bộ 1 đơn vị (100k == paymentAmount) -> COMPLETED và đơn thành REFUNDED.
        String raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns", order.code(), lineId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "rev-full-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra het"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andReturn().getResponse().getContentAsString();
        UUID returnId = UUID.fromString(mapper.readTree(raw).path("id").asText());
        UUID refundId = UUID.fromString(mapper.readTree(raw).path("refundId").asText());

        doReturn(queryDrResult(true, "00", "09", payment.txnRef(), 100_000L, "90081099"))
                .when(vnpayGateway).queryDr(any());
        mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", refundId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("FAILED"));

        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.purchase_order WHERE id = ?", String.class, order.id()))
                .isEqualTo("REFUNDED");

        mockMvc.perform(post("/api/v1/admin/line-returns/{id}/restore-attempts", returnId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Don da REFUNDED"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LINE_RETURN_NOT_RESTORABLE"));
    }
}
