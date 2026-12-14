package vn.unicom.thi360.identity.opsscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.MetricScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.QueueScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeChange;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

class OpsScopeAuditIT extends OpsScopeTestSupport {

    @Autowired private OutboxRelay outboxRelay;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void scopeChangesRecordUserTargetedAuditWithGroupNamesAtRecordTimeAndSurviveRename() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        StaffUser assignerD = createStaff(Permissions.USER_ASSIGN, Permissions.SUPPORT_VIEW);
        StaffUser auditor = createStaff(Permissions.AUDIT_VIEW);
        UUID targetB = insertAppUser(2, false);

        String originalVi = "Hỗ trợ thanh toán " + UUID.randomUUID().toString().substring(0, 6);
        String originalEn = "Payment support " + UUID.randomUUID().toString().substring(0, 6);
        UUID groupId = insertSupportGroupExact(UUID.randomUUID(), originalVi, originalEn, true);
        insertRawGrant(assignerD.id(), "QUEUE", groupId.toString());

        assertThat(scopeAdmin.grant(
                assignerD.actorRef(), targetB, new QueueScope(groupId), "Nhận ca thanh toán từ 15/12"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(scopeAdmin.revoke(
                assignerD.actorRef(), targetB, new QueueScope(groupId), "Kết thúc ca thanh toán"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(scopeAdmin.grant(
                platform, targetB, new MetricScope(MetricGroup.COMMERCE), "Xem báo cáo giao dịch"))
                .isEqualTo(ScopeChange.CHANGED);

        String renamedVi = "Thanh toán & hoàn tiền " + UUID.randomUUID().toString().substring(0, 6);
        String renamedEn = "Payments & refunds " + UUID.randomUUID().toString().substring(0, 6);
        jdbc.update("""
                UPDATE identity.support_group
                SET name_vi = ?, name_en = ?, name_vi_norm = ?, name_en_norm = ?, version = version + 1
                WHERE id = ?
                """,
                renamedVi,
                renamedEn,
                renamedVi.toLowerCase(Locale.ROOT),
                renamedEn.toLowerCase(Locale.ROOT),
                groupId);

        while (outboxRelay.relayBatch(500) > 0) {
            // Drain all pending audit events.
        }

        String responseJson = mockMvc.perform(get("/api/v1/admin/audit-events")
                        .cookie(auditor.cookie())
                        .param("targetType", "USER")
                        .param("targetId", targetB.toString())
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode itemsNode = objectMapper.readTree(responseJson).path("items");
        List<JsonNode> items = new ArrayList<>();
        itemsNode.forEach(items::add);
        assertThat(items).hasSize(3);

        JsonNode queueGrant = items.stream()
                .filter(n -> "OPS_SCOPE_GRANT".equals(n.path("action").asText())
                        && "QUEUE".equals(n.path("after").path("kind").asText()))
                .findFirst()
                .orElseThrow();
        assertThat(queueGrant.path("targetType").asText()).isEqualTo("USER");
        assertThat(queueGrant.path("targetId").asText()).isEqualTo(targetB.toString());
        assertThat(queueGrant.path("actorId").asText()).isEqualTo(assignerD.id().toString());
        assertThat(queueGrant.path("actorUsername").asText()).isEqualTo(assignerD.username());
        assertThat(queueGrant.path("actorType").asText()).isEqualTo("USER");
        assertThat(queueGrant.path("reason").asText()).isEqualTo("Nhận ca thanh toán từ 15/12");
        assertThat(queueGrant.path("after").path("groupId").asText()).isEqualTo(groupId.toString());
        assertThat(queueGrant.path("after").path("groupNameVi").asText()).isEqualTo(originalVi);
        assertThat(queueGrant.path("after").path("groupNameEn").asText()).isEqualTo(originalEn);
        assertThat(queueGrant.path("after").path("reason").asText()).isEqualTo("Nhận ca thanh toán từ 15/12");

        JsonNode queueRevoke = items.stream()
                .filter(n -> "OPS_SCOPE_REVOKE".equals(n.path("action").asText()))
                .findFirst()
                .orElseThrow();
        assertThat(queueRevoke.path("actorUsername").asText()).isEqualTo(assignerD.username());
        assertThat(queueRevoke.path("actorType").asText()).isEqualTo("USER");
        assertThat(queueRevoke.path("reason").asText()).isEqualTo("Kết thúc ca thanh toán");
        assertThat(queueRevoke.path("after").path("groupNameVi").asText()).isEqualTo(originalVi);
        assertThat(queueRevoke.path("after").path("groupNameEn").asText()).isEqualTo(originalEn);

        JsonNode metricGrant = items.stream()
                .filter(n -> "OPS_SCOPE_GRANT".equals(n.path("action").asText())
                        && "METRIC".equals(n.path("after").path("kind").asText()))
                .findFirst()
                .orElseThrow();
        assertThat(metricGrant.path("actorId").asText()).isEqualTo(platform.principalId().toString());
        assertThat(metricGrant.path("actorUsername").asText()).isEqualTo("platform");
        assertThat(metricGrant.path("actorType").asText()).isEqualTo("PLATFORM");
        assertThat(metricGrant.path("reason").asText()).isEqualTo("Xem báo cáo giao dịch");
        assertThat(metricGrant.path("after").path("metricGroup").asText()).isEqualTo("COMMERCE");
        assertThat(metricGrant.path("after").path("groupNameVi").asText()).isEqualTo("Giao dịch và cấp lượt");
        assertThat(metricGrant.path("after").path("groupNameEn").asText()).isEqualTo("Sales and grants");
    }
}
