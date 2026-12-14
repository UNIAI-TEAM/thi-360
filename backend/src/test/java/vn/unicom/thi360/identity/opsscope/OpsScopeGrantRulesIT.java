package vn.unicom.thi360.identity.opsscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.MetricScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.QueueScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeChange;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;

class OpsScopeGrantRulesIT extends OpsScopeTestSupport {

    @Test
    void platformAdminGrantsWithoutConfig() throws Exception {
        ActorRef platform = loginPlatformAdmin();
        UUID targetUserId = insertAppUser(2, false);
        UUID groupId = createSupportGroup("Hỗ trợ thanh toán", "Payment support", true);

        ScopeChange[] queueChange = new ScopeChange[1];
        assertThatCode(() -> queueChange[0] = scopeAdmin.grant(
                platform, targetUserId, new QueueScope(groupId), "Phân công ca thanh toán"))
                .doesNotThrowAnyException();
        assertThat(queueChange[0]).isEqualTo(ScopeChange.CHANGED);

        ScopeChange[] metricChange = new ScopeChange[1];
        assertThatCode(() -> metricChange[0] = scopeAdmin.grant(
                platform, targetUserId, new MetricScope(MetricGroup.COMMERCE), "Theo dõi doanh thu"))
                .doesNotThrowAnyException();
        assertThat(metricChange[0]).isEqualTo(ScopeChange.CHANGED);

        assertThat(jdbc.queryForList("""
                SELECT payload->>'actorType'
                FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload->>'targetType' = 'USER'
                  AND payload->>'targetId' = ?
                  AND payload->>'action' = 'OPS_SCOPE_GRANT'
                """, String.class, targetUserId.toString()))
                .containsExactly("PLATFORM", "PLATFORM");
    }
}
