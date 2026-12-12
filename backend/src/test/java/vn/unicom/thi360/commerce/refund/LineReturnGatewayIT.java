package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import vn.unicom.thi360.identity.spi.Permissions;

/** AC-5 (ĐT 46, 46a, 46b): UNKNOWN -> SUCCEEDED; verified decline -> WAITING_MANUAL -> MANUAL / cancel. */
class LineReturnGatewayIT extends LineReturnBaseIT {

    @Test
    void unknownThenQuerySucceededCompletesWithoutDoubleRevocation() throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        doThrow(new RuntimeException("Socket timeout")).when(vnpayGateway).refund(any());
        String raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "gw-unk-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2 timeout"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("PROCESSING"))
                .andReturn().getResponse().getContentAsString();
        JsonNode created = mapper.readTree(raw);
        UUID returnId = UUID.fromString(created.path("id").asText());
        UUID refundId = UUID.fromString(created.path("refundId").asText());

        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isEqualTo(2);

        doReturn(queryDrResult(true, "00", "05", dt11.payment().txnRef(), 80_000L, dt11.txnNo()))
                .when(vnpayGateway).queryDr(any());
        mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", refundId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"));

        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.order_line_return WHERE id = ?", String.class, returnId))
                .isEqualTo("COMPLETED");
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isEqualTo(2);
        assertThat(unitBalance(dt11.lineAId(), 2)).isZero();
    }

    @Test
    void unknownThen09BeforeSuccess() throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        doThrow(new RuntimeException("Socket timeout")).when(vnpayGateway).refund(any());
        String raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "gw-unk09-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2 timeout roi 09"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("PROCESSING"))
                .andReturn().getResponse().getContentAsString();
        JsonNode created = mapper.readTree(raw);
        UUID returnId = UUID.fromString(created.path("id").asText());
        UUID decisionId = UUID.fromString(created.path("decisionId").asText());
        UUID refundId = UUID.fromString(created.path("refundId").asText());

        doReturn(queryDrResult(true, "00", "09", dt11.payment().txnRef(), 80_000L, dt11.txnNo()))
                .when(vnpayGateway).queryDr(any());
        mockMvc.perform(post("/api/v1/admin/refunds/{id}/query", refundId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("FAILED"));

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.money_transition WHERE refund_id = ? AND kind = 'REVERSAL'",
                Integer.class, refundId)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.order_line_return WHERE id = ?", String.class, returnId))
                .isEqualTo("WAITING_MANUAL");
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isEqualTo(2);
        assertThat(heldReturnedUnits(dt11.lineAId())).isEqualTo(1);

        mockMvc.perform(post("/api/v1/admin/line-returns/{id}/cancel", returnId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Huy sau 09 truoc thanh cong"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CANCELLED"));

        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isZero();
        assertThat(heldReturnedUnits(dt11.lineAId())).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT closed_at IS NOT NULL FROM commerce.refund_decision WHERE id = ?",
                Boolean.class, decisionId)).isTrue();

        doReturn(refundResult(true, "00", "05", dt11.payment().txnRef(), 80_000L, dt11.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "gw-unk09-retry-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2 lan moi"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ordinals[0]").value(2))
                .andExpect(jsonPath("$.state").value("COMPLETED"));
    }

    @Test
    void verifiedDeclineMovesToWaitingManualAndManualRefundCompletes() throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        doReturn(refundResult(true, "91", "09", dt11.payment().txnRef(), 80_000L, dt11.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        String raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "gw-man-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2 decline"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("WAITING_MANUAL"))
                .andReturn().getResponse().getContentAsString();
        JsonNode created = mapper.readTree(raw);
        UUID returnId = UUID.fromString(created.path("id").asText());
        UUID decisionId = UUID.fromString(created.path("decisionId").asText());

        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isEqualTo(2);
        assertThat(heldReturnedUnits(dt11.lineAId())).isEqualTo(1);

        String extRef = "VCB-LR-" + UUID.randomUUID();
        claims.settlement(decisionId, extRef, 80_000L);
        mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt11.order().code(), dt11.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "gw-man-settle-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 80_000L,
                                "kind", "MANUAL",
                                "reason", "Chuyen khoan hoan tay A2",
                                "externalRef", extRef,
                                "decisionId", decisionId,
                                "confirmManualSettlement", true))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"));

        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.order_line_return WHERE id = ?", String.class, returnId))
                .isEqualTo("COMPLETED");
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isEqualTo(2);
        assertThat(unitBalance(dt11.lineAId(), 2)).isZero();
    }

    @Test
    void cancelWaitingManualRestoresAttemptsFreesUnitClosesDecisionAndRejectsSubsequentManualRefund()
            throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var admin = asUser(UUID.randomUUID(), "ops-admin", Permissions.ORDER_REFUND, Permissions.ORDER_VIEW);

        doReturn(refundResult(true, "91", "09", dt11.payment().txnRef(), 80_000L, dt11.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        String raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "gw-cxl-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra A2 se huy"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("WAITING_MANUAL"))
                .andReturn().getResponse().getContentAsString();
        JsonNode created = mapper.readTree(raw);
        UUID returnId = UUID.fromString(created.path("id").asText());
        UUID decisionId = UUID.fromString(created.path("decisionId").asText());

        // Hủy yêu cầu -> CANCELLED, trả lại 2 lượt, giải phóng A2, đóng decision.
        mockMvc.perform(post("/api/v1/admin/line-returns/{id}/cancel", returnId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Khach dong y giu lai luot"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CANCELLED"));

        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isZero();
        assertThat(heldReturnedUnits(dt11.lineAId())).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT closed_at IS NOT NULL FROM commerce.refund_decision WHERE id = ?",
                Boolean.class, decisionId)).isTrue();

        // Hủy lần 2 -> 409 LINE_RETURN_NOT_CANCELLABLE.
        mockMvc.perform(post("/api/v1/admin/line-returns/{id}/cancel", returnId)
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Huy lai"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LINE_RETURN_NOT_CANCELLABLE"));

        // Ghi hoàn tay sau khi hủy trên decision đã đóng -> bị từ chối.
        String extRef = "VCB-CLOSED-" + UUID.randomUUID();
        claims.settlement(decisionId, extRef, 80_000L);
        mockMvc.perform(post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds",
                        dt11.order().code(), dt11.payment().id())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "gw-cxl-man-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of(
                                "amountVnd", 80_000L,
                                "kind", "MANUAL",
                                "reason", "Hoan tay sau khi da huy",
                                "externalRef", extRef,
                                "decisionId", decisionId,
                                "confirmManualSettlement", true))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_DECISION_CLOSED"));

        // A2 đã giải phóng -> có thể tạo yêu cầu trả lại A2 lần mới thành công.
        doReturn(refundResult(true, "00", "05", dt11.payment().txnRef(), 80_000L, dt11.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(admin).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "gw-cxl-retry-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Tra lai A2 lan 2"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ordinals[0]").value(2))
                .andExpect(jsonPath("$.state").value("COMPLETED"));

        UUID grantAId = jdbc.queryForObject(
                "SELECT id FROM commerce.entitlement_grant WHERE order_line_id = ? AND exam_id = ?",
                UUID.class, dt11.lineAId(), dt11.examA().examId());

        relayAllOutbox();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = 'commerce' AND action = 'LINE_RETURN_CANCELLED' AND target_id = ?",
                Integer.class, returnId.toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = 'commerce' AND action = 'REFUND_DECISION_CLOSED' AND target_id = ?",
                Integer.class, decisionId.toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = 'commerce' AND action = 'GRANT_RESTORED' AND target_id = ?",
                Integer.class, grantAId.toString())).isEqualTo(1);
    }
}
