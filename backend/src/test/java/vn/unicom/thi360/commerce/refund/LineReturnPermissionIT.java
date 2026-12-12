package vn.unicom.thi360.commerce.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import vn.unicom.thi360.identity.spi.Permissions;

/** AC-10 (ĐT 51): thiếu ORDER_REFUND -> 403 không đổi DB; quản trị viên nền tảng không vai trò gọi được. */
class LineReturnPermissionIT extends LineReturnBaseIT {

    @Test
    void missingOrderRefundGets403WithoutSideEffectsAndPlatformAdminWithoutRolesSucceeds() throws Exception {
        Dt11Order dt11 = createFulfilledDt11Order();
        var viewerOnly = asUser(UUID.randomUUID(), "order-viewer", Permissions.ORDER_VIEW);

        // Người không có ORDER_REFUND bị 403 và không đổi DB.
        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(viewerOnly).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "perm-deny-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Khong co quyen"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(fixtures.asLearner(dt11.buyer())).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "perm-learner-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Hoc vien"))))
                .andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM commerce.order_line_return WHERE order_id = ?",
                Integer.class, dt11.order().id())).isZero();
        assertThat(grantAttemptsRevoked(dt11.lineAId(), dt11.examA().examId())).isZero();
        verify(vnpayGateway, never()).refund(any());

        // Quản trị viên nền tảng không có vai trò nào (MASTER super admin bypass) gọi được đầy đủ.
        mockMvc.perform(get("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote?units=1",
                        dt11.order().code(), dt11.lineAId())
                        .with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxUnits").value(2))
                .andExpect(jsonPath("$.amountVnd").value(80_000L));

        doReturn(refundResult(true, "91", "09", dt11.payment().txnRef(), 80_000L, dt11.txnNo(), "03"))
                .when(vnpayGateway).refund(any());
        String raw = mockMvc.perform(post("/api/v1/admin/orders/{code}/lines/{lineId}/returns",
                        dt11.order().code(), dt11.lineAId())
                        .with(asPlatformAdmin()).header(HttpHeaders.ORIGIN, adminOrigin())
                        .header("Idempotency-Key", "perm-sa-create-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("units", 1, "reason", "Super admin tra A2"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("WAITING_MANUAL"))
                .andReturn().getResponse().getContentAsString();
        UUID returnId = UUID.fromString(mapper.readTree(raw).path("id").asText());

        // viewerOnly gọi cancel / restore-attempts bị 403, trạng thái giữ nguyên WAITING_MANUAL.
        mockMvc.perform(post("/api/v1/admin/line-returns/{id}/cancel", returnId)
                        .with(viewerOnly).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Khong co quyen huy"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/line-returns/{id}/restore-attempts", returnId)
                        .with(viewerOnly).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Khong co quyen khoi phuc"))))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject(
                "SELECT state FROM commerce.order_line_return WHERE id = ?", String.class, returnId))
                .isEqualTo("WAITING_MANUAL");

        // Super admin hủy thành công.
        mockMvc.perform(post("/api/v1/admin/line-returns/{id}/cancel", returnId)
                        .with(asPlatformAdmin()).header(HttpHeaders.ORIGIN, adminOrigin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("reason", "Super admin huy"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CANCELLED"));
    }
}
